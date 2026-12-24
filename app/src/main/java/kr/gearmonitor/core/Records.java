package kr.gearmonitor.core;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 처리 기록 내보내기·가져오기 (.gmdata) — PC 버전 monitor/records.py와 같은 규칙.
 * 판매글·판정·처리 상태·처리 이력·제외 목록만 담고, API 키·설정·증거 파일(경로)은 넣지 않습니다.
 * 같은 글이 겹치면 처리 상태가 더 최근에 바뀐 쪽을 남기고, 처리 이력은 합칩니다.
 */
public final class Records {
    private Records() {}

    public static final String FORMAT = "GearMonitor-records";
    public static final int VERSION = 1;
    static final List<String> FIELDS = Arrays.asList("platform", "source_key", "url", "title", "price", "seller", "image",
            "description", "query", "first_seen", "last_seen", "seen_count", "score", "level", "status", "assignee", "note",
            "fingerprint", "evidence_hash", "sale", "manual", "excluded", "updated_at");
    static final List<String> JSON_FIELDS = Arrays.asList("categories", "analysis", "title_history");
    static final List<String> HIST = Arrays.asList("ts", "user", "action", "from_status", "to_status", "note");
    private static final String USER_ACTIONS = "('상태변경','메모')";
    private static final String HIST_COLS = "ts, user, action, from_status, to_status, note";

    public static String fileName() {
        return "GearMonitor-처리기록-" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(new Date()) + ".gmdata";
    }

    static String statusAt(List<Map<String, Object>> hist) {
        String m = "";
        for (Map<String, Object> h : hist) {
            String a = Json.str(h.get("action"), "");
            if (!a.equals("상태변경") && !a.equals("메모")) continue;
            String t = Json.str(h.get("ts"), "");
            if (t.compareTo(m) > 0) m = t;
        }
        return m;
    }

    private static long id(Object o) { return ((Number) o).longValue(); }

    /** DB 전체 → .gmdata 내용(UTF-8 바이트) */
    public static byte[] export(Store store, String device, String rulesVersion) {
        Db db = store.db();
        Map<Long, List<Map<String, Object>>> hist = new HashMap<>();
        for (Map<String, Object> h : db.query("SELECT listing_id, " + HIST_COLS + " FROM history ORDER BY id")) {
            if (h.get("listing_id") == null) continue;
            Map<String, Object> x = new LinkedHashMap<>();
            for (String k : HIST) x.put(k, h.get(k));
            hist.computeIfAbsent(id(h.get("listing_id")), k -> new ArrayList<>()).add(x);
        }
        Map<Long, List<Object>> keys = new HashMap<>();
        for (Map<String, Object> r : db.query("SELECT id, platform, source_key FROM listings"))
            keys.put(id(r.get("id")), Arrays.asList(r.get("platform"), r.get("source_key")));
        List<Object> items = new ArrayList<>();
        for (Map<String, Object> r : db.query("SELECT * FROM listings ORDER BY id")) {
            Map<String, Object> d = new LinkedHashMap<>();
            for (String k : FIELDS) d.put(k, r.get(k));
            for (String k : JSON_FIELDS) {
                Object v = r.get(k);
                try { d.put(k, v == null || v.toString().isEmpty() ? null : Json.parse(v.toString())); }
                catch (Exception ex) { d.put(k, null); }
            }
            d.put("relist_of_key", r.get("relist_of") == null ? null : keys.get(id(r.get("relist_of"))));
            List<Map<String, Object>> h = hist.getOrDefault(id(r.get("id")), new ArrayList<>());
            d.put("history", h);
            d.put("status_at", statusAt(h));
            items.add(d);
        }
        List<Object> blocks = new ArrayList<>();
        for (Map<String, Object> b : db.query("SELECT * FROM blocklist ORDER BY id"))
            blocks.add(Json.of("pattern", b.get("pattern"), "note", b.get("note"), "user", b.get("user"), "ts", b.get("ts")));
        Map<String, Object> out = Json.of("format", FORMAT, "version", VERSION, "exported_at", Store.now(),
                "exported_by", device, "rules_version", rulesVersion, "count", items.size(), "listings", items, "blocklist", blocks);
        return Json.write(out).getBytes(StandardCharsets.UTF_8);
    }

