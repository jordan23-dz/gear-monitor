package kr.gearmonitor.core;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 화면(WebView 속 대시보드)이 부르는 API — PC 버전 server.py의 주소와 같은 이름·같은 응답.
 * 앱에서는 JavaScript → GearApp.call(path, body) → 여기로 옵니다.
 */
public final class Api {
    /** 수집을 백그라운드에서 시작하는 방법(앱: 스레드 + 알림) */
    public interface Starter { void startCollect(); }

    private final Engine e;
    private final Starter starter;

    /** 화면에서 '지금 확인'한 업데이트가 끝났을 때(앱: 법령 개정 알림) */
    public volatile Runnable onUpdatesChecked;

    private volatile boolean updBusy;

    public Api(Engine e, Starter starter) { this.e = e; this.starter = starter; }

    private Map<String, Object> updStatus() {
        Map<String, Object> s = Updates.status(e);
        if (updBusy) s.put("checking", true);
        return s;
    }

    /** 결과 JSON 문자열. 오류는 {"__error": 메시지} */
    public String call(String pathWithQuery, String body) {
        try {
            Object r = route(pathWithQuery, body == null || body.isEmpty() ? null : Json.map(Json.parse(body)));
            return Json.write(r);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return Json.write(Json.of("__error", ex.getMessage()));
        } catch (Exception ex) {
            return Json.write(Json.of("__error", ex.getClass().getSimpleName() + ": " + ex.getMessage()));
        }
    }

