package kr.gearmonitor.core;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 자동 업데이트 (PC 버전 monitor/updates.py와 같은 동작)
 * 1) 탐지 규칙: GitHub의 규칙 파일이 더 새 버전이면 내려받아 적용
 * 2) 법령 개정 알림: 국가법령정보센터 Open API로 감시 법령의 공포일자를 확인해,
 *    규칙 파일 law_watch.reviewed_on 이후 개정된 법령이 있으면 '규칙 검토 필요' 알림
 */
public final class Updates {
    public static final String DEFAULT_RULES_URL =
            "https://raw.githubusercontent.com/jordan23-dz/gear-monitor/main/app/src/main/assets/illegal_gear_rules.json";
    public static String LAW_API = "https://www.law.go.kr/DRF/lawSearch.do";
    /** 시험용(로컬 가짜 서버) */
    public static boolean TEST_ALLOW_HTTP = false;
    static final List<String> DEFAULT_LAWS = Arrays.asList("수산자원관리법", "수산자원관리법 시행령", "수산자원관리법 시행규칙",
            "수산업법", "수산업법 시행령", "수산업법 시행규칙", "내수면어업법", "내수면어업법 시행령");
    private static final ReentrantLock LOCK = new ReentrantLock();

    private Updates() {}

    private static String now() { return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date()); }

    private static Map<String, Object> ucfg(Engine e) {
        Object u = e.cfg.get("updates");
        if (!(u instanceof Map)) { u = new LinkedHashMap<String, Object>(); e.cfg.put("updates", u); }
        return Json.map(u);
    }

    private static Map<String, Object> meta(Engine e, String k) {
        String v = e.store.metaGet(k);
        if (v == null || v.isEmpty()) return new LinkedHashMap<>();
        try { return Json.map(Json.parse(v)); } catch (Exception ex) { return new LinkedHashMap<>(); }
    }

    private static void set(Engine e, String k, Map<String, Object> v) { e.store.metaSet(k, Json.write(v)); }

    static String ymd(Object v) {
        StringBuilder sb = new StringBuilder();
        for (char c : Json.str(v, "").toCharArray()) if (c >= '0' && c <= '9') sb.append(c);
        return sb.length() >= 8 ? sb.substring(0, 8) : "";
    }

    static String pretty(String y) { return y.length() == 8 ? y.substring(0, 4) + "-" + y.substring(4, 6) + "-" + y.substring(6, 8) : ""; }

    static String mask(String v) {
        if (v == null || v.isEmpty()) return "";
        return v.length() > 2 ? v.substring(0, 2) + "…(" + v.length() + "자)" : "저장됨";
    }

    private static boolean httpsOk(String url) { return url.startsWith("https://") || TEST_ALLOW_HTTP; }

    // ------------------------------------------------------------ 1) 탐지 규칙
    static void validate(Map<String, Object> o) {
        for (String k : new String[]{"version", "levels", "categories", "rules"})
            if (!o.containsKey(k)) throw new IllegalArgumentException("규칙 파일에 '" + k + "' 항목이 없습니다.");
        List<Object> rules = Json.list(o.get("rules"));
        if (rules.size() < 5) throw new IllegalArgumentException("규칙 개수가 너무 적습니다(잘린 파일일 수 있음).");
        Map<String, Object> cats = Json.map(o.get("categories"));
        for (Object ro : rules) {
            Map<String, Object> r = Json.map(ro);
            if (!cats.containsKey(Json.str(r.get("category"), "")))
                throw new IllegalArgumentException("규칙 " + r.get("id") + "의 분류가 categories에 없습니다.");
            if (r.get("terms") == null && r.get("all_of") == null)
                throw new IllegalArgumentException("규칙 " + r.get("id") + "에 탐지 단어가 없습니다.");
        }
    }

    public static Map<String, Object> checkRules(Engine e, boolean force) {
        Map<String, Object> u = ucfg(e), st = meta(e, "upd_rules");
        String url = Json.str(u.get("rules_url"), "").trim();
        if (url.isEmpty()) url = DEFAULT_RULES_URL;
        String localV = Json.str(e.detector.config().get("version"), "");
        st.put("last_check", now());
        st.put("url", url);
        if (!Json.bool(u.get("rules_auto"), true) && !force) {
            st.put("result", "off"); st.put("msg", "자동 업데이트가 꺼져 있습니다.");
            set(e, "upd_rules", st); return st;
        }
        if (!httpsOk(url)) {
            st.put("result", "error"); st.put("msg", "규칙 주소는 https:// 로 시작해야 합니다.");
            set(e, "upd_rules", st); return st;
        }
        String text;
        Map<String, Object> obj;
        try {
            Http h = new Http();
            h.retryWaitsSec = new int[]{3};
            h.apiDelayMs = 0;
            text = h.get(url + (url.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis() / 1000, null);
            obj = Json.map(Json.parse(text));
            validate(obj);
            new Detector(text).analyze("전기 고기잡이 배터리 판매합니다", "", "네이버카페", null);
        } catch (Exception ex) {
            String m = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            st.put("result", "error"); st.put("msg", "규칙 파일을 받지 못했습니다: " + (m.length() > 160 ? m.substring(0, 160) : m));
            set(e, "upd_rules", st); return st;
        }
        String remoteV = Json.str(obj.get("version"), "");
        st.put("remote_version", remoteV);
        if (remoteV.compareTo(localV) <= 0) {
            st.put("result", "latest"); st.put("msg", "최신 버전입니다(" + localV + ").");
            set(e, "upd_rules", st); return st;
        }
        int n;
        try {
            n = e.applyNewRules(text, localV);
        } catch (Exception ex) {
            st.put("result", "error"); st.put("msg", "새 규칙을 적용하지 못했습니다: " + ex.getMessage());
            set(e, "upd_rules", st); return st;
        }
        if (n < 0) {
            st.put("result", "pending"); st.put("msg", "새 버전 " + remoteV + "이 있지만 수집 중이라 다음 확인 때 적용합니다.");
            set(e, "upd_rules", st); return st;
        }
        st.put("result", "updated");
        st.put("msg", "탐지 규칙을 " + localV + " → " + remoteV + "(으)로 업데이트하고 기존 데이터 " + n + "건을 다시 판별했습니다.");
        st.put("updated_at", now()); st.put("updated_from", localV); st.put("updated_to", remoteV); st.put("notice", true);
        set(e, "upd_rules", st);
        e.log.log(Json.str(st.get("msg"), ""));
        return st;
    }

    // ------------------------------------------------------------ 2) 법령 개정
    private static List<String> laws(Engine e) {
        List<String> l = Json.strings(Json.map(e.detector.config().get("law_watch")).get("laws"));
        return l.isEmpty() ? DEFAULT_LAWS : l;
    }

    private static String reviewed(Engine e) {
        String r = ymd(Json.map(e.detector.config().get("law_watch")).get("reviewed_on"));
        return r.isEmpty() ? "20261202" : r;
    }

    /** lawSearch.do JSON에서 법령명이 정확히 같은 항목(가장 최근 공포) */
    static Map<String, Object> parseLaw(String text, String name) throws Http.CollectorError {
        Object data;
        try {
            data = Json.parse(text);
        } catch (IllegalArgumentException ex) {
            String sn = text.replaceAll("\\s+", " ").trim();
            throw new Http.CollectorError("응답을 해석할 수 없습니다(인증키·IP 등록 확인 필요): " + (sn.length() > 80 ? sn.substring(0, 80) : sn));
        }
        Object root = data instanceof Map ? Json.map(data).get("LawSearch") : null;
        if (!(root instanceof Map)) {
            String sn = String.valueOf(data);
            throw new Http.CollectorError("예상과 다른 응답입니다(인증키·IP 등록 확인 필요): " + (sn.length() > 80 ? sn.substring(0, 80) : sn));
        }
        Object lo = Json.map(root).get("law");
        List<Object> list = lo instanceof Map ? new ArrayList<>(java.util.Collections.singletonList(lo)) : (lo == null ? new ArrayList<>() : Json.list(lo));
        Map<String, Object> best = null;
        String want = name.replace(" ", "");
        for (Object o : list) {
            Map<String, Object> it = Json.map(o);
            if (!Json.str(it.get("법령명한글"), "").replace(" ", "").equals(want)) continue;
            if (best == null || ymd(it.get("공포일자")).compareTo(ymd(best.get("공포일자"))) > 0) best = it;
        }
        return best;
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (UnsupportedEncodingException ex) { return s; }
    }

    public static Map<String, Object> checkLaws(Engine e) {
        String oc = Json.str(ucfg(e).get("law_oc"), "").trim();
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("last_check", now());
        List<Object> items = new ArrayList<>();
        st.put("items", items);
        st.put("error", null);
        String rv = reviewed(e);
        if (oc.isEmpty()) {
            st.put("error", "법령정보 인증키(OC)가 없어 확인하지 않았습니다. 설정 → 자동 업데이트에서 인증키를 입력하세요.");
            set(e, "upd_law", st); return st;
        }
        Http h = new Http();
        h.retryWaitsSec = new int[]{3};
        h.apiDelayMs = 300;
        for (String name : laws(e)) {
            String url = LAW_API + "?OC=" + enc(oc) + "&target=law&type=JSON&query=" + enc(name) + "&display=100";
            Map<String, Object> it;
            try {
                it = parseLaw(h.get(url, null), name);
            } catch (Http.CollectorError ex) {
                String m = Json.str(ex.getMessage(), "").replace(oc, "***");
                if (m.contains("HTTP 40")) m = "인증 실패 — 인증키(OC)가 맞는지, 법제처 Open API 신청이 승인되었는지, IP 등록이 필요한 계정인지 확인하세요.";
                st.put("error", m.length() > 200 ? m.substring(0, 200) : m);
                break;
            }
            if (it == null) { items.add(Json.of("name", name, "found", false)); continue; }
            String anc = ymd(it.get("공포일자")), ef = ymd(it.get("시행일자"));
            items.add(Json.of("name", name, "found", true, "anc", pretty(anc), "ef", pretty(ef),
                    "kind", Json.str(it.get("제개정구분명"), ""), "no", Json.str(it.get("공포번호"), ""),
                    "changed", anc.compareTo(rv) > 0, "link", "https://www.law.go.kr/법령/" + enc(name)));
        }
        st.put("reviewed_on", pretty(rv));
        Map<String, Object> prev = meta(e, "upd_law");
        if (st.get("error") != null && !Json.list(prev.get("items")).isEmpty()) st.put("items", prev.get("items"));
        set(e, "upd_law", st);
        return st;
    }

    /** 아직 '확인함'을 누르지 않은 개정 법령 */
    public static List<Map<String, Object>> alerts(Engine e) {
        String rv = reviewed(e);
        Map<String, Object> ack = meta(e, "law_ack"), notified = meta(e, "law_notified");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : Json.list(meta(e, "upd_law").get("items"))) {
            Map<String, Object> i = Json.map(o);
            String name = Json.str(i.get("name"), ""), anc = Json.str(i.get("anc"), "");
            if (!Json.bool(i.get("found"), false) || ymd(anc).compareTo(rv) <= 0 || anc.equals(ack.get(name))) continue;
            Map<String, Object> a = new LinkedHashMap<>(i);
            a.put("notified", anc.equals(notified.get(name)));
            out.add(a);
        }
        return out;
    }

    /** 휴대폰 알림을 아직 안 띄운 개정 법령(부르면 '띄움'으로 기록) */
    public static List<Map<String, Object>> takeNewAlerts(Engine e) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> notified = meta(e, "law_notified");
        for (Map<String, Object> a : alerts(e)) {
            if (Json.bool(a.get("notified"), false)) continue;
            out.add(a);
            notified.put(Json.str(a.get("name"), ""), a.get("anc"));
        }
        if (!out.isEmpty()) set(e, "law_notified", notified);
        return out;
    }

    public static void ack(Engine e, Map<String, Object> b) {
        if (Json.bool(b.get("rules"), false)) {
            Map<String, Object> st = meta(e, "upd_rules");
            st.put("notice", false);
            set(e, "upd_rules", st);
        }
        Object law = b.get("law");
        if (law != null) {
            Map<String, Object> a = meta(e, "law_ack");
            Set<String> names = new HashSet<>();
            if (law instanceof String) names.add((String) law);
            else for (Map<String, Object> x : alerts(e)) names.add(Json.str(x.get("name"), ""));
            for (Object o : Json.list(meta(e, "upd_law").get("items"))) {
                Map<String, Object> i = Json.map(o);
                String n = Json.str(i.get("name"), "");
                if (names.contains(n)) a.put(n, i.get("anc"));
            }
            set(e, "law_ack", a);
        }
    }

    // ------------------------------------------------------------ 화면·설정
    public static Map<String, Object> status(Engine e) {
        Map<String, Object> u = ucfg(e);
        String url = Json.str(u.get("rules_url"), "");
        Map<String, Object> r = meta(e, "upd_rules");
        r.put("version", Json.str(e.detector.config().get("version"), ""));
        r.put("auto", Json.bool(u.get("rules_auto"), true));
        r.put("url", url.isEmpty() ? DEFAULT_RULES_URL : url);
        r.put("default_url", DEFAULT_RULES_URL);
        Map<String, Object> law = meta(e, "upd_law");
        String oc = Json.str(u.get("law_oc"), "").trim();
        law.put("has_oc", !oc.isEmpty());
        law.put("oc_hint", mask(oc));
        law.put("laws", laws(e));
        law.put("reviewed_on", pretty(reviewed(e)));
        law.put("alerts", alerts(e));
        return Json.of("rules", r, "law", law, "check_hours", Json.num(u.get("check_hours"), 24), "checking", LOCK.isLocked());
    }

    public static List<String> applySettings(Map<String, Object> cfg, Map<String, Object> b) {
        Object uo = cfg.get("updates");
        if (!(uo instanceof Map)) { uo = new LinkedHashMap<String, Object>(); cfg.put("updates", uo); }
        Map<String, Object> u = Json.map(uo);
        List<String> changed = new ArrayList<>();
        if (b.containsKey("rules_auto") && Json.bool(b.get("rules_auto"), true) != Json.bool(u.get("rules_auto"), true)) {
            u.put("rules_auto", Json.bool(b.get("rules_auto"), true)); changed.add("규칙 자동 업데이트");
        }
        if (b.containsKey("rules_url")) {
            String url = Json.str(b.get("rules_url"), "").trim();
            if (url.isEmpty()) url = DEFAULT_RULES_URL;
            if (!httpsOk(url)) throw new IllegalArgumentException("규칙 주소는 https:// 로 시작해야 합니다.");
            String cur = Json.str(u.get("rules_url"), "");
            if (!url.equals(cur.isEmpty() ? DEFAULT_RULES_URL : cur)) { u.put("rules_url", url); changed.add("규칙 주소"); }
        }
        String oc = Json.str(b.get("law_oc"), "").trim();
        if (!oc.isEmpty()) { u.put("law_oc", oc); changed.add("법령정보 인증키"); }
        if (Json.bool(b.get("clear_oc"), false)) { u.put("law_oc", ""); changed.add("법령정보 인증키 삭제"); }
        if (b.containsKey("check_hours")) {
            int hrs = Math.max(1, Math.min(168, Json.num(b.get("check_hours"), 24)));
            if (hrs != Json.num(u.get("check_hours"), 24)) { u.put("check_hours", hrs); changed.add("확인 주기"); }
        }
        return changed;
    }

    public static Map<String, Object> checkAll(Engine e, String what, boolean force) {
        if (!LOCK.tryLock()) return status(e);
        try {
            if ("all".equals(what) || "rules".equals(what)) checkRules(e, force);
            if ("all".equals(what) || "law".equals(what)) checkLaws(e);
            e.store.metaSet("upd_last", Long.toString(System.currentTimeMillis()));
        } finally {
            LOCK.unlock();
        }
        return status(e);
    }

    /** 확인 주기가 지났으면 확인(앱을 열 때·정기 수집 때 부름). 확인했으면 true */
    public static boolean checkIfDue(Engine e) {
        long last = 0;
        try { last = Long.parseLong(e.store.metaGet("upd_last")); } catch (Exception ignored) {}
        long hours = Math.max(1, Json.num(ucfg(e).get("check_hours"), 24));
        if (System.currentTimeMillis() - last < hours * 3600_000L - 60_000L) return false;
        checkAll(e, "all", false);
        return true;
    }
}