    /** 파일 내용 → Map (형식이 맞지 않으면 IllegalArgumentException) */
    public static Map<String, Object> parse(String text) {
        Object o;
        try {
            o = Json.parse(text.startsWith("\uFEFF") ? text.substring(1) : text);
        } catch (Exception ex) {
            throw new IllegalArgumentException("처리 기록 파일(.gmdata)이 아니거나 손상되었습니다.");
        }
        if (!(o instanceof Map) || !FORMAT.equals(Json.map(o).get("format")))
            throw new IllegalArgumentException("GearMonitor 처리 기록 파일이 아닙니다.");
        Map<String, Object> d = Json.map(o);
        if (Json.num(d.get("version"), 0) > VERSION)
            throw new IllegalArgumentException("더 새 버전 프로그램에서 만든 파일입니다. 앱을 업데이트한 뒤 가져오세요.");
        if (!(d.get("listings") instanceof List)) throw new IllegalArgumentException("처리 기록 파일에 게시물 목록이 없습니다.");
        return d;
    }

    private static Object jsonOrNull(Object v) { return v == null ? null : Json.write(v); }

    private static String hkey(Map<String, Object> h) {
        StringBuilder sb = new StringBuilder();
        for (String k : HIST) {
            Object v = h.get(k);
            sb.append(v == null ? "" : v.toString()).append('\u0001');
        }
        return sb.toString();
    }

    private static void insertHist(Db db, long lid, Map<String, Object> h) {
        db.exec("INSERT INTO history(listing_id, " + HIST_COLS + ") VALUES(?,?,?,?,?,?,?)",
                lid, h.get("ts"), h.get("user"), h.get("action"), h.get("from_status"), h.get("to_status"), h.get("note"));
    }