    public static Map<String, Object> parseQuery(String q) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (q == null || q.isEmpty()) return m;
        for (String kv : q.split("&")) {
            int i = kv.indexOf('=');
            try {
                String k = URLDecoder.decode(i >= 0 ? kv.substring(0, i) : kv, "UTF-8");
                String v = i >= 0 ? URLDecoder.decode(kv.substring(i + 1), "UTF-8") : "";
                if (!v.isEmpty()) m.put(k, v);
            } catch (UnsupportedEncodingException ignored) {}
        }
        return m;
    }

    private Object route(String full, Map<String, Object> b) throws Exception {
        int qi = full.indexOf('?');
        String p = qi >= 0 ? full.substring(0, qi) : full;
        Map<String, Object> qs = parseQuery(qi >= 0 ? full.substring(qi + 1) : "");
        Store st = e.store;
        String user = b == null ? "담당자" : Json.str(b.get("user"), "담당자");
        if (user.isEmpty()) user = "담당자";

        if (b == null) {  // ---------- 조회 ----------
            switch (p) {
                case "/api/stats": return st.stats();
                case "/api/meta": return meta();
                case "/api/listings": {
                    Object[] r = st.list(qs, Json.num(qs.get("limit"), 300), Json.num(qs.get("offset"), 0));
                    return Json.of("total", r[0], "items", r[1]);
                }
                case "/api/rules": return e.detector.config();
                case "/api/progress": return e.progress;
                case "/api/updates": return updStatus();
                case "/api/report": {
                    Map<String, Object> r = report(Json.str(qs.get("start"), ""), Json.str(qs.get("end"), ""));
                    r.put("highlights", Report.highlights(r));
                    List<Object> acts = Json.list(r.get("actions"));
                    r.put("actions", acts.subList(Math.max(0, acts.size() - 200), acts.size()));
                    r.put("high_list", new ArrayList<>());
                    return r;
                }
                case "/api/blocklist": return st.blocklist();
                case "/api/targets": return targets();
                case "/api/channels": return channels();
                case "/api/settings": return Json.merge(Settings.publicView(e.cfg), Json.of("config_path", "앱 내부 저장소(이 휴대폰에만 저장)"));
            }
            if (p.startsWith("/api/listings/")) {
                Map<String, Object> d = st.get(Long.parseLong(p.substring("/api/listings/".length())));
                if (d == null) throw new IllegalArgumentException("없는 게시물입니다.");
                return d;
            }
            throw new IllegalArgumentException("없는 주소: " + p);
        }

        // ---------- 변경 ----------
        if (p.startsWith("/api/listings/") && p.endsWith("/status")) {
            long id = Long.parseLong(p.split("/")[3]);
            st.setStatus(id, Json.str(b.get("status"), ""), user, Json.str(b.get("note"), ""));
            return st.get(id);
        }
        if (p.startsWith("/api/listings/") && p.endsWith("/note")) {
            long id = Long.parseLong(p.split("/")[3]);
            st.addNote(id, user, Json.str(b.get("note"), ""));
            return st.get(id);
        }
        switch (p) {
            case "/api/bulk_status": {
                List<Object> ids = Json.list(b.get("ids"));
                st.begin();
                try {
                    for (Object id : ids) st.setStatus(((Number) id).longValue(), Json.str(b.get("status"), ""), user, Json.str(b.get("note"), ""));
                } finally {
                    st.commit();
                }
                return Json.of("ok", true, "count", ids.size());
            }
            case "/api/collect":
                if (e.isRunning()) throw new IllegalStateException("이미 수집 중입니다.");
                if (Search.build(e.http, e.cfg).isEmpty())
                    throw new IllegalStateException("사용 가능한 수집기가 없습니다. 설정에서 네이버 또는 카카오 API 키를 먼저 입력하세요.");
                starter.startCollect();
                return Json.of("ok", true);
            case "/api/import": {
                int n = 0, stored = 0;
                List<Map<String, Object>> rows;
                if (b.get("xlsx_b64") != null) {  // 엑셀 파일
                    try {
                        rows = Xlsx.records(Xlsx.readRows(java.util.Base64.getDecoder().decode(Json.str(b.get("xlsx_b64"), ""))));
                    } catch (Exception ex) {
                        throw new IllegalArgumentException("엑셀 파일을 읽지 못했습니다: " + ex.getMessage());
                    }
                } else rows = Xlsx.records(Csv.rows(Json.str(b.get("csv"), "")));
                for (Map<String, Object> row : rows) {
                    if (Json.str(row.get("title"), "").isEmpty()) continue;
                    Object[] r = e.process(Engine.manualItem(row), true);
                    n++;
                    if (r[0] != null) stored++;
                }
                return Json.of("rows", n, "stored", stored);
            }
            case "/api/manual": {
                Object[] r = e.process(Engine.manualItem(b), true);
                Map<String, Object> a = Json.map(r[2]);
                return Json.of("id", r[0], "new", r[1], "score", a.get("score"), "level", a.get("level"));
            }
            case "/api/rescan": return Json.of("rescanned", e.rescan());
            case "/api/demo": return Json.of("added", DemoData.load(e));
            case "/api/exclude": {
                Map<String, Object> d = st.get(((Number) b.get("id")).longValue());
                String url = d == null ? "" : Json.str(d.get("url"), "");
                if (url.isEmpty()) throw new IllegalArgumentException("주소가 없는 게시물은 제외 목록에 넣을 수 없습니다.");
                boolean post = "post".equals(b.get("scope"));
                String target = post ? url : Store.sourcePrefix(url);
                if (!post && !target.startsWith("blog.naver.com/"))
                    throw new IllegalArgumentException("출처 전체 제외는 개인 블로그에만 쓸 수 있습니다. 카페·쇼핑몰은 글 단위로 제외하세요.");
                Object[] r = st.addBlock(target, post ? "글 제외" : "출처 전체 제외", user);
                return Json.of("pattern", r[0], "hidden", r[1]);
            }
            case "/api/blocklist/add": {
                Object[] r = st.addBlock(Json.str(b.get("pattern"), ""), Json.str(b.get("note"), "직접 추가"), user);
                return Json.of("pattern", r[0], "hidden", r[1]);
            }
            case "/api/blocklist/delete":
                st.removeBlock(((Number) b.get("id")).longValue());
                return Json.of("ok", true);
            case "/api/settings": {
                List<String> changed = Settings.applyUpdate(e.cfg, b);
                if (!changed.isEmpty()) e.saveConfig(e.cfg);
                return Json.merge(Json.of("changed", changed), Settings.publicView(e.cfg));
            }
            case "/api/records/import":
                return Records.importData(e.store, Json.str(b.get("data"), ""), Json.str(b.get("user"), "담당자").isEmpty() ? "담당자" : Json.str(b.get("user"), "담당자"));
            case "/api/updates/check": {
                // 휴대폰에서는 화면이 멈추지 않도록 백그라운드에서 확인하고, 화면은 checking이 끝날 때까지 다시 조회
                String what = Json.str(b.get("what"), "all");
                if (!updBusy) {
                    updBusy = true;
                    Thread t = new Thread(() -> {
                        try {
                            Updates.checkAll(e, what, true);
                            if (onUpdatesChecked != null) onUpdatesChecked.run();
                        } catch (Exception ex) {
                            e.log.log("업데이트 확인 오류: " + ex);
                        } finally {
                            updBusy = false;
                        }
                    }, "gear-updates");
                    t.start();
                }
                return updStatus();
            }
            case "/api/updates/ack":
                Updates.ack(e, b);
                return updStatus();
            case "/api/updates/settings": {
                List<String> changed = Updates.applySettings(e.cfg, b);
                if (!changed.isEmpty()) e.saveConfig(e.cfg);
                return Json.merge(Json.of("changed", changed), Updates.status(e));
            }
            case "/api/settings/test":
                return Json.of("results", Settings.runTests(Settings.mergedForTest(e.cfg, b)));
        }
        throw new IllegalArgumentException("없는 주소: " + p);
    }

    private Map<String, Object> meta() {
        Map<String, Object> cats = new LinkedHashMap<>();
        for (Map.Entry<String, Object> c : e.detector.categories().entrySet())
            cats.put(c.getKey(), Json.map(c.getValue()).get("name"));
        return Json.of("statuses", Store.STATUSES, "open_statuses", Store.OPEN_STATUSES, "categories", cats,
                "levels", e.detector.config().get("levels"), "token", "", "origin", "", "app", true,
                "schedule_hours", Json.map(e.cfg.get("schedule")).get("interval_hours"),
                "sale_threshold", Json.num(e.detector.saleCfg().get("threshold"), 3),
                "platforms", Channels.names());
    }

    private Map<String, Object> targets() {
        Detector det = e.detector;
        Map<String, int[]> counts = e.store.ruleCounts();
        List<Object> cats = new ArrayList<>();
        for (Map.Entry<String, Object> ce : det.categories().entrySet()) {
            String key = ce.getKey();
            Map<String, Object> c = Json.map(ce.getValue());
            List<Object> items = new ArrayList<>();
            for (Object o : Json.list(det.config().get("rules"))) {
                Map<String, Object> r = Json.map(o);
                if (!key.equals(r.get("category"))) continue;
                List<String> terms;
                if (r.containsKey("terms")) terms = Json.strings(r.get("terms"));
                else {
                    List<String> parts = new ArrayList<>();
                    for (Object g : Json.list(r.get("all_of"))) {
                        List<String> gs = Json.strings(g);
                        parts.add(String.join("/", gs.subList(0, Math.min(4, gs.size()))));
                    }
                    terms = new ArrayList<>();
                    terms.add(String.join(" + ", parts));
                }
                int[] n = counts.getOrDefault(Json.str(r.get("id"), ""), new int[3]);
                int w = Json.num(r.get("weight"), 0);
                items.add(Json.of("id", r.get("id"), "name", r.get("name"), "desc", Json.str(r.get("desc"), ""), "weight", w,
                        "level", det.levelOf(w), "terms", terms, "count", n[0], "high", n[1], "open", n[2]));
            }
            String[][] specs = {{"mesh", "S-MESH"}, {"trap_bulk", "S-BULK"}, {"trap_multi", "S-MULTI"}};
            for (String[] sp : specs) {
                Map<String, Object> spec = Json.map(det.spec().get(sp[0]));
                if (spec.isEmpty() || !key.equals(spec.get("category"))) continue;
                int[] n = counts.getOrDefault(sp[1], new int[3]);
                String cond = sp[0].equals("mesh") ? "망목 " + Text.g(Json.dbl(spec.get("max_mm"), 0)) + "mm 이하"
                        : sp[0].equals("trap_bulk") ? "통발 " + spec.get("min_count") + "개 이상" : spec.get("min_sections") + "칸 이상 연결";
                int w = Json.num(spec.get("weight"), 0);
                List<String> t = new ArrayList<>();
                t.add(cond);
                items.add(Json.of("id", sp[1], "name", spec.get("name"), "desc", "규격 검사: " + cond, "weight", w,
                        "level", det.levelOf(w), "terms", t, "count", n[0], "high", n[1], "open", n[2]));
            }
            cats.add(Json.of("key", key, "name", c.get("name"), "legal_basis", c.get("legal_basis"), "items", items));
        }
        return Json.of("version", det.config().get("version"), "categories", cats);
    }

    private Map<String, Object> channels() {
        Set<String> on = Search.enabledChannels(e.cfg);
        Map<String, Object> nv = Json.map(e.cfg.get("naver")), kk = Json.map(e.cfg.get("kakao")), dc = Json.map(e.cfg.get("discovery"));
        boolean nvOk = Json.bool(nv.get("enabled"), false) && Search.hasValue(nv.get("client_id"));
        boolean kkOk = Json.bool(kk.get("enabled"), false) && Search.hasValue(kk.get("rest_api_key"));
        Map<String, Map<String, Object>> counts = new LinkedHashMap<>();
        for (Object o : Json.list(e.store.stats().get("by_platform"))) {
            Map<String, Object> r = Json.map(o);
            counts.put(Json.str(r.get("platform"), ""), r);
        }
        List<Object> rows = new ArrayList<>();
        for (Channels.Ch c : Channels.ALL) {
            List<String> active = new ArrayList<>();
            if (c.name.equals("네이버카페") || c.name.equals("네이버블로그") || c.name.equals("다음카페")) {
                if (c.name.equals("네이버카페") && nvOk) active.add("네이버 카페 API");
                if (c.name.equals("네이버블로그") && nvOk) active.add("네이버 블로그 API");
                if (c.name.equals("다음카페") && kkOk) active.add("다음 카페 API");
            } else if (Json.bool(dc.get("enabled"), true)) {
                if (nvOk) active.add("네이버 웹검색");
                if (kkOk) active.add("다음 웹검색");
            }
            active.add("공유로 등록");
            Map<String, Object> n = counts.getOrDefault(c.name, new LinkedHashMap<>());
            rows.add(Json.of("name", c.name, "on", on.contains(c.name), "domains", c.domains, "method", c.method,
                    "active", active, "auto", active.size() > 1, "count", Json.num(n.get("n"), 0),
                    "high", Json.num(n.get("high"), 0), "blocked", Json.num(n.get("blocked"), 0)));
        }
        return Json.of("channels", rows, "naver_key", nvOk, "kakao_key", kkOk);
    }

    // ---------------- 엑셀 내보내기 ----------------
    public static final List<Xlsx.Col> EXPORT_COLUMNS = java.util.Arrays.asList(
            new Xlsx.Col("번호", 7, "num"), new Xlsx.Col("플랫폼", 11, "text"), new Xlsx.Col("판매글판별", 10, "text"),
            new Xlsx.Col("상태", 10, "text"), new Xlsx.Col("위험도", 8, "level"), new Xlsx.Col("점수", 7, "num"),
            new Xlsx.Col("탐지유형", 18, "text"), new Xlsx.Col("탐지근거", 40, "text"), new Xlsx.Col("제목", 50, "text"),
            new Xlsx.Col("판매자", 16, "text"), new Xlsx.Col("가격", 11, "num"), new Xlsx.Col("URL", 45, "url"),
            new Xlsx.Col("최초탐지", 17, "text"), new Xlsx.Col("최근확인", 17, "text"), new Xlsx.Col("확인횟수", 9, "num"),
            new Xlsx.Col("재등록의심", 10, "text"), new Xlsx.Col("증거파일", 30, "text"), new Xlsx.Col("증거해시(SHA-256)", 30, "text"),
            new Xlsx.Col("메모", 30, "text"));

    private static Object numOr(Object o) {
        if (o == null) return "";
        if (o instanceof Number) return ((Number) o).longValue();
        String t = o.toString().replace(",", "").trim();
        if (t.matches("-?\\d{1,15}")) return Long.parseLong(t);
        return o.toString();
    }

    private Map<String, Object> report(String start, String end) {
        Map<String, String> names = new HashMap<>();
        for (Map.Entry<String, Object> c : e.detector.categories().entrySet())
            names.put(c.getKey(), Json.str(Json.map(c.getValue()).get("name"), c.getKey()));
        return Report.compute(e.store, names, start, end, Channels.names());
    }

    /** 실적 보고서 엑셀: [파일 이름, 내용] */
    public Object[] exportReport(String start, String end, String org) throws java.io.IOException {
        Map<String, Object> r = report(start, end);
        Map<String, String> names = new HashMap<>();
        for (Map.Entry<String, Object> c : e.detector.categories().entrySet())
            names.put(c.getKey(), Json.str(Json.map(c.getValue()).get("name"), c.getKey()));
        r.put("dashboard", Report.dashboard(e.store, names, end, Channels.names()));
        List<String[]> cats = new ArrayList<>();
        for (Map.Entry<String, Object> c : e.detector.categories().entrySet())
            cats.add(new String[]{c.getKey(), Json.str(Json.map(c.getValue()).get("name"), c.getKey())});
        r.put("cross", Report.crosstab(e.store, cats, start, end, Channels.names()));
        String o = org == null ? "" : org.trim();
        if (o.length() > 40) o = o.substring(0, 40);
        return new Object[]{Report.fileName(r), Report.buildXlsx(r, o)};
    }

    /** 처리 기록 파일(.gmdata) 내용 */
    public byte[] exportRecords() {
        return Records.export(e.store, "안드로이드", Json.str(e.detector.config().get("version"), ""));
    }

    public byte[] exportXlsx(String query) throws java.io.IOException {
        Map<String, Object> f = parseQuery(query);
        Object[] r = e.store.list(f, 100000, 0);
        Map<String, Object> cats = e.detector.categories();
        List<List<Object>> rows = new ArrayList<>();
        for (Object o : Json.list(r[1])) {
            Map<String, Object> d = Json.map(o);
            List<String> cn = new ArrayList<>(), ev = new ArrayList<>();
            for (String c : Json.strings(d.get("categories"))) cn.add(Json.str(Json.map(cats.get(c)).get("name"), c));
            for (Object m : Json.list(d.get("matches"))) {
                Map<String, Object> mm = Json.map(m);
                ev.add(mm.get("name") + "(" + String.join(", ", Json.strings(mm.get("evidence"))) + ")");
            }
            rows.add(java.util.Arrays.asList(numOr(d.get("id")), s(d.get("platform")), s(d.get("sale")), s(d.get("status")),
                    s(d.get("level")), numOr(d.get("score")), String.join(", ", cn), String.join(" / ", ev), s(d.get("title")),
                    s(d.get("seller")), numOr(d.get("price")), s(d.get("url")), s(d.get("first_seen")), s(d.get("last_seen")),
                    numOr(d.get("seen_count")), d.get("relist_of") == null ? "" : "#" + d.get("relist_of"),
                    s(d.get("evidence_path")), s(d.get("evidence_hash")), s(d.get("note"))));
        }
        return Xlsx.build(EXPORT_COLUMNS, rows, "탐지목록");
    }

    // ---------------- CSV 내보내기(예전 방식, 남겨 둠) ----------------
    public String exportCsv(String query) {
        Map<String, Object> f = parseQuery(query);
        Object[] r = e.store.list(f, 100000, 0);
        StringBuilder sb = new StringBuilder("﻿");
        Csv.row(sb, "번호", "플랫폼", "판매글판별", "상태", "위험도", "점수", "탐지유형", "탐지근거", "제목", "판매자", "가격", "URL",
                "최초탐지", "최근확인", "확인횟수", "재등록의심", "증거파일", "증거해시(SHA-256)", "메모");
        Map<String, Object> cats = e.detector.categories();
        for (Object o : Json.list(r[1])) {
            Map<String, Object> d = Json.map(o);
            List<String> cn = new ArrayList<>(), ev = new ArrayList<>();
            for (String c : Json.strings(d.get("categories"))) cn.add(Json.str(Json.map(cats.get(c)).get("name"), c));
            for (Object m : Json.list(d.get("matches"))) {
                Map<String, Object> mm = Json.map(m);
                ev.add(mm.get("name") + "(" + String.join(", ", Json.strings(mm.get("evidence"))) + ")");
            }
            Csv.row(sb, s(d.get("id")), s(d.get("platform")), s(d.get("sale")), s(d.get("status")), s(d.get("level")), s(d.get("score")),
                    String.join(", ", cn), String.join(" / ", ev), s(d.get("title")), s(d.get("seller")), s(d.get("price")), s(d.get("url")),
                    s(d.get("first_seen")), s(d.get("last_seen")), s(d.get("seen_count")), d.get("relist_of") == null ? "" : "#" + d.get("relist_of"),
                    s(d.get("evidence_path")), s(d.get("evidence_hash")), s(d.get("note")));
        }
        return sb.toString();
    }

    private static String s(Object o) { return o == null ? "" : o.toString(); }
}
