package kr.gearmonitor.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/** 수집 → 탐지 → 저장 → 증거 보존 (PC 버전 monitor/engine.py와 같은 흐름) */
public final class Engine {
    public interface Log { void log(String msg); }

    public final File root;
    public final Store store;
    /** 규칙 자동 업데이트 때 통째로 바뀝니다 */
    public volatile Detector detector;
    public final Http http = new Http();
    public Map<String, Object> cfg;
    public volatile Map<String, Object> progress = Json.of("running", false, "message", "대기 중");
    public Log log = m -> {};
    private final ReentrantLock running = new ReentrantLock();
    private int skippedNonSale, skippedExcluded;
    /** 인터넷 오류로 멈춘 위치 {label, index} */
    public Map<String, Object> networkDown;

    public Engine(File root, String bundledRules, Db db) throws IOException {
        this.root = root;
        if (!root.exists() && !root.mkdirs()) throw new IOException("폴더를 만들 수 없습니다: " + root);
        this.cfg = loadConfig();
        String rules = syncRules(bundledRules);
        this.detector = new Detector(rules);
        this.store = new Store(db);
        http.log = m -> log.log(m);
        applyHttpSettings();
        String h = rulesHash();
        boolean changed = !h.equals(store.metaGet("rules_hash"));
        if (changed) syncExcludeUrls();
        if (changed || store.hasUnjudged()) {
            int n = rescan();
            store.metaSet("rules_hash", h);
            if (n > 0) log.log("탐지 규칙이 바뀌어 기존 데이터 " + n + "건을 다시 판별했습니다.");
        }
    }

    private void applyHttpSettings() {
        Map<String, Object> c = Json.map(cfg.get("collect"));
        http.apiDelayMs = (long) (Json.dbl(c.get("api_delay_sec"), 0.2) * 1000);
    }

    // ---------------- 설정 파일 ----------------
    public File configFile() { return new File(root, "config.json"); }

    public static Map<String, Object> defaults() {
        Map<String, Object> d = new LinkedHashMap<>();
        Map<String, Object> ch = new LinkedHashMap<>();
        for (String n : Channels.names()) ch.put(n, true);
        d.put("channels", ch);
        d.put("naver", Json.of("enabled", false, "api", "hub", "client_id", "", "client_secret", "",
                "sources", Json.of("cafe", true, "blog", true), "max_pages", 1, "sort", "date", "cafe_query_suffix", "판매"));
        d.put("kakao", Json.of("enabled", false, "rest_api_key", "", "max_pages", 1, "sort", "recency", "query_suffix", "판매"));
        d.put("discovery", Json.of("enabled", true, "engines", new ArrayList<>(java.util.Arrays.asList("naver", "kakao")), "query_format", "{q} {hint}"));
        d.put("collect", Json.of("api_delay_sec", 0.2, "store_min_score", 20, "store_min_score_blog_cafe", 40, "queries", new ArrayList<>()));
        d.put("evidence", Json.of("min_score", 40));
        d.put("schedule", Json.of("interval_hours", 3, "batch_queries", 6, "wifi_only", false, "notify_high", true));
        d.put("updates", Json.of("rules_auto", true, "rules_url", Updates.DEFAULT_RULES_URL, "law_oc", "", "check_hours", 24));
        return d;
    }