    /** 가져와 합치기. 결과 요약 반환 */
    public static synchronized Map<String, Object> importData(Store store, String text, String user) {
        Map<String, Object> data = parse(text);
        Db db = store.db();
        String at = Json.str(data.get("exported_at"), "");
        if (at.length() > 16) at = at.substring(0, 16);
        String src = Json.str(data.get("exported_by"), "다른 기기") + " " + at.replace('T', ' ');
        int total = 0, added = 0, updated = 0, kept = 0, same = 0, histAdded = 0, blocksAdded = 0, skipped = 0;
        List<Object[]> pendingRelist = new ArrayList<>();
        String ts = Store.now();
        db.begin();
        try {
            for (Object o : Json.list(data.get("listings"))) {
                if (!(o instanceof Map)) { skipped++; continue; }
                Map<String, Object> rec = Json.map(o);
                String pf = Json.str(rec.get("platform"), ""), sk = Json.str(rec.get("source_key"), "");
                if (pf.isEmpty() || sk.isEmpty()) { skipped++; continue; }
                total++;
                List<Map<String, Object>> hist = new ArrayList<>();
                for (Object h : Json.list(rec.get("history"))) if (h instanceof Map) hist.add(Json.map(h));
                String status = Store.STATUSES.contains(Json.str(rec.get("status"), "")) ? Json.str(rec.get("status"), "") : "신규";
                List<Map<String, Object>> found = db.query("SELECT * FROM listings WHERE platform=? AND source_key=?", pf, sk);
                if (found.isEmpty()) {
                    Map<String, Object> cols = new LinkedHashMap<>();
                    for (String k : FIELDS) cols.put(k, rec.get(k));
                    cols.put("status", status);
                    for (String k : JSON_FIELDS) cols.put(k, jsonOrNull(rec.get(k)));
                    if (cols.get("title_history") == null) cols.put("title_history", "[]");
                    cols.put("notified", 1L);  // 가져온 글로 고위험 알림이 쏟아지지 않게
                    StringBuilder names = new StringBuilder(), qs = new StringBuilder();
                    for (String k : cols.keySet()) {
                        names.append(names.length() > 0 ? ", " : "").append(k);
                        qs.append(qs.length() > 0 ? "," : "").append('?');
                    }
                    long lid = db.insert("INSERT INTO listings(" + names + ") VALUES(" + qs + ")", cols.values().toArray());
                    for (Map<String, Object> h : hist) { insertHist(db, lid, h); histAdded++; }
                    insertHist(db, lid, Json.of("ts", ts, "user", user, "action", "가져오기", "from_status", null,
                            "to_status", status, "note", "처리 기록 파일(" + src + ")에서 가져옴"));
                    if (rec.get("relist_of_key") instanceof List) pendingRelist.add(new Object[]{lid, rec.get("relist_of_key")});
                    added++;
                    continue;
                }
                Map<String, Object> row = found.get(0);
                long lid = id(row.get("id"));
                Set<String> have = new HashSet<>();
                for (Map<String, Object> h : db.query("SELECT " + HIST_COLS + " FROM history WHERE listing_id=" + lid)) have.add(hkey(h));
                List<Map<String, Object>> la = db.query("SELECT MAX(ts) m FROM history WHERE listing_id=" + lid + " AND action IN " + USER_ACTIONS);
                String localAt = la.isEmpty() ? "" : Json.str(la.get(0).get("m"), "");
                for (Map<String, Object> h : hist) {
                    if (have.add(hkey(h))) { insertHist(db, lid, h); histAdded++; }
                }
                long seen = Math.max(1, (long) Json.dbl(rec.get("seen_count"), 1));
                db.exec("UPDATE listings SET first_seen=MIN(COALESCE(first_seen, ?), COALESCE(?, first_seen)),"
                                + " last_seen=MAX(COALESCE(last_seen, ?), COALESCE(?, last_seen)),"
                                + " seen_count=MAX(COALESCE(seen_count, 1), " + seen + "), evidence_hash=COALESCE(evidence_hash, ?) WHERE id=?",
                        rec.get("first_seen"), rec.get("first_seen"), rec.get("last_seen"), rec.get("last_seen"), rec.get("evidence_hash"), lid);
                String theirAt = statusAt(hist);
                if (theirAt.compareTo(localAt) > 0) {
                    String curStatus = Json.str(row.get("status"), null);
                    boolean differs = !status.equals(curStatus)
                            || !java.util.Objects.equals(row.get("assignee"), rec.get("assignee"))
                            || !java.util.Objects.equals(row.get("note"), rec.get("note"));
                    if (differs) {
                        db.exec("UPDATE listings SET status=?, assignee=?, note=?, updated_at=? WHERE id=?",
                                status, rec.get("assignee"), rec.get("note"), ts, lid);
                        insertHist(db, lid, Json.of("ts", ts, "user", user, "action", "가져오기", "from_status", curStatus,
                                "to_status", status, "note", "처리 기록 파일(" + src + ")의 더 최근 처리 상태로 바꿈"));
                        updated++;
                    } else same++;
                } else if (!theirAt.isEmpty() && theirAt.compareTo(localAt) < 0) kept++;
                else same++;
            }
            for (Object[] p : pendingRelist) {
                List<Object> key = Json.list(p[1]);
                if (key.size() < 2) continue;
                List<Map<String, Object>> r = db.query("SELECT id FROM listings WHERE platform=? AND source_key=?",
                        Json.str(key.get(0), ""), Json.str(key.get(1), ""));
                if (!r.isEmpty()) db.exec("UPDATE listings SET relist_of=? WHERE id=?", r.get(0).get("id"), p[0]);
            }
            for (Object o : Json.list(data.get("blocklist"))) {
                if (!(o instanceof Map)) continue;
                Map<String, Object> b = Json.map(o);
                String pat = Json.str(b.get("pattern"), "");
                if (pat.isEmpty()) continue;
                if (db.query("SELECT id FROM blocklist WHERE pattern=?", pat).isEmpty()) {
                    db.exec("INSERT INTO blocklist(pattern, note, user, ts) VALUES(?,?,?,?)", pat, b.get("note"), b.get("user"), b.get("ts"));
                    blocksAdded++;
                }
            }
            store.refreshBlocklist();
            db.commit();
        } catch (RuntimeException ex) {
            db.commit();
            throw ex;
        }
        return Json.of("total", total, "added", added, "updated", updated, "kept", kept, "same", same,
                "history_added", histAdded, "blocks_added", blocksAdded, "skipped", skipped);
    }
}
