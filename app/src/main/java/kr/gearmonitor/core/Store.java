package kr.gearmonitor.core;

import java.net.URI;
import java.net.URLDecoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 저장소: 탐지 게시물·처리 이력·제외 목록·수집 기록 (PC 버전 monitor/db.py와 같은 구조) */
public final class Store {
    public static final List<String> STATUSES = Collections.unmodifiableList(Arrays.asList(
            "신규", "검토중", "차단요청", "차단완료", "수사의뢰", "보류", "오탐"));
    public static final List<String> OPEN_STATUSES = Collections.unmodifiableList(Arrays.asList("신규", "검토중", "차단요청", "보류"));
    private static final String OPEN_IN = "('신규','검토중','차단요청','보류')";

    private static final String[] SCHEMA = {
            "CREATE TABLE IF NOT EXISTS listings (id INTEGER PRIMARY KEY AUTOINCREMENT, platform TEXT NOT NULL, source_key TEXT NOT NULL,"
                    + " url TEXT, title TEXT, price INTEGER, seller TEXT, image TEXT, description TEXT, query TEXT,"
                    + " first_seen TEXT, last_seen TEXT, seen_count INTEGER DEFAULT 1, score INTEGER, level TEXT, categories TEXT, analysis TEXT,"
                    + " status TEXT DEFAULT '신규', assignee TEXT, note TEXT, fingerprint TEXT, relist_of INTEGER, title_history TEXT DEFAULT '[]',"
                    + " evidence_path TEXT, evidence_hash TEXT, updated_at TEXT, sale TEXT, manual INTEGER DEFAULT 0, excluded INTEGER DEFAULT 0,"
                    + " notified INTEGER DEFAULT 0, UNIQUE(platform, source_key))",
            "CREATE INDEX IF NOT EXISTS idx_listings_status ON listings(status)",
            "CREATE INDEX IF NOT EXISTS idx_listings_fp ON listings(platform, fingerprint)",
            "CREATE TABLE IF NOT EXISTS history (id INTEGER PRIMARY KEY AUTOINCREMENT, listing_id INTEGER, ts TEXT, user TEXT, action TEXT,"
                    + " from_status TEXT, to_status TEXT, note TEXT)",
            "CREATE TABLE IF NOT EXISTS blocklist (id INTEGER PRIMARY KEY AUTOINCREMENT, pattern TEXT UNIQUE, note TEXT, user TEXT, ts TEXT)",
            "CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT)",
            "CREATE TABLE IF NOT EXISTS runs (id INTEGER PRIMARY KEY AUTOINCREMENT, started TEXT, finished TEXT, platform TEXT,"
                    + " queries INTEGER, fetched INTEGER, flagged INTEGER, new_items INTEGER, errors TEXT)",
            "DROP VIEW IF EXISTS v_sale",
            "CREATE VIEW v_sale AS SELECT * FROM listings WHERE (sale='판매' OR sale IS NULL OR manual=1) AND COALESCE(excluded,0)=0",
    };

    private final Db db;
    private List<String> blockPatterns = new ArrayList<>();

    public Store(Db db) {
        this.db = db;
        for (String s : SCHEMA) db.exec(s);
        for (Map.Entry<String, String> e : Channels.ALIASES.entrySet())
            db.exec("UPDATE listings SET platform=? WHERE platform=?", e.getValue(), e.getKey());
        loadBlocklist();
    }

