package kr.gearmonitor.core;

import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 실적 보고용 통계 — PC 버전 monitor/report.py와 같은 계산 */
public final class Report {
    private Report() {}

    static final List<String> ACTION = Arrays.asList("차단요청", "차단완료", "수사의뢰");
    static final List<String> DONE = Arrays.asList("차단완료", "수사의뢰");
    static final List<String> STATUS_ORDER = Arrays.asList("신규", "검토중", "차단요청", "차단완료", "수사의뢰", "보류", "오탐");
    static final List<String> LEVELS = Arrays.asList("높음", "중간", "낮음");

    private static Date day(String s) {
        if (s == null || !s.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IllegalArgumentException("기간을 YYYY-MM-DD 형식으로 주세요.");
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
            f.setLenient(false);
            return f.parse(s);
        } catch (ParseException ex) {
            throw new IllegalArgumentException("기간을 YYYY-MM-DD 형식으로 주세요.");
        }
    }

    private static Double days(String a, String b) {
        if (a == null || b == null) return null;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
            return (f.parse(b.length() > 19 ? b.substring(0, 19) : b).getTime() - f.parse(a.length() > 19 ? a.substring(0, 19) : a).getTime()) / 86400000.0;
        } catch (Exception ex) {
            return null;
        }
    }

    static double rate(long a, long b) { return b == 0 ? 0.0 : Math.round((double) a / b * 10000) / 10000.0; }

    private static String s(Object o) { return o == null ? "" : o.toString(); }

    private static long id(Object o) { return ((Number) o).longValue(); }
    private static final java.util.regex.Pattern WS = java.util.regex.Pattern.compile("\\s+", Rx.UNICODE);
    private static String ws(Object o) { return Text.pyStrip(WS.matcher(s(o)).replaceAll(" ")); }

    private static void addMemo(List<String> out, Object t) {
        String x = ws(t);
        if (!x.isEmpty() && !out.contains(x)) out.add(x);
    }

    /** 조치(상태 변경) 한 건의 메모: 변경할 때 적은 메모 + 그 변경 뒤 다음 상태 변경 전까지 저장한 메모.
     *  글의 첫 상태 변경이면 그 전에 저장한 메모도 포함. 같은 내용은 한 번만, ' / '로 이음 */
    static String actionMemo(List<Map<String, Object>> hs, Map<String, Object> act) {
        List<String> out = new ArrayList<>();
        addMemo(out, act.get("note"));
        int idx = -1;
        for (int i = 0; i < hs.size(); i++) {
            Map<String, Object> h = hs.get(i);
            if ("상태변경".equals(h.get("action")) && s(h.get("ts")).equals(s(act.get("ts"))) && s(h.get("note")).equals(s(act.get("note")))) { idx = i; break; }
        }
        if (idx < 0) return String.join(" / ", out);
        boolean first = true;
        for (int i = 0; i < idx; i++) if ("상태변경".equals(hs.get(i).get("action"))) { first = false; break; }
        if (first) for (int i = 0; i < idx; i++) if ("메모".equals(hs.get(i).get("action"))) addMemo(out, hs.get(i).get("note"));
        for (int i = idx + 1; i < hs.size(); i++) {
            if ("상태변경".equals(hs.get(i).get("action"))) break;
            addMemo(out, hs.get(i).get("note"));
        }
        return String.join(" / ", out);
    }

    public static Map<String, Object> compute(Store store, Map<String, String> catNames, String start, String end, List<String> channelOrder) {
        Date sd = day(start), ed = day(end);
        if (ed.before(sd)) throw new IllegalArgumentException("종료일이 시작일보다 앞입니다.");
        Calendar c = Calendar.getInstance();
        c.setTime(ed);
        c.add(Calendar.DATE, 1);
        String lo = start, hi = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(c.getTime());
        Db db = store.db();
        List<Map<String, Object>> rows = db.query("SELECT id, platform, title, url, level, score, status, categories, first_seen, relist_of, manual, note"
                + " FROM v_sale WHERE first_seen >= ? AND first_seen < ? ORDER BY first_seen", lo, hi);
        Map<Long, String> firstAct = new HashMap<>();
        for (Map<String, Object> h : db.query("SELECT listing_id, MIN(ts) t FROM history WHERE action='상태변경'"
                + " AND to_status IN ('차단요청','차단완료','수사의뢰') GROUP BY listing_id"))
            if (h.get("listing_id") != null) firstAct.put(id(h.get("listing_id")), s(h.get("t")));
        List<Map<String, Object>> acts = db.query("SELECT h.ts, h.user, h.listing_id, h.from_status, h.to_status, h.note, l.platform, l.title, l.url"
                + " FROM history h JOIN v_sale l ON l.id = h.listing_id WHERE h.action='상태변경' AND h.ts >= ? AND h.ts < ? ORDER BY h.ts", lo, hi);
        // 조치에 붙일 메모: 상태를 바꾼 뒤(다음 상태 변경 전까지) 따로 저장한 메모도 함께 보여 줌
        Map<Long, List<Map<String, Object>>> hist = new HashMap<>();
        for (Map<String, Object> h : db.query("SELECT id, listing_id, ts, action, note FROM history"
                + " WHERE action IN ('상태변경','메모') ORDER BY ts, id"))
            if (h.get("listing_id") != null) hist.computeIfAbsent(id(h.get("listing_id")), k -> new ArrayList<>()).add(h);
        for (Map<String, Object> a : acts)
            a.put("memo", actionMemo(hist.getOrDefault(id(a.get("listing_id")), new ArrayList<>()), a));

        int n = rows.size();
        Map<String, Integer> lv = new HashMap<>(), st = new HashMap<>();
        for (String k : LEVELS) lv.put(k, 0);
        for (String k : STATUS_ORDER) st.put(k, 0);
        int relist = 0, manual = 0, acted = 0;
        List<Double> dl = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            String l = s(r.get("level")), stt = s(r.get("status"));
            if (lv.containsKey(l)) lv.put(l, lv.get(l) + 1);
            if (st.containsKey(stt)) st.put(stt, st.get(stt) + 1);
            if (ACTION.contains(stt)) acted++;
            if (r.get("relist_of") != null) relist++;
            if (Json.num(r.get("manual"), 0) != 0) manual++;
            String fa = firstAct.get(id(r.get("id")));
            if (fa != null) {
                Double d = days(s(r.get("first_seen")), fa);
                if (d != null && d >= 0) dl.add(d);
            }
        }
        int done = st.get("차단완료") + st.get("수사의뢰");
        int open = st.get("신규") + st.get("검토중") + st.get("보류");
        Map<String, Integer> actCnt = new HashMap<>();
        for (String k : Arrays.asList("차단요청", "차단완료", "수사의뢰", "오탐")) {
            Set<Long> ids = new HashSet<>();
            for (Map<String, Object> a : acts) if (k.equals(s(a.get("to_status")))) ids.add(id(a.get("listing_id")));
            actCnt.put(k, ids.size());
        }
        Double avg = null;
        if (!dl.isEmpty()) {
            double t = 0;
            for (double d : dl) t += d;
            avg = Math.round(t / dl.size() * 10) / 10.0;
        }
        Map<String, Object> summary = Json.of("detected", n, "high", lv.get("높음"), "medium", lv.get("중간"), "low", lv.get("낮음"),
                "acted", acted, "done", done, "done_rate", rate(done, n), "open", open, "false", st.get("오탐"),
                "relist", relist, "manual", manual, "avg_days", avg,
                "act_request", actCnt.get("차단요청"), "act_blocked", actCnt.get("차단완료"),
                "act_referred", actCnt.get("수사의뢰"), "act_false", actCnt.get("오탐"));

        // 월별
        List<Object> monthly = new ArrayList<>();
        Calendar m = Calendar.getInstance();
        m.setTime(sd);
        m.set(Calendar.DAY_OF_MONTH, 1);
        Calendar endM = Calendar.getInstance();
        endM.setTime(ed);
        while (m.get(Calendar.YEAR) * 12 + m.get(Calendar.MONTH) <= endM.get(Calendar.YEAR) * 12 + endM.get(Calendar.MONTH)) {
            String key = String.format(Locale.ROOT, "%04d-%02d", m.get(Calendar.YEAR), m.get(Calendar.MONTH) + 1);
            int det = 0, high = 0;
            for (Map<String, Object> r : rows)
                if (s(r.get("first_seen")).startsWith(key)) { det++; if ("높음".equals(s(r.get("level")))) high++; }
            Map<String, Object> mm = Json.of("month", key, "detected", det, "high", high);
            for (String k : ACTION) {
                Set<Long> ids = new HashSet<>();
                for (Map<String, Object> a : acts)
                    if (s(a.get("ts")).startsWith(key) && k.equals(s(a.get("to_status")))) ids.add(id(a.get("listing_id")));
                mm.put(k, ids.size());
            }
            monthly.add(mm);
            m.add(Calendar.MONTH, 1);
        }

        // 플랫폼별
        Map<String, Map<String, Object>> plats = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            String pf = s(r.get("platform"));
            Map<String, Object> p = plats.computeIfAbsent(pf, k -> Json.of("platform", k, "detected", 0, "high", 0, "done", 0, "open", 0));
            inc(p, "detected", true);
            inc(p, "high", "높음".equals(s(r.get("level"))));
            inc(p, "done", DONE.contains(s(r.get("status"))));
            inc(p, "open", Arrays.asList("신규", "검토중", "보류").contains(s(r.get("status"))));
        }
        List<Map<String, Object>> platforms = new ArrayList<>(plats.values());
        platforms.sort((a, b) -> {
            int c1 = Integer.compare(Json.num(b.get("detected"), 0), Json.num(a.get("detected"), 0));
            if (c1 != 0) return c1;
            int ia = channelOrder.indexOf(s(a.get("platform"))), ib = channelOrder.indexOf(s(b.get("platform")));
            ia = ia < 0 ? 99 : ia;
            ib = ib < 0 ? 99 : ib;
            if (ia != ib) return Integer.compare(ia, ib);
            return s(a.get("platform")).compareTo(s(b.get("platform")));
        });
        for (Map<String, Object> p : platforms) p.put("rate", rate(Json.num(p.get("done"), 0), Json.num(p.get("detected"), 0)));

        // 어구 유형별
        Map<String, Map<String, Object>> cats = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            List<String> cs;
            try { cs = Json.strings(Json.parse(s(r.get("categories")).isEmpty() ? "[]" : s(r.get("categories")))); }
            catch (Exception ex) { cs = new ArrayList<>(); }
            if (cs.isEmpty()) cs = Arrays.asList("(분류 없음)");
            for (String k : cs) {
                Map<String, Object> x = cats.computeIfAbsent(k, kk -> Json.of("category", catNames.getOrDefault(kk, kk), "detected", 0, "high", 0, "done", 0));
                inc(x, "detected", true);
                inc(x, "high", "높음".equals(s(r.get("level"))));
                inc(x, "done", DONE.contains(s(r.get("status"))));
            }
        }
        List<Map<String, Object>> categories = new ArrayList<>(cats.values());
        categories.sort((a, b) -> {
            int c1 = Integer.compare(Json.num(b.get("detected"), 0), Json.num(a.get("detected"), 0));
            return c1 != 0 ? c1 : s(a.get("category")).compareTo(s(b.get("category")));
        });
        for (Map<String, Object> x : categories) x.put("rate", rate(Json.num(x.get("done"), 0), Json.num(x.get("detected"), 0)));

        List<Object> statuses = new ArrayList<>();
        for (String k : STATUS_ORDER) statuses.add(Json.of("status", k, "n", st.get(k), "pct", rate(st.get(k), n)));
        List<Object> highList = new ArrayList<>();
        for (Map<String, Object> r : rows) if ("높음".equals(s(r.get("level")))) highList.add(r);
        return Json.of("start", start, "end", end,
                "generated_at", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.ROOT).format(new Date()),
                "summary", summary, "monthly", monthly, "platforms", platforms, "categories", categories,
                "statuses", statuses, "actions", acts, "high_list", highList);
    }

    static String shift(String month, int k) {
        int y = Integer.parseInt(month.substring(0, 4)), m = Integer.parseInt(month.substring(5, 7)) + k;
        while (m < 1) { y--; m += 12; }
        while (m > 12) { y++; m -= 12; }
        return String.format(Locale.ROOT, "%04d-%02d", y, m);
    }

    private static Map<String, Object> monthStats(List<Map<String, Object>> rows, List<Map<String, Object>> acts, String m) {
        int det = 0;
        Map<String, Object> d = new LinkedHashMap<>();
        Map<String, Integer> lv = new HashMap<>();
        for (Map<String, Object> r : rows)
            if (s(r.get("first_seen")).startsWith(m)) { det++; lv.merge(s(r.get("level")), 1, Integer::sum); }
        d.put("detected", det);
        for (String k : LEVELS) d.put(k, lv.getOrDefault(k, 0));
        for (String k : Arrays.asList("차단요청", "차단완료", "수사의뢰", "오탐")) {
            Set<Long> ids = new HashSet<>();
            for (Map<String, Object> a : acts) if (s(a.get("ts")).startsWith(m) && k.equals(s(a.get("to_status")))) ids.add(id(a.get("listing_id")));
            d.put(k, ids.size());
        }
        return d;
    }

    /** 보고용 대시보드(첫 시트): 종료일까지 누적 + 이번 달·지난 달 비교 + 최근 12개월 */
    public static Map<String, Object> dashboard(Store store, Map<String, String> catNames, String end, List<String> channelOrder) {
        Date ed = day(end);
        Calendar cal = Calendar.getInstance();
        cal.setTime(ed);
        cal.add(Calendar.DATE, 1);
        String hi = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(cal.getTime());
        Db db = store.db();
        List<Map<String, Object>> rows = db.query("SELECT id, platform, level, status, categories, first_seen FROM v_sale WHERE first_seen < ?", hi);
        List<Map<String, Object>> acts = db.query("SELECT h.ts, h.listing_id, h.to_status FROM history h JOIN v_sale l ON l.id = h.listing_id"
                + " WHERE h.action='상태변경' AND h.ts < ?", hi);
        String M = end.substring(0, 7), P = shift(M, -1);
        Map<String, Object> cur = monthStats(rows, acts, M), prev = monthStats(rows, acts, P);
        Map<String, Object> total = new LinkedHashMap<>();
        total.put("detected", rows.size());
        for (String k : LEVELS) { int c0 = 0; for (Map<String, Object> r : rows) if (k.equals(s(r.get("level")))) c0++; total.put(k, c0); }
        for (String k : Arrays.asList("차단요청", "차단완료", "수사의뢰", "오탐")) {
            Set<Long> ids = new HashSet<>();
            for (Map<String, Object> a : acts) if (k.equals(s(a.get("to_status")))) ids.add(id(a.get("listing_id")));
            total.put(k, ids.size());
        }
        Map<String, Object> now = new LinkedHashMap<>();
        for (String k : STATUS_ORDER) { int c0 = 0; for (Map<String, Object> r : rows) if (k.equals(s(r.get("status")))) c0++; now.put(k, c0); }
        int done = Json.num(now.get("차단완료"), 0) + Json.num(now.get("수사의뢰"), 0);
        int n = rows.size();
        List<Object> months = new ArrayList<>();
        for (int k = 11; k >= 0; k--) {
            String m = shift(M, -k);
            Map<String, Object> st = monthStats(rows, acts, m);
            months.add(Json.of("month", m, "detected", st.get("detected"), "high", st.get("높음"), "차단완료", st.get("차단완료"),
                    "수사의뢰", st.get("수사의뢰"), "last_year", monthStats(rows, acts, shift(m, -12)).get("detected")));
        }
        return Json.of("end", end, "month", M, "prev_month", P, "cur", cur, "prev", prev, "total", total, "status_now", now,
                "done", done, "done_rate", rate(done, n), "top_platforms", top(rows, false, catNames, channelOrder, n),
                "top_categories", top(rows, true, catNames, channelOrder, n), "months", months);
    }

    private static List<Object> top(List<Map<String, Object>> rows, boolean byCat, Map<String, String> names, List<String> order, int n) {
        Map<String, Map<String, Object>> agg = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            List<String> ks;
            if (byCat) {
                try { ks = Json.strings(Json.parse(s(r.get("categories")).isEmpty() ? "[]" : s(r.get("categories")))); }
                catch (Exception ex) { ks = new ArrayList<>(); }
                if (ks.isEmpty()) ks = Arrays.asList("(분류 없음)");
            } else ks = Arrays.asList(s(r.get("platform")));
            for (String k : ks) {
                Map<String, Object> x = agg.computeIfAbsent(k, kk -> Json.of("name", byCat ? names.getOrDefault(kk, kk) : kk, "detected", 0, "high", 0, "done", 0));
                inc(x, "detected", true);
                inc(x, "high", "높음".equals(s(r.get("level"))));
                inc(x, "done", "차단완료".equals(s(r.get("status"))));
            }
        }
        List<Map<String, Object>> l = new ArrayList<>(agg.values());
        l.sort((a, b) -> {
            int c1 = Integer.compare(Json.num(b.get("detected"), 0), Json.num(a.get("detected"), 0));
            if (c1 != 0) return c1;
            int ia = order.indexOf(s(a.get("name"))), ib = order.indexOf(s(b.get("name")));
            ia = ia < 0 ? 99 : ia;
            ib = ib < 0 ? 99 : ib;
            if (ia != ib) return Integer.compare(ia, ib);
            return s(a.get("name")).compareTo(s(b.get("name")));
        });
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < Math.min(5, l.size()); i++) {
            Map<String, Object> x = l.get(i);
            x.put("share", rate(Json.num(x.get("detected"), 0), n));
            out.add(x);
        }
        return out;
    }

    /** 플랫폼 × 어구 유형 교차표 (월별: 선택 기간의 달마다 / 연도별: 처음 탐지된 해 ~ 종료일이 든 해) */
    public static Map<String, Object> crosstab(Store store, List<String[]> cats, String start, String end, List<String> channelOrder) {
        Date sd = day(start), ed = day(end);
        Calendar cal = Calendar.getInstance();
        cal.setTime(ed);
        cal.add(Calendar.DATE, 1);
        String hi = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(cal.getTime());
        List<Map<String, Object>> rows = store.db().query("SELECT platform, categories, first_seen FROM v_sale WHERE first_seen < ? ORDER BY first_seen", hi);
        List<String> keys = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (String[] c0 : cats) { keys.add(c0[0]); names.add(c0[1]); }
        names.add("분류 없음");
        List<Object> monthly = new ArrayList<>();
        Calendar m = Calendar.getInstance();
        m.setTime(sd);
        m.set(Calendar.DAY_OF_MONTH, 1);
        Calendar endM = Calendar.getInstance();
        endM.setTime(ed);
        while (m.get(Calendar.YEAR) * 12 + m.get(Calendar.MONTH) <= endM.get(Calendar.YEAR) * 12 + endM.get(Calendar.MONTH)) {
            String key = String.format(Locale.ROOT, "%04d-%02d", m.get(Calendar.YEAR), m.get(Calendar.MONTH) + 1);
            List<Map<String, Object>> rs = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                String fs = s(r.get("first_seen"));
                String d10 = fs.length() >= 10 ? fs.substring(0, 10) : fs;
                if (fs.startsWith(key) && d10.compareTo(start) >= 0 && d10.compareTo(end) <= 0) rs.add(r);
            }
            monthly.add(block(key.replace("-", "."), rs, keys, channelOrder));
            m.add(Calendar.MONTH, 1);
        }
        List<Object> years = new ArrayList<>();
        int edY = endM.get(Calendar.YEAR);
        int firstY = rows.isEmpty() ? edY : Integer.parseInt(s(rows.get(0).get("first_seen")).substring(0, 4));
        for (int y = firstY; y <= edY; y++) {
            List<Map<String, Object>> rs = new ArrayList<>();
            for (Map<String, Object> r : rows) if (s(r.get("first_seen")).startsWith(Integer.toString(y))) rs.add(r);
            years.add(block(y + "년", rs, keys, channelOrder));
        }
        return Json.of("cats", names, "monthly", monthly, "yearly", years);
    }

    private static Map<String, Object> block(String label, List<Map<String, Object>> rs, List<String> keys, List<String> order) {
        Map<String, Map<String, Object>> plats = new LinkedHashMap<>();
        for (Map<String, Object> r : rs) {
            List<String> cs;
            try { cs = Json.strings(Json.parse(s(r.get("categories")).isEmpty() ? "[]" : s(r.get("categories")))); }
            catch (Exception ex) { cs = new ArrayList<>(); }
            String pf = s(r.get("platform"));
            Map<String, Object> x = plats.computeIfAbsent(pf, k -> {
                List<Object> cnt = new ArrayList<>();
                for (int i = 0; i <= keys.size(); i++) cnt.add(0);
                return Json.of("platform", k, "counts", cnt, "total", 0);
            });
            inc(x, "total", true);
            List<Object> cnt = Json.list(x.get("counts"));
            boolean hit = false;
            for (String k : cs) {
                int i = keys.indexOf(k);
                if (i >= 0) { cnt.set(i, Json.num(cnt.get(i), 0) + 1); hit = true; }
            }
            if (!hit) cnt.set(keys.size(), Json.num(cnt.get(keys.size()), 0) + 1);
        }
        List<Map<String, Object>> lst = new ArrayList<>(plats.values());
        lst.sort((a, b) -> {
            int c1 = Integer.compare(Json.num(b.get("total"), 0), Json.num(a.get("total"), 0));
            if (c1 != 0) return c1;
            int ia = order.indexOf(s(a.get("platform"))), ib = order.indexOf(s(b.get("platform")));
            ia = ia < 0 ? 99 : ia;
            ib = ib < 0 ? 99 : ib;
            if (ia != ib) return Integer.compare(ia, ib);
            return s(a.get("platform")).compareTo(s(b.get("platform")));
        });
        List<Object> col = new ArrayList<>();
        for (int i = 0; i <= keys.size(); i++) {
            int t = 0;
            for (Map<String, Object> x : lst) t += Json.num(Json.list(x.get("counts")).get(i), 0);
            col.add(t);
        }
        return Json.of("period", label, "rows", new ArrayList<Object>(lst), "col_totals", col, "total", rs.size());
    }

    static Xlsx.Sheet crossSheet(String name, String title, String subtitle, List<String> catNames, List<Object> blocks) {
        int nc = catNames.size();
        List<Integer> show = new ArrayList<>();
        for (int i = 0; i < nc; i++) {
            boolean any = i < nc - 1;
            if (!any) for (Object b : blocks) if (Json.num(Json.list(Json.map(b).get("col_totals")).get(i), 0) != 0) { any = true; break; }
            if (any) show.add(i);
        }
        Xlsx.Sheet sh = new Xlsx.Sheet(name, null);
        sh.free = true;
        sh.widths = new double[show.size() + 2];
        sh.widths[0] = 16;
        for (int j = 1; j <= show.size(); j++) sh.widths[j] = 14;
        sh.widths[show.size() + 1] = 10;
        int r = 1;
        sh.put(r, 0, title, 14); sh.heights.put(r, 30.0); r++;
        sh.put(r, 0, subtitle, 7); r++;
        sh.put(r, 0, "※ 한 글이 여러 어구 유형에 해당하면 각 유형에 1건씩 셉니다. '합계'는 글 수라서 유형별 칸을 더한 값보다 작을 수 있습니다.", 7);
        r += 2;
        for (Object bo : blocks) {
            Map<String, Object> b = Json.map(bo);
            sh.put(r, 0, "■ " + s(b.get("period")) + "   (판매글 " + c(n(b, "total")) + "건)", 15); sh.heights.put(r, 22.0); r++;
            sh.put(r, 0, "플랫폼", 1);
            for (int j = 0; j < show.size(); j++) sh.put(r, j + 1, catNames.get(show.get(j)), 1);
            sh.put(r, show.size() + 1, "합계", 1);
            sh.heights.put(r, 34.0); r++;
            List<Object> rows = Json.list(b.get("rows"));
            if (rows.isEmpty()) {
                sh.put(r, 0, "탐지 없음", 0);
                for (int j = 1; j < show.size() + 2; j++) sh.put(r, j, 0L, 23);
                r++;
            }
            for (Object xo : rows) {
                Map<String, Object> x = Json.map(xo);
                List<Object> cnt = Json.list(x.get("counts"));
                sh.put(r, 0, s(x.get("platform")), 0);
                for (int j = 0; j < show.size(); j++) sh.put(r, j + 1, (long) Json.num(cnt.get(show.get(j)), 0), 23);
                sh.put(r, show.size() + 1, n(x, "total"), 11);
                r++;
            }
            List<Object> col = Json.list(b.get("col_totals"));
            sh.put(r, 0, "합계", 10);
            for (int j = 0; j < show.size(); j++) sh.put(r, j + 1, (long) Json.num(col.get(show.get(j)), 0), 11);
            sh.put(r, show.size() + 1, n(b, "total"), 11);
            r += 2;
        }
        return sh;
    }

    private static Double chg(long a, long b) { return b == 0 ? null : (double) (a - b) / b; }

    private static String mm(String m) { return Integer.parseInt(m.substring(5, 7)) + "월"; }

    private static String f1(double v) { return String.format(Locale.ROOT, "%.1f", v); }

    static Xlsx.Sheet dashboardSheet(Map<String, Object> d, Map<String, Object> rep, String org) {
        Xlsx.Sheet sh = new Xlsx.Sheet("실적 대시보드", null);
        sh.free = true;
        sh.orientation = "portrait";
        sh.widths = new double[]{22, 24, 18, 14, 14, 15};
        Map<String, Object> cur = Json.map(d.get("cur")), prev = Json.map(d.get("prev")), tot = Json.map(d.get("total")), now = Json.map(d.get("status_now"));
        long n = n(tot, "detected");
        String M = s(d.get("month")), P = s(d.get("prev_month"));
        Double ch = chg(n(cur, "detected"), n(prev, "detected"));
        String chs = ch != null ? "전월 대비 " + String.format(Locale.ROOT, "%+.1f%%", ch * 100) : (n(prev, "detected") == 0 ? "전월 0건" : "");
        int r = 1;
        sh.put(r, 0, "온라인 불법어구 판매 모니터링 실적", 14); sh.heights.put(r, 30.0); r++;
        sh.put(r, 0, "집계 기간 " + p(s(rep.get("start"))) + " ~ " + p(s(rep.get("end"))) + "   ·   작성 " + s(rep.get("generated_at")).replace('T', ' ')
                + "   ·   기준 월 " + M.replace("-", ".") + (org != null && !org.isEmpty() ? "   ·   " + org : "") + "   ·   실제 점검 결과", 7);
        r++;
        List<Object> tps = Json.list(d.get("top_platforms")), tcs = Json.list(d.get("top_categories"));
        Map<String, Object> tp = tps.isEmpty() ? null : Json.map(tps.get(0)), tc = tcs.isEmpty() ? null : Json.map(tcs.get(0));
        String line1 = "▶ " + mm(M) + " 탐지 " + c(n(cur, "detected")) + "건" + (chs.isEmpty() ? "" : "(" + chs + ")")
                + " · 누적 차단 완료 " + c(n(now, "차단완료")) + "건 · 수사 의뢰 " + c(n(now, "수사의뢰")) + "건 (오탐 " + c(n(now, "오탐")) + "건)";
        List<String> parts = new ArrayList<>();
        if (tp != null) parts.add("최다 플랫폼 " + tp.get("name") + "(" + f1(Json.dbl(tp.get("share"), 0) * 100) + "%)");
        if (tc != null) parts.add("최다 어구 유형 " + tc.get("name") + "(" + f1(Json.dbl(tc.get("share"), 0) * 100) + "%)");
        String line2 = parts.isEmpty() ? "▶ 아직 탐지된 판매글이 없습니다" : "▶ " + String.join(" · ", parts);
        for (String line : new String[]{line1, line2}) {
            sh.put(r, 0, line, 20);
            for (int cc = 1; cc < 6; cc++) sh.put(r, cc, "", 20);
            sh.merges.add("A" + r + ":F" + r);
            sh.heights.put(r, 20.0);
            r++;
        }
        r++;
        sh.put(r, 0, "1. 핵심 지표", 15); sh.heights.put(r, 22.0); r++;
        Object[][] tiles = {
                {"누적 탐지", n, 17, "오탐 " + c(n(now, "오탐")) + "건 포함"},
                {"이번 달 탐지 (" + mm(M) + ")", n(cur, "detected"), 17, chs.isEmpty() ? "-" : chs},
                {"고위험", n(tot, "높음"), 17, "누적 탐지의 " + f1(rate(n(tot, "높음"), n) * 100) + "%"},
                {"차단 완료", n(now, "차단완료"), 17, "현재 상태 기준"},
                {"수사 의뢰", n(now, "수사의뢰"), 17, "현재 상태 기준"},
                {"조치 완료율", Json.dbl(d.get("done_rate"), 0), 18, "(차단완료+수사의뢰) ÷ 탐지"},
        };
        for (int i = 0; i < tiles.length; i++) {
            sh.put(r, i, tiles[i][0], 16);
            sh.put(r + 1, i, tiles[i][1], (Integer) tiles[i][2]);
            sh.put(r + 2, i, tiles[i][3], 19);
        }
        sh.heights.put(r, 22.0); sh.heights.put(r + 1, 40.0); sh.heights.put(r + 2, 30.0);
        r += 4;
        sh.put(r, 0, "2. 월간 실적 (" + mm(M) + " vs " + mm(P) + ")", 15); sh.heights.put(r, 22.0); r++;
        String[] hd = {"구분", "이번 달 (" + M.replace("-", ".") + ".)", "지난 달 (" + P.replace("-", ".") + ".)", "증감", "증감률", "누계"};
        for (int i = 0; i < hd.length; i++) sh.put(r, i, hd[i], 1);
        sh.heights.put(r, 22.0); r++;
        Object[][] lines = {{"탐지 (판매글)", "detected", 25}, {"  고위험", "높음", 0}, {"  중간", "중간", 0}, {"  낮음", "낮음", 0},
                {"조치: 차단요청", "차단요청", 0}, {"조치: 차단완료", "차단완료", 0}, {"조치: 수사의뢰", "수사의뢰", 0}, {"조치: 오탐", "오탐", 0}};
        for (Object[] l : lines) {
            String k = (String) l[1];
            long a = n(cur, k), b = n(prev, k);
            Double cg = chg(a, b);
            sh.put(r, 0, l[0], (Integer) l[2]); sh.put(r, 1, a, 23); sh.put(r, 2, b, 23); sh.put(r, 3, a - b, 21);
            if (cg != null) sh.put(r, 4, cg, 22); else sh.put(r, 4, "-", 24);
            sh.put(r, 5, n(tot, k), 23);
            r++;
        }
        r++;
        Object[][] tops = {{"3. 플랫폼별 탐지 상위 5 (누적)", tps, "플랫폼"}, {"4. 어구 유형별 탐지 상위 5 (누적)", tcs, "어구 유형"}};
        for (Object[] t : tops) {
            sh.put(r, 0, t[0], 15); sh.heights.put(r, 22.0); r++;
            String[] h2 = {"순위", (String) t[2], "탐지 건수", "비중", "고위험", "차단 완료"};
            for (int i = 0; i < h2.length; i++) sh.put(r, i, h2[i], 1);
            sh.heights.put(r, 22.0); r++;
            int first = r;
            List<Object> items = Json.list(t[1]);
            if (items.isEmpty()) {
                sh.put(r, 0, "-", 24); sh.put(r, 1, "탐지된 판매글이 없습니다", 0);
                for (int cc = 2; cc < 6; cc++) sh.put(r, cc, "", 0);
                r++;
            }
            int k = 0;
            for (Object o : items) {
                Map<String, Object> x = Json.map(o);
                k++;
                sh.put(r, 0, (long) k, 24); sh.put(r, 1, s(x.get("name")), 0); sh.put(r, 2, n(x, "detected"), 23);
                sh.put(r, 3, Json.dbl(x.get("share"), 0), 8); sh.put(r, 4, n(x, "high"), 23); sh.put(r, 5, n(x, "done"), 23);
                r++;
            }
            if (!items.isEmpty()) sh.bars.add("C" + first + ":C" + (r - 1));
            r++;
        }
        sh.put(r, 0, "5. 최근 12개월 추이", 15); sh.heights.put(r, 22.0); r++;
        String[] h3 = {"월", "탐지", "고위험", "차단 완료", "수사 의뢰", "전년 동월 탐지"};
        for (int i = 0; i < h3.length; i++) sh.put(r, i, h3[i], 1);
        sh.heights.put(r, 22.0); r++;
        int first = r;
        for (Object o : Json.list(d.get("months"))) {
            Map<String, Object> x = Json.map(o);
            sh.put(r, 0, s(x.get("month")).replace("-", "."), 24); sh.put(r, 1, n(x, "detected"), 23); sh.put(r, 2, n(x, "high"), 23);
            sh.put(r, 3, n(x, "차단완료"), 23); sh.put(r, 4, n(x, "수사의뢰"), 23); sh.put(r, 5, n(x, "last_year"), 23);
            r++;
        }
        sh.bars.add("B" + first + ":B" + (r - 1));
        r++;
        for (String note : new String[]{
                "※ 탐지: 판매글 판별을 통과한 글이 처음 수집된 날 기준(후기·정보글·제외 주소는 빠짐). 누계·누적은 종료일까지 전체.",
                "※ 조치: 그 달에 처리 상태를 '차단요청·차단완료·수사의뢰·오탐'으로 바꾼 글 수(같은 글은 1건, 처리 이력 기준).",
                "※ 핵심 지표의 차단 완료·수사 의뢰·조치 완료율은 지금의 처리 상태 기준입니다.",
                "※ 선택한 집계 기간의 상세(월별·플랫폼별·어구 유형별·처리 현황·조치 내역·고위험 목록)는 뒤쪽 시트에 있습니다."}) {
            sh.put(r, 0, note, 7);
            r++;
        }
        return sh;
    }

    private static void inc(Map<String, Object> m, String k, boolean yes) {
        if (yes) m.put(k, Json.num(m.get(k), 0) + 1);
    }

    private static String c(long v) { return String.format(Locale.ROOT, "%,d", v); }

    private static long n(Map<String, Object> m, String k) { return (long) Json.dbl(m.get(k), 0); }

    public static List<String> highlights(Map<String, Object> rep) {
        Map<String, Object> s = Json.map(rep.get("summary"));
        List<String> out = new ArrayList<>();
        out.add("기간 중 온라인 불법어구 판매글 " + c(n(s, "detected")) + "건 탐지 (고위험 " + c(n(s, "high")) + "건, 중간 " + c(n(s, "medium")) + "건, 낮음 " + c(n(s, "low")) + "건)");
        out.add("기간 중 조치 실적: 차단요청 " + c(n(s, "act_request")) + "건, 차단완료 " + c(n(s, "act_blocked")) + "건, 수사의뢰 " + c(n(s, "act_referred")) + "건");
        out.add("기간 탐지분 처리 현황: 조치 완료(차단완료·수사의뢰) " + c(n(s, "done")) + "건("
                + String.format(Locale.ROOT, "%.1f", Json.dbl(s.get("done_rate"), 0) * 100) + "%), 미처리 " + c(n(s, "open")) + "건, 오탐 " + c(n(s, "false")) + "건");
        List<Object> pl = Json.list(rep.get("platforms"));
        if (!pl.isEmpty()) {
            List<String> t = new ArrayList<>();
            for (int i = 0; i < Math.min(3, pl.size()); i++) { Map<String, Object> p = Json.map(pl.get(i)); t.add(p.get("platform") + " " + c(n(p, "detected")) + "건"); }
            out.add("탐지가 많은 플랫폼: " + String.join(", ", t));
        }
        List<Object> ca = Json.list(rep.get("categories"));
        if (!ca.isEmpty()) {
            List<String> t = new ArrayList<>();
            for (int i = 0; i < Math.min(3, ca.size()); i++) { Map<String, Object> x = Json.map(ca.get(i)); t.add(x.get("category") + " " + c(n(x, "detected")) + "건"); }
            out.add("주요 어구 유형: " + String.join(", ", t));
        }
        if (s.get("avg_days") != null) out.add("탐지 후 첫 조치까지 평균 " + String.format(Locale.ROOT, "%.1f", Json.dbl(s.get("avg_days"), 0)) + "일");
        if (n(s, "relist") > 0) out.add("차단 후 재등록 의심 " + c(n(s, "relist")) + "건");
        return out;
    }

    private static String p(String x) { return x.replace("-", "."); }

    private static String t16(Object o) {
        String x = s(o);
        return (x.length() > 16 ? x.substring(0, 16) : x).replace('T', ' ');
    }

    private static List<Xlsx.Col> cols(Object... spec) {
        List<Xlsx.Col> l = new ArrayList<>();
        for (int i = 0; i < spec.length; i += 3) l.add(new Xlsx.Col((String) spec[i], ((Number) spec[i + 1]).doubleValue(), (String) spec[i + 2]));
        return l;
    }

    private static List<Object> row(Object... v) { return new ArrayList<>(Arrays.asList(v)); }

    public static byte[] buildXlsx(Map<String, Object> rep, String org) throws IOException {
        Map<String, Object> s = Json.map(rep.get("summary"));
        String period = "보고 기간: " + p(s(rep.get("start"))) + " ~ " + p(s(rep.get("end"))) + "   ·   작성: " + s(rep.get("generated_at")).replace('T', ' ')
                + (org != null && !org.isEmpty() ? "   ·   " + org : "");
        String title = "온라인 불법어구 유통 모니터링 실적";
        List<Xlsx.Sheet> sheets = new ArrayList<>();
        if (rep.get("dashboard") != null) sheets.add(dashboardSheet(Json.map(rep.get("dashboard")), rep, org));

        Xlsx.Sheet k = new Xlsx.Sheet("보고요약", cols("항목", 28, "text", "값", 14, "mixed", "설명", 62, "text"));
        k.title = title; k.subtitle = period; k.orientation = "portrait";
        k.notes.add("■ 주요 내용");
        for (String h : highlights(rep)) k.notes.add("  · " + h);
        Object avg = s.get("avg_days") != null ? new Xlsx.Cell(Json.dbl(s.get("avg_days"), 0), "dec") : "-";
        Object[][] kpi = {
                {"판매글 탐지", n(s, "detected"), "기간 중 처음 탐지된 판매글(판매글 판별 통과, 제외 주소 제외)"},
                {"  고위험", n(s, "high"), "위험도 '높음'"},
                {"  중간", n(s, "medium"), ""},
                {"  낮음", n(s, "low"), ""},
                {"차단요청 (기간 중 조치)", n(s, "act_request"), "기간 중 '차단요청'으로 처리한 글 수"},
                {"차단완료 (기간 중 조치)", n(s, "act_blocked"), "기간 중 '차단완료'로 처리한 글 수"},
                {"수사의뢰 (기간 중 조치)", n(s, "act_referred"), "기간 중 '수사의뢰'로 처리한 글 수"},
                {"조치 완료 (기간 탐지분)", n(s, "done"), "기간 탐지분 중 현재 차단완료·수사의뢰 상태"},
                {"조치 완료율", new Xlsx.Cell(Json.dbl(s.get("done_rate"), 0), "pct"), "조치 완료 ÷ 판매글 탐지"},
                {"미처리 (기간 탐지분)", n(s, "open"), "현재 신규·검토중·보류 상태"},
                {"오탐 처리", n(s, "false"), "판매글이 아니거나 불법어구가 아닌 것으로 확인"},
                {"재등록 의심", n(s, "relist"), "차단·수사의뢰된 글과 같은 상품이 다시 올라온 경우"},
                {"수동 등록", n(s, "manual"), "직원이 직접 등록한 글(공유·일괄 등록 포함)"},
                {"첫 조치까지 평균 일수", avg, "탐지 → 처음 차단요청·차단완료·수사의뢰까지"},
        };
        for (Object[] r : kpi) k.rows.add(row(r));
        sheets.add(k);

        Xlsx.Sheet mo = new Xlsx.Sheet("월별 추이", cols("월", 12, "text", "판매글 탐지", 13, "num", "고위험", 11, "num",
                "차단요청", 11, "num", "차단완료", 11, "num", "수사의뢰", 11, "num"));
        mo.title = "월별 탐지·조치 추이"; mo.subtitle = period; mo.databar.add(1);
        long[] tot = new long[5];
        for (Object o : Json.list(rep.get("monthly"))) {
            Map<String, Object> x = Json.map(o);
            long[] v = {n(x, "detected"), n(x, "high"), n(x, "차단요청"), n(x, "차단완료"), n(x, "수사의뢰")};
            for (int i = 0; i < 5; i++) tot[i] += v[i];
            mo.rows.add(row(s(x.get("month")).replace("-", "."), v[0], v[1], v[2], v[3], v[4]));
        }
        mo.total = row("합계", tot[0], tot[1], tot[2], tot[3], tot[4]);
        sheets.add(mo);

        Xlsx.Sheet pl = new Xlsx.Sheet("플랫폼별", cols("플랫폼", 16, "text", "판매글 탐지", 13, "num", "고위험", 11, "num",
                "조치 완료", 11, "num", "미처리", 11, "num", "조치 완료율", 12, "pct"));
        pl.title = "플랫폼별 탐지·조치 현황"; pl.subtitle = period + "   ·   기간 탐지분 기준"; pl.databar.add(1);
        for (Object o : Json.list(rep.get("platforms"))) {
            Map<String, Object> x = Json.map(o);
            pl.rows.add(row(x.get("platform"), n(x, "detected"), n(x, "high"), n(x, "done"), n(x, "open"), Json.dbl(x.get("rate"), 0)));
        }
        pl.total = row("합계", n(s, "detected"), n(s, "high"), n(s, "done"), n(s, "open"), Json.dbl(s.get("done_rate"), 0));
        sheets.add(pl);

        Xlsx.Sheet ca = new Xlsx.Sheet("어구 유형별", cols("어구 유형", 26, "text", "판매글 탐지", 13, "num", "고위험", 11, "num",
                "조치 완료", 11, "num", "조치 완료율", 12, "pct"));
        ca.title = "어구 유형별 탐지·조치 현황"; ca.subtitle = period + "   ·   한 글이 여러 유형에 해당하면 각각 셈"; ca.databar.add(1);
        for (Object o : Json.list(rep.get("categories"))) {
            Map<String, Object> x = Json.map(o);
            ca.rows.add(row(x.get("category"), n(x, "detected"), n(x, "high"), n(x, "done"), Json.dbl(x.get("rate"), 0)));
        }
        sheets.add(ca);

        if (rep.get("cross") != null) {
            Map<String, Object> cr = Json.map(rep.get("cross"));
            List<String> cn = Json.strings(cr.get("cats"));
            sheets.add(crossSheet("월별 플랫폼×어구", "월별 플랫폼 × 어구 유형", period, cn, Json.list(cr.get("monthly"))));
            sheets.add(crossSheet("연도별 플랫폼×어구", "연도별 플랫폼 × 어구 유형",
                    "처음 탐지된 해부터 " + p(s(rep.get("end"))) + "까지 전체 자료   ·   작성: " + s(rep.get("generated_at")).replace('T', ' ')
                            + (org != null && !org.isEmpty() ? "   ·   " + org : ""), cn, Json.list(cr.get("yearly"))));
        }

        Xlsx.Sheet stt = new Xlsx.Sheet("처리 현황", cols("처리 상태", 14, "text", "건수", 11, "num", "비율", 11, "pct"));
        stt.title = "처리 상태별 현황"; stt.subtitle = period + "   ·   기간 탐지분의 현재 상태"; stt.databar.add(1); stt.orientation = "portrait";
        for (Object o : Json.list(rep.get("statuses"))) {
            Map<String, Object> x = Json.map(o);
            stt.rows.add(row(x.get("status"), n(x, "n"), Json.dbl(x.get("pct"), 0)));
        }
        stt.total = row("합계", n(s, "detected"), n(s, "detected") > 0 ? 1.0 : 0.0);
        sheets.add(stt);

        Xlsx.Sheet ac = new Xlsx.Sheet("조치 내역", cols("일시", 17, "text", "담당자", 10, "text", "번호", 7, "num", "플랫폼", 12, "text",
                "제목", 46, "text", "이전 상태", 10, "text", "변경 상태", 10, "text", "메모", 36, "text", "URL", 40, "url"));
        ac.title = "조치(처리 상태 변경) 내역"; ac.subtitle = period; ac.autofilter = true;
        for (Object o : Json.list(rep.get("actions"))) {
            Map<String, Object> a = Json.map(o);
            ac.rows.add(row(t16(a.get("ts")), s(a.get("user")), n(a, "listing_id"), s(a.get("platform")), s(a.get("title")),
                    s(a.get("from_status")), s(a.get("to_status")), a.containsKey("memo") ? s(a.get("memo")) : s(a.get("note")), s(a.get("url"))));
        }
        sheets.add(ac);

        Xlsx.Sheet hi = new Xlsx.Sheet("고위험 목록", cols("번호", 7, "num", "최초 탐지", 17, "text", "플랫폼", 12, "text", "제목", 50, "text",
                "점수", 7, "num", "처리 상태", 10, "text", "메모", 30, "text", "URL", 40, "url"));
        hi.title = "고위험 판매글 목록"; hi.subtitle = period; hi.autofilter = true;
        for (Object o : Json.list(rep.get("high_list"))) {
            Map<String, Object> r = Json.map(o);
            hi.rows.add(row(n(r, "id"), t16(r.get("first_seen")), s(r.get("platform")), s(r.get("title")), n(r, "score"),
                    s(r.get("status")), ws(r.get("note")), s(r.get("url"))));
        }
        sheets.add(hi);
        return Xlsx.buildBook(sheets, title);
    }

    public static String fileName(Map<String, Object> rep) {
        return "불법어구_모니터링_실적보고_" + s(rep.get("start")).replace("-", "") + "-" + s(rep.get("end")).replace("-", "") + ".xlsx";
    }
}