    private Map<String, Object> loadConfig() throws IOException {
        File f = configFile();
        Map<String, Object> c;
        if (f.exists()) {
            try {
                c = Json.map(Json.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
            } catch (IllegalArgumentException e) {
                log.log("설정 파일이 손상되어 기본값으로 시작합니다: " + e.getMessage());
                c = new LinkedHashMap<>();
            }
        } else c = new LinkedHashMap<>();
        if (mergeDefaults(c, defaults()) || !f.exists()) saveConfig(c);
        return c;
    }

    @SuppressWarnings("unchecked")
    private static boolean mergeDefaults(Map<String, Object> c, Map<String, Object> d) {
        boolean added = false;
        for (Map.Entry<String, Object> e : d.entrySet()) {
            if (!c.containsKey(e.getKey())) { c.put(e.getKey(), e.getValue()); added = true; }
            else if (e.getValue() instanceof Map && c.get(e.getKey()) instanceof Map)
                added |= mergeDefaults((Map<String, Object>) c.get(e.getKey()), (Map<String, Object>) e.getValue());
        }
        return added;
    }

    public synchronized void saveConfig(Map<String, Object> c) throws IOException {
        File f = configFile(), tmp = new File(root, ".config.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(Json.pretty(c).getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            Files.copy(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            tmp.delete();
        }
    }

    // ---------------- 규칙 ----------------
    private File rulesFile() { return new File(root, "illegal_gear_rules.json"); }

    /** 앱에 들어 있는 규칙이 더 새 버전이면 교체(이전 파일은 백업) */
    private String syncRules(String bundled) throws IOException {
        File f = rulesFile();
        if (f.exists()) {
            String local = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            String nv = Json.str(Json.obj(bundled).get("version"), ""), ov;
            try { ov = Json.str(Json.obj(local).get("version"), ""); } catch (IllegalArgumentException e) { ov = ""; }
            if (nv.compareTo(ov) <= 0) return local;
            Files.write(new File(root, "illegal_gear_rules.backup-" + (ov.isEmpty() ? "old" : ov) + ".json").toPath(),
                    local.getBytes(StandardCharsets.UTF_8));
            log.log("탐지 규칙을 새 버전(" + nv + ")으로 바꿨습니다.");
        }
        Files.write(f.toPath(), bundled.getBytes(StandardCharsets.UTF_8));
        return bundled;
    }

    /** 내려받은 새 규칙 적용(이전 파일 백업 → 기존 데이터 재판별). 수집 중이면 -1 */
    public int applyNewRules(String text, String oldVersion) throws IOException {
        Detector nd = new Detector(text);  // 먼저 올려 봐서 문제 있으면 예외
        if (!running.tryLock()) return -1;
        try {
            File f = rulesFile();
            if (f.exists())
                Files.copy(f.toPath(), new File(root, "illegal_gear_rules.backup-" + (oldVersion.isEmpty() ? "old" : oldVersion) + "-"
                        + new SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).format(new Date()) + ".json").toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            File tmp = new File(root, ".rules.tmp");
            Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) {
                Files.copy(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                tmp.delete();
            }
            detector = nd;
            syncExcludeUrls();
            int n = rescan();
            store.metaSet("rules_hash", rulesHash());
            return n;
        } finally {
            running.unlock();
        }
    }

    private String rulesHash() {
        return Text.sha256(detector.rulesText() + Detector.ANALYZER_VERSION);
    }

    private void syncExcludeUrls() {
        for (String u : Json.strings(Json.map(detector.config().get("exclude_urls")).get("urls"))) {
            String p = Store.normUrl(u);
            boolean exists = false;
            for (Map<String, Object> b : store.blocklist()) if (p.equals(b.get("pattern"))) exists = true;
            if (!exists) store.addBlock(u, "규칙 파일(exclude_urls)", "system");
        }
    }

    // ---------------- 판정 ----------------
    private int minScore() { return Json.num(Json.map(cfg.get("collect")).get("store_min_score"), detector.level("low")); }

    private int minScoreStrict() { return Json.num(Json.map(cfg.get("collect")).get("store_min_score_blog_cafe"), detector.level("medium")); }

    @SuppressWarnings("unchecked")
    public Map<String, Object> analyze(String title, String desc, String platform, String seller) {
        return analyze(title, desc, platform, seller, null);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> analyze(String title, String desc, String platform, String seller, String url) {
        Map<String, Object> a = detector.analyze(title, desc, platform, seller, url);
        List<String> ev = (List<String>) a.get("sale_evidence");
        int score = Json.num(a.get("score"), 0);
        if (score < minScore()) {
            a.put("sale", "비판매");
            List<String> rm = (List<String>) a.get("seller_removed");
            ev.add("불법어구 표현 없음" + (rm.isEmpty() ? "" : "(판매자·상점 이름 '" + String.join(", ", rm.subList(0, Math.min(2, rm.size()))) + "' 제외 후)"));
            return a;
        }
        if ("판매".equals(a.get("sale")) && detector.strictPlatforms().contains(platform) && score < minScoreStrict()) {
            a.put("sale", "비판매");
            ev.add("불법어구 관련성 낮음(위험 점수 " + score + " < " + minScoreStrict() + ")");
        }
        return a;
    }

    /** 한 건 처리: {id 또는 null, isNew, analysis} */
    public Object[] process(Map<String, Object> item, boolean force) {
        Map<String, Object> a = analyze(Json.str(item.get("title"), ""), Json.str(item.get("description"), ""),
                Json.str(item.get("platform"), null), (String) item.get("seller"), Json.str(item.get("url"), null));
        if (!force) {
            if (store.isBlocked(Json.str(item.get("url"), ""))) { skippedExcluded++; return new Object[]{null, false, a}; }
            if (Json.num(a.get("score"), 0) < minScore()) return new Object[]{null, false, a};
            List<String> keep = Json.strings(detector.saleCfg().get("store"));
            if (keep.isEmpty()) keep = Collections.singletonList("판매");
            if (!keep.contains(Json.str(a.get("sale"), ""))) { skippedNonSale++; return new Object[]{null, false, a}; }
        } else item.put("manual", true);
        String fp = Text.fingerprint(Json.str(item.get("title"), ""));
        Object[] r = store.upsert(item, a, fp);
        long id = (Long) r[0];
        if ((Boolean) r[1] && Json.num(a.get("score"), 0) >= Json.num(Json.map(cfg.get("evidence")).get("min_score"), 40)) saveEvidence(id, item, a);
        return new Object[]{id, r[1], a};
    }

    private void saveEvidence(long id, Map<String, Object> item, Map<String, Object> a) {
        try {
            Date d = new Date();
            File dir = new File(root, "evidence/" + new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(d));
            if (!dir.exists()) dir.mkdirs();
            // 파일명은 영문·숫자만(다른 기기·PC로 옮겨도 깨지지 않게): 게시물번호_시각.json
            File f = new File(dir, "L" + id + "_" + new SimpleDateFormat("HHmmss", Locale.ROOT).format(d) + ".json");
            Map<String, Object> rec = Json.of("captured_at", Store.now(), "platform", item.get("platform"), "url", item.get("url"),
                    "title", item.get("title"), "price", item.get("price"), "seller", item.get("seller"), "query", item.get("query"),
                    "analysis", a, "raw", item.get("raw"), "device", "android");
            byte[] data = Json.pretty(rec).getBytes(StandardCharsets.UTF_8);
            Files.write(f.toPath(), data);
            store.setEvidence(id, root.toPath().relativize(f.toPath()).toString(), Text.hex(Text.sha("SHA-256", data)));
        } catch (IOException e) {
            log.log("증거 저장 실패: " + e.getMessage());
        }
    }

    public int rescan() {
        int n = 0;
        store.begin();
        try {
            for (Map<String, Object> r : store.allRows()) {
                Map<String, Object> a = analyze(Json.str(r.get("title"), ""), Json.str(r.get("description"), ""),
                        Json.str(r.get("platform"), null), (String) r.get("seller"), Json.str(r.get("url"), null));
                store.updateAnalysis(((Number) r.get("id")).longValue(), a, Text.fingerprint(Json.str(r.get("title"), "")));
                n++;
            }
        } finally {
            store.commit();
        }
        return n;
    }

    // ---------------- 수집 ----------------
    public List<String> allQueries() {
        List<String> q = Json.strings(Json.map(cfg.get("collect")).get("queries"));
        return q.isEmpty() ? detector.searchTerms() : q;
    }

    /** 정기 수집용: 검색어 일부만 돌고 다음 차례를 기억(회전 수집) */
    public List<String> nextBatch() {
        List<String> all = allQueries();
        int n = Math.max(1, Json.num(Json.map(cfg.get("schedule")).get("batch_queries"), 6));
        int start = 0;
        try { start = Integer.parseInt(store.metaGet("rotation_index")); } catch (Exception ignored) {}
        List<String> out = new ArrayList<>();
        for (int k = 0; k < Math.min(n, all.size()); k++) out.add(all.get((start + k) % all.size()));
        store.metaSet("rotation_index", Integer.toString((start + out.size()) % Math.max(1, all.size())));
        return out;
    }

    public boolean isRunning() { return running.isLocked(); }

    /** 수집 실행. queries가 null이면 전체 검색어. resume은 인터넷 끊김 뒤 이어서 할 위치. */
    public List<Map<String, Object>> collect(List<String> queries, Map<String, Object> resume) throws Exception {
        if (!running.tryLock()) throw new IllegalStateException("이미 수집이 진행 중입니다.");
        try {
            progress = Json.of("running", true, "message", "수집 시작");
            applyHttpSettings();
            if (queries == null) queries = allQueries();
            List<Search.Collector> cols = Search.build(http, cfg);
            if (cols.isEmpty()) throw new IllegalStateException("사용 가능한 수집기가 없습니다. 설정에서 네이버 또는 카카오 API 키를 입력하세요.");
            if (resume != null) {
                for (int k = 0; k < cols.size(); k++)
                    if (cols.get(k).label().equals(resume.get("label"))) { cols = cols.subList(k, cols.size()); break; }
            }
            List<Map<String, Object>> summary = new ArrayList<>();
            networkDown = null;
            // 진행률: 전체 (수집기 × 검색어) 단계 중 끝난 단계 수
            int total = 0, done = 0;
            for (Search.Collector c : cols)
                total += queries.size() - (resume != null && c.label().equals(resume.get("label")) ? Json.num(resume.get("index"), 0) : 0);
            for (Search.Collector col : cols) {
                int startI = resume != null && col.label().equals(resume.get("label")) ? Json.num(resume.get("index"), 0) : 0;
                String started = Store.now();
                int fetched = 0, flagged = 0, added = 0, consecutive = 0;
                int sk0 = skippedNonSale, ex0 = skippedExcluded;
                List<String> errors = new ArrayList<>();
                for (int i = 0; i < queries.size(); i++) {
                    if (i < startI) continue;
                    String q = queries.get(i);
                    progress = Json.of("running", true, "message", col.label() + ": '" + q + "' (" + (i + 1) + "/" + queries.size() + ")",
                            "done", done, "total", total, "percent", done * 100 / Math.max(1, total));
                    done++;
                    List<Map<String, Object>> items;
                    try {
                        items = col.collect(q);
                        consecutive = 0;
                    } catch (Http.NetworkError e) {
                        errors.add(e.getMessage());
                        networkDown = Json.of("label", col.label(), "index", i);
                        log.log("인터넷 연결이 끊겨 이번 수집을 멈춥니다(" + col.label() + " '" + q + "'부터 남음).");
                        break;
                    } catch (Http.CollectorError e) {
                        errors.add(e.getMessage());
                        consecutive++;
                        log.log(e.getMessage());
                        String m = e.getMessage();
                        if (m.contains("키가 없습니다") || m.contains("HTTP 401") || m.contains("HTTP 403") || consecutive >= 3) {
                            log.log(col.label() + ": 오류가 반복되어 이번 수집을 중단합니다.");
                            break;
                        }
                        continue;
                    }
                    store.begin();
                    try {
                        for (Map<String, Object> it : items) {
                            it.put("query", q);
                            fetched++;
                            Object[] r = process(it, false);
                            if (r[0] != null) {
                                flagged++;
                                if ((Boolean) r[1]) added++;
                            }
                        }
                    } finally {
                        store.commit();
                    }
                }
                store.logRun(started, col.label(), queries.size(), fetched, flagged, added, errors);
                Map<String, Object> s = Json.of("collector", col.label(), "fetched", fetched, "flagged", flagged, "new", added,
                        "non_sale_skipped", skippedNonSale - sk0, "excluded_skipped", skippedExcluded - ex0,
                        "errors", errors.size(), "first_error", errors.isEmpty() ? null : errors.get(0));
                summary.add(s);
                log.log(col.label() + ": 수집 " + fetched + "건, 탐지 " + flagged + "건(신규 " + added + "), 판매글 아님 제외 "
                        + (skippedNonSale - sk0) + "건, 오류 " + errors.size());
                if (networkDown != null) break;
            }
            progress = Json.of("running", false, "message", (networkDown != null ? "인터넷 연결 오류로 중단 " : "완료 ") + Store.now(), "summary", summary,
                    "done", done, "total", total, "percent", networkDown != null ? done * 100 / Math.max(1, total) : 100);
            return summary;
        } catch (Exception e) {
            progress = Json.of("running", false, "message", "오류: " + e.getMessage());
            throw e;
        } finally {
            running.unlock();
        }
    }

    // ---------------- 수동·공유 등록 ----------------
    public static Map<String, Object> manualItem(Map<String, Object> row) {
        String url = Json.str(row.get("url"), "").trim();
        String key = url.isEmpty() ? Json.str(row.get("title"), "") : url;
        String platform = Json.str(row.get("platform"), "").trim();
        if (platform.isEmpty()) {
            String ch = Channels.of(url);
            platform = ch != null ? ch : (Channels.host(url).isEmpty() ? "수동등록" : Channels.host(url));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("platform", platform);
        m.put("source_key", "m:" + Text.sha1short(key));
        m.put("url", url);
        m.put("title", Json.str(row.get("title"), "").trim());
        Object price = row.get("price");
        Integer p = null;
        try {
            if (price != null && !price.toString().trim().isEmpty())
                p = (int) Double.parseDouble(price.toString().replace(",", "").replace("원", "").trim());
        } catch (NumberFormatException ignored) {}
        m.put("price", p);
        String seller = Json.str(row.get("seller"), "").trim();
        m.put("seller", seller.isEmpty() ? null : seller);
        String desc = Json.str(row.get("description"), "").trim();
        m.put("description", desc.isEmpty() ? null : desc);
        m.put("query", Json.str(row.get("query"), "수동등록"));
        m.put("raw", row);
        return m;
    }
}