    public static String now() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).format(new Date());
    }

    public static String daysAgo(int days) {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).format(new Date(System.currentTimeMillis() - days * 86400000L));
    }

    private Map<String, Object> one(String sql, Object... args) {
        List<Map<String, Object>> r = db.query(sql, args);
        return r.isEmpty() ? null : r.get(0);
    }

    private long count(String sql, Object... args) {
        Map<String, Object> r = one(sql, args);
        if (r == null) return 0;
        Object v = r.values().iterator().next();
        return v instanceof Number ? ((Number) v).longValue() : 0;
    }

    // ---------------- 제외 목록 ----------------
    /** 비교용 주소 정규화: https://m.blog.naver.com/PostView.naver?blogId=a&logNo=1 → blog.naver.com/a/1 */
    public static String normUrl(String u) {
        u = u == null ? "" : u.trim();
        if (u.isEmpty()) return "";
        String full = u.contains("://") ? u : "https://" + u;
        String host, path = "", query = "";
        try {
            URI p = new URI(full.replace(" ", "%20"));
            host = p.getHost() == null ? "" : p.getHost();
            path = p.getRawPath() == null ? "" : URLDecoder.decode(p.getRawPath(), "UTF-8");
            query = p.getRawQuery() == null ? "" : p.getRawQuery();
        } catch (Exception e) {
            String s = full.replaceFirst("^[a-zA-Z]+://", "");
            int q = s.indexOf('?');
            if (q >= 0) { query = s.substring(q + 1); s = s.substring(0, q); }
            int k = s.indexOf('/');
            host = k >= 0 ? s.substring(0, k) : s;
            path = k >= 0 ? s.substring(k) : "";
        }
        host = host.toLowerCase(Locale.ROOT);
        for (String pre : new String[]{"www.", "m."}) if (host.startsWith(pre)) host = host.substring(pre.length());
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        if (host.equals("blog.naver.com") && query.contains("blogId=")) {
            String blog = param(query, "blogId"), log = param(query, "logNo");
            path = "/" + blog + (log != null ? "/" + log : "");
        }
        return (host + path).toLowerCase(Locale.ROOT);
    }

    private static String param(String query, String name) {
        for (String kv : query.split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && kv.substring(0, e).equals(name)) return kv.substring(e + 1);
        }
        return null;
    }

    public static String sourcePrefix(String u) {
        String[] parts = normUrl(u).split("/");
        if ((parts[0].equals("blog.naver.com") || parts[0].equals("cafe.naver.com")) && parts.length > 1) return parts[0] + "/" + parts[1];
        return parts[0];
    }

    private synchronized void loadBlocklist() {
        List<String> p = new ArrayList<>();
        for (Map<String, Object> r : db.query("SELECT pattern FROM blocklist")) p.add(Json.str(r.get("pattern"), ""));
        blockPatterns = p;
    }

    public synchronized boolean isBlocked(String url) {
        String n = normUrl(url);
        if (n.isEmpty()) return false;
        for (String b : blockPatterns) if (n.equals(b) || n.startsWith(b + "/")) return true;
        return false;
    }

    public synchronized Object[] addBlock(String pattern, String note, String user) {
        pattern = normUrl(pattern);
        if (pattern.isEmpty()) throw new IllegalArgumentException("제외할 주소가 비어 있습니다.");
        db.exec("INSERT OR IGNORE INTO blocklist(pattern, note, user, ts) VALUES(?,?,?,?)", pattern, note, user, now());
        loadBlocklist();
        int n = applyBlocklist();
        return new Object[]{pattern, n};
    }

    public synchronized void removeBlock(long id) {
        db.exec("DELETE FROM blocklist WHERE id=?", id);
        loadBlocklist();
        db.exec("UPDATE listings SET excluded=0");
        applyBlocklist();
    }

    private int applyBlocklist() {
        int n = 0;
        for (Map<String, Object> r : db.query("SELECT id, url FROM listings WHERE COALESCE(excluded,0)=0")) {
            if (isBlocked(Json.str(r.get("url"), ""))) {
                long id = ((Number) r.get("id")).longValue();
                db.exec("UPDATE listings SET excluded=1 WHERE id=?", id);
                log(id, "system", "제외", null, null, "제외 목록에 해당");
                n++;
            }
        }
        return n;
    }

    /** 처리 기록 가져오기 뒤: 제외 목록을 다시 읽고 적용 */
    public synchronized int refreshBlocklist() {
        loadBlocklist();
        return applyBlocklist();
    }

    /** 처리 기록 내보내기·가져오기용 */
    public Db db() { return db; }

    public List<Map<String, Object>> blocklist() { return db.query("SELECT * FROM blocklist ORDER BY id DESC"); }

    public String metaGet(String k) {
        Map<String, Object> r = one("SELECT v FROM meta WHERE k=?", k);
        return r == null ? null : Json.str(r.get("v"), null);
    }

    public void metaSet(String k, String v) { db.exec("INSERT OR REPLACE INTO meta(k, v) VALUES(?,?)", k, v); }

    // ---------------- 저장 ----------------
    /** 저장하거나 갱신. {id, isNew} */
    public synchronized Object[] upsert(Map<String, Object> item, Map<String, Object> a, String fp) {
        String ts = now();
        String platform = Json.str(item.get("platform"), ""), key = Json.str(item.get("source_key"), "");
        String title = Json.str(item.get("title"), "");
        Map<String, Object> row = one("SELECT id, title, title_history, status FROM listings WHERE platform=? AND source_key=?", platform, key);
        if (row != null) {
            long id = ((Number) row.get("id")).longValue();
            List<Object> hist = Json.list(Json.parse(Json.str(row.get("title_history"), "[]")));
            if (!title.isEmpty() && !title.equals(row.get("title"))) hist.add(Json.of("ts", ts, "old", row.get("title"), "new", title));
            db.exec("UPDATE listings SET title=?, price=?, url=?, seller=COALESCE(?, seller), description=COALESCE(?, description),"
                            + " last_seen=?, seen_count=seen_count+1, score=?, level=?, categories=?, analysis=?, fingerprint=?, title_history=?,"
                            + " updated_at=?, sale=? WHERE id=?",
                    title, item.get("price"), item.get("url"), item.get("seller"), item.get("description"), ts, a.get("score"), a.get("level"),
                    Json.write(a.get("categories")), Json.write(a), fp, Json.write(hist), ts, a.get("sale"), id);
            if ("차단완료".equals(row.get("status")))
                log(id, "system", "차단 후 재노출", "차단완료", "차단완료", "차단완료 처리된 게시물이 다시 수집되었습니다.");
            return new Object[]{id, false};
        }
        Long relist = null;
        String seller = Json.str(item.get("seller"), "\0");
        for (Map<String, Object> c : db.query("SELECT id, title, fingerprint FROM listings WHERE status IN ('차단완료','수사의뢰')"
                + " AND (platform=? OR seller=?) ORDER BY id DESC LIMIT 1000", platform, seller)) {
            if (fp.equals(c.get("fingerprint")) || Text.similar(Json.str(c.get("title"), ""), title)) {
                relist = ((Number) c.get("id")).longValue();
                break;
            }
        }
        long id = db.insert("INSERT INTO listings(platform, source_key, url, title, price, seller, description, query, first_seen, last_seen,"
                        + " score, level, categories, analysis, fingerprint, relist_of, updated_at, sale, manual) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                platform, key, item.get("url"), title, item.get("price"), item.get("seller"), item.get("description"), item.get("query"),
                ts, ts, a.get("score"), a.get("level"), Json.write(a.get("categories")), Json.write(a), fp, relist, ts, a.get("sale"),
                Json.bool(item.get("manual"), false) ? 1 : 0);
        log(id, "system", "탐지", null, "신규", "점수 " + a.get("score") + " (" + a.get("level") + ")" + (relist != null ? " · 재등록 의심(#" + relist + ")" : ""));
        return new Object[]{id, true};
    }

    public void setEvidence(long id, String path, String sha) {
        db.exec("UPDATE listings SET evidence_path=?, evidence_hash=? WHERE id=?", path, sha, id);
    }

    public void updateAnalysis(long id, Map<String, Object> a, String fp) {
        db.exec("UPDATE listings SET score=?, level=?, categories=?, analysis=?, fingerprint=?, sale=? WHERE id=?",
                a.get("score"), a.get("level"), Json.write(a.get("categories")), Json.write(a), fp, a.get("sale"), id);
    }

    public void log(long id, String user, String action, String from, String to, String note) {
        db.exec("INSERT INTO history(listing_id, ts, user, action, from_status, to_status, note) VALUES(?,?,?,?,?,?,?)",
                id, now(), user, action, from, to, note);
    }

    public synchronized void setStatus(long id, String status, String user, String note) {
        if (!STATUSES.contains(status)) throw new IllegalArgumentException("알 수 없는 상태: " + status);
        Map<String, Object> r = one("SELECT status FROM listings WHERE id=?", id);
        if (r == null) throw new IllegalArgumentException("없는 게시물: " + id);
        db.exec("UPDATE listings SET status=?, updated_at=? WHERE id=?", status, now(), id);
        log(id, user, "상태변경", Json.str(r.get("status"), null), status, note);
    }

    public void addNote(long id, String user, String note) {
        db.exec("UPDATE listings SET note=?, updated_at=? WHERE id=?", note, now(), id);
        log(id, user, "메모", null, null, note);
    }

    public void logRun(String started, String platform, int queries, int fetched, int flagged, int newItems, List<String> errors) {
        db.exec("INSERT INTO runs(started, finished, platform, queries, fetched, flagged, new_items, errors) VALUES(?,?,?,?,?,?,?,?)",
                started, now(), platform, queries, fetched, flagged, newItems, Json.write(errors.subList(0, Math.min(20, errors.size()))));
    }

    public boolean hasUnjudged() { return count("SELECT COUNT(*) c FROM listings WHERE sale IS NULL") > 0; }

    public List<Map<String, Object>> allRows() { return db.query("SELECT id, title, description, platform, seller, url FROM listings"); }

    /** 알림을 아직 보내지 않은 새 고위험 판매글 */
    public List<Map<String, Object>> unnotifiedHigh() {
        return db.query("SELECT id, title, platform FROM v_sale WHERE level='높음' AND COALESCE(notified,0)=0 AND status='신규' ORDER BY id DESC LIMIT 50");
    }

    public void markNotified() { db.exec("UPDATE listings SET notified=1 WHERE COALESCE(notified,0)=0"); }

    /** 시험용: 알림 처리 후 남은 미알림 고위험 건수 */
    public int markNotifiedCount() { markNotified(); return unnotifiedHigh().size(); }

    public void begin() { db.begin(); }

    public void commit() { db.commit(); }

    // ---------------- 조회 ----------------
    private String where(Map<String, Object> f, List<Object> args) {
        List<String> sql = new ArrayList<>();
        sql.add("1=1");
        String sale = Json.str(f.get("sale"), "판매");
        if (sale.isEmpty()) sale = "판매";
        if (sale.equals("제외")) sql.add("COALESCE(excluded,0)=1");
        else if (!sale.equals("all")) sql.add("COALESCE(excluded,0)=0");
        if (sale.equals("판매")) sql.add("(sale='판매' OR sale IS NULL OR manual=1)");
        else if (sale.equals("구매") || sale.equals("비판매")) { sql.add("sale=? AND COALESCE(manual,0)=0"); args.add(sale); }
        String v;
        if (!(v = Json.str(f.get("platform"), "")).isEmpty()) { sql.add("platform=?"); args.add(v); }
        if (!(v = Json.str(f.get("status"), "")).isEmpty()) {
            if (v.equals("미처리")) sql.add("status IN " + OPEN_IN);
            else { sql.add("status=?"); args.add(v); }
        }
        if (!(v = Json.str(f.get("level"), "")).isEmpty()) { sql.add("level=?"); args.add(v); }
        if (!(v = Json.str(f.get("category"), "")).isEmpty()) { sql.add("categories LIKE ?"); args.add("%\"" + v + "\"%"); }
        if (!(v = Json.str(f.get("rule"), "")).isEmpty()) { sql.add("analysis LIKE ?"); args.add("%\"rule\":\"" + v + "\"%"); }
        if (!(v = Json.str(f.get("q"), "")).isEmpty()) {
            sql.add("(title LIKE ? OR seller LIKE ? OR url LIKE ?)");
            for (int k = 0; k < 3; k++) args.add("%" + v + "%");
        }
        if (!Json.str(f.get("relist"), "").isEmpty()) sql.add("relist_of IS NOT NULL");
        return String.join(" AND ", sql);
    }

    public Object[] list(Map<String, Object> f, int limit, int offset) {
        List<Object> args = new ArrayList<>();
        String w = where(f, args);
        String sort = Json.str(f.get("sort"), "");
        String order = sort.equals("recent") ? "first_seen DESC" : sort.equals("seen") ? "seen_count DESC"
                : sort.equals("score") ? "score DESC, last_seen DESC" : "score DESC, first_seen DESC";
        long total = count("SELECT COUNT(*) c FROM listings WHERE " + w, args.toArray());
        List<Map<String, Object>> rows = db.query("SELECT * FROM listings WHERE " + w + " ORDER BY " + order
                + " LIMIT " + Math.max(1, limit) + " OFFSET " + Math.max(0, offset), args.toArray());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(row(r, false));
        return new Object[]{total, out};
    }

    public Map<String, Object> get(long id) {
        Map<String, Object> r = one("SELECT * FROM listings WHERE id=?", id);
        if (r == null) return null;
        Map<String, Object> d = row(r, true);
        d.put("history", db.query("SELECT * FROM history WHERE listing_id=? ORDER BY id DESC", id));
        if (r.get("relist_of") != null)
            d.put("relist_parent", one("SELECT id, title, url, status FROM listings WHERE id=?", r.get("relist_of")));
        return d;
    }

    private static Map<String, Object> row(Map<String, Object> r, boolean full) {
        Map<String, Object> d = new LinkedHashMap<>(r);
        d.put("categories", Json.parse(Json.str(r.get("categories"), "[]")));
        d.put("title_history", Json.parse(Json.str(r.get("title_history"), "[]")));
        Map<String, Object> a = Json.map(Json.parse(Json.str(d.remove("analysis"), "{}")));
        d.put("matches", a.containsKey("matches") ? a.get("matches") : new ArrayList<>());
        if (full) {
            d.put("exclusions", a.containsKey("exclusions") ? a.get("exclusions") : new ArrayList<>());
            d.put("legal_basis", a.containsKey("legal_basis") ? a.get("legal_basis") : new ArrayList<>());
            d.put("sale_score", a.get("sale_score"));
            d.put("sale_evidence", a.containsKey("sale_evidence") ? a.get("sale_evidence") : new ArrayList<>());
            d.put("seller_removed", a.containsKey("seller_removed") ? a.get("seller_removed") : new ArrayList<>());
        }
        return d;
    }

    /** 규칙별 [전체, 고위험, 미처리] */
    public Map<String, int[]> ruleCounts() {
        Map<String, int[]> out = new LinkedHashMap<>();
        for (Map<String, Object> r : db.query("SELECT analysis, level, status FROM v_sale")) {
            Map<String, Object> a = Json.map(Json.parse(Json.str(r.get("analysis"), "{}")));
            for (Object m : Json.list(a.get("matches"))) {
                int[] c = out.computeIfAbsent(Json.str(Json.map(m).get("rule"), ""), k -> new int[3]);
                c[0]++;
                if ("높음".equals(r.get("level"))) c[1]++;
                if (OPEN_STATUSES.contains(Json.str(r.get("status"), ""))) c[2]++;
            }
        }
        return out;
    }

    public Map<String, Object> stats() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("total", count("SELECT COUNT(*) c FROM v_sale"));
        s.put("open", count("SELECT COUNT(*) c FROM v_sale WHERE status IN " + OPEN_IN));
        s.put("high_open", count("SELECT COUNT(*) c FROM v_sale WHERE level='높음' AND status IN " + OPEN_IN));
        s.put("new_week", count("SELECT COUNT(*) c FROM v_sale WHERE first_seen>=?", daysAgo(7)));
        s.put("blocked", count("SELECT COUNT(*) c FROM v_sale WHERE status='차단완료'"));
        s.put("relist", count("SELECT COUNT(*) c FROM v_sale WHERE relist_of IS NOT NULL"));
        s.put("by_platform", db.query("SELECT platform, COUNT(*) n, SUM(level='높음') high, SUM(status='차단완료') blocked FROM v_sale GROUP BY platform ORDER BY n DESC"));
        Map<String, Object> byStatus = new LinkedHashMap<>();
        for (Map<String, Object> r : db.query("SELECT status, COUNT(*) n FROM v_sale GROUP BY status")) byStatus.put(Json.str(r.get("status"), ""), r.get("n"));
        s.put("by_status", byStatus);
        Map<String, Object> cats = new LinkedHashMap<>();
        for (Map<String, Object> r : db.query("SELECT categories FROM v_sale"))
            for (String c : Json.strings(Json.parse(Json.str(r.get("categories"), "[]")))) cats.put(c, Json.num(cats.get(c), 0) + 1);
        s.put("by_category", cats);
        s.put("daily", db.query("SELECT substr(first_seen,1,10) d, COUNT(*) n FROM v_sale WHERE first_seen>=? GROUP BY d ORDER BY d", daysAgo(29)));
        Map<String, Object> hidden = new LinkedHashMap<>();
        for (Map<String, Object> r : db.query("SELECT sale, COUNT(*) n FROM listings WHERE sale IN ('구매','비판매') AND COALESCE(manual,0)=0"
                + " AND COALESCE(excluded,0)=0 GROUP BY sale")) hidden.put(Json.str(r.get("sale"), ""), r.get("n"));
        hidden.put("제외", count("SELECT COUNT(*) c FROM listings WHERE COALESCE(excluded,0)=1"));
        s.put("hidden", hidden);
        s.put("runs", db.query("SELECT * FROM runs ORDER BY id DESC LIMIT 10"));
        return s;
    }
}
