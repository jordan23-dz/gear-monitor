package kr.gearmonitor.core;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 네이버(NAVER API HUB·개발자센터)·카카오(다음 검색) 공식 검색 API와 수집기.
 * PC 버전 collectors/naver.py, kakao.py, discovery.py와 같은 동작.
 */
public final class Search {
    private Search() {}

    public static String NAVER_HUB_BASE = "https://naverapihub.apigw.ntruss.com/search/v1/";
    public static String NAVER_DEV_BASE = "https://openapi.naver.com/v1/search/";
    public static String KAKAO_BASE = "https://dapi.kakao.com/v2/search/";

    /** 한 건의 검색 결과(표준 형태) */
    public static final class Doc {
        public String title, url, description, source;
        public Map<String, Object> raw;
    }

    /** 수집기: 검색어 하나로 게시물 목록을 만듦 */
    public interface Collector {
        String label();
        List<Map<String, Object>> collect(String query) throws Http.CollectorError;
    }

    public static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new RuntimeException(e);
        }
    }

    /** 키 정리: 앞뒤 공백·따옴표 제거, 전각→반각, 보이지 않는 문자 제거 */
    public static String normalizeKey(Object v) {
        String s = Normalizer.normalize(v == null ? "" : v.toString(), Normalizer.Form.NFKC).trim();
        s = s.replaceAll("^[\"']+|[\"']+$", "").trim();
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) if (c > 0x20 && c < 0x7f) b.append(c);
        return b.toString();
    }

    public static boolean hasValue(Object v) {
        return v != null && !v.toString().isEmpty() && !v.toString().contains("여기에");
    }

    // ---------------- 네이버 ----------------
    public static List<Doc> naver(Http http, Map<String, Object> nv, String kind, String query, int start, int display)
            throws Http.CollectorError {
        boolean hub = !"devcenter".equals(Json.str(nv.get("api"), "hub"));
        String cid = normalizeKey(nv.get("client_id")), sec = normalizeKey(nv.get("client_secret"));
        if (!hasValue(nv.get("client_id")) || !hasValue(nv.get("client_secret")) || cid.isEmpty() || sec.isEmpty())
            throw new Http.CollectorError("네이버 API 키가 없습니다. 설정에서 Client ID와 Secret을 입력하세요.");
        String path;
        switch (kind) {
            case "cafe": path = "cafearticle"; break;
            case "blog": path = "blog"; break;
            default: path = "webkr";
        }
        String url = (hub ? NAVER_HUB_BASE + path : NAVER_DEV_BASE + path + ".json")
                + "?query=" + enc(query) + "&display=" + display + "&start=" + start;
        if (!kind.equals("web")) url += "&sort=" + Json.str(nv.get("sort"), "date");
        Map<String, String> h = new HashMap<>();
        h.put(hub ? "X-NCP-APIGW-API-KEY-ID" : "X-Naver-Client-Id", cid);
        h.put(hub ? "X-NCP-APIGW-API-KEY" : "X-Naver-Client-Secret", sec);
        Map<String, Object> data;
        try {
            data = http.getJson(url, h);
        } catch (Http.NetworkError e) {
            throw e;
        } catch (Http.CollectorError e) {
            String m = e.getMessage();
            if (m.contains("HTTP 401") || m.contains("HTTP 403"))
                throw new Http.CollectorError(m + "\n  → 네이버 API 인증 실패. " + (hub
                        ? "API HUB 콘솔에서 ① 이용 신청(구독) ② 애플리케이션에 카페·블로그·웹문서 API 선택 ③ Client ID/Secret 값을 확인하세요."
                        : "개발자센터 키 오류입니다. 새 키는 NAVER API HUB에서 발급하세요."));
            throw e;
        }
        List<Doc> out = new ArrayList<>();
        for (Object o : Json.list(data.get("items"))) {
            Map<String, Object> it = Json.map(o);
            Doc d = new Doc();
            d.title = Text.stripTags(Json.str(it.get("title"), ""));
            d.url = Json.str(it.get("link"), "");
            d.description = Text.stripTags(Json.str(it.get("description"), ""));
            Object src = it.get("cafename") != null ? it.get("cafename") : it.get("bloggername");
            d.source = Json.str(src, "");
            d.raw = it;
            out.add(d);
        }
        return out;
    }

    // ---------------- 카카오 ----------------
    /** 결과 목록과 마지막 페이지 여부(out 배열의 0번에 담김) */
    public static List<Doc> kakao(Http http, Map<String, Object> kk, String kind, String query, int page, int size, boolean[] isEnd)
            throws Http.CollectorError {
        String key = normalizeKey(kk.get("rest_api_key"));
        if (!hasValue(kk.get("rest_api_key")) || key.isEmpty())
            throw new Http.CollectorError("카카오 REST API 키가 없습니다. 설정에서 입력하세요.");
        String url = KAKAO_BASE + kind + "?query=" + enc(query) + "&sort=" + Json.str(kk.get("sort"), "recency")
                + "&page=" + page + "&size=" + size;
        Map<String, String> h = new HashMap<>();
        h.put("Authorization", "KakaoAK " + key);
        Map<String, Object> data;
        try {
            data = http.getJson(url, h);
        } catch (Http.NetworkError e) {
            throw e;
        } catch (Http.CollectorError e) {
            String m = e.getMessage();
            if (m.contains("HTTP 401") || m.contains("HTTP 403"))
                throw new Http.CollectorError(m + "\n  → 카카오 API 인증 실패. 'REST API 키'를 넣었는지(JavaScript 키가 아님), 앱이 활성 상태인지 확인하세요.");
            throw e;
        }
        List<Doc> out = new ArrayList<>();
        for (Object o : Json.list(data.get("documents"))) {
            Map<String, Object> it = Json.map(o);
            Doc d = new Doc();
            d.title = Text.stripTags(Json.str(it.get("title"), ""));
            d.url = Json.str(it.get("url"), "");
            d.description = Text.stripTags(Json.str(it.get("contents"), ""));
            Object src = it.get("cafename") != null ? it.get("cafename") : it.get("blogname");
            d.source = Json.str(src, "");
            d.raw = it;
            out.add(d);
        }
        if (isEnd != null && isEnd.length > 0) isEnd[0] = Json.bool(Json.map(data.get("meta")).get("is_end"), true);
        return out;
    }

    private static Map<String, Object> item(String platform, String key, Doc d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("platform", platform);
        m.put("source_key", key);
        m.put("url", d.url);
        m.put("title", d.title);
        m.put("price", null);
        m.put("seller", d.source == null || d.source.isEmpty() ? null : d.source);
        m.put("description", d.description);
        m.put("raw", d.raw);
        return m;
    }

    // ---------------- 수집기 ----------------
    /** 네이버 카페(중고나라 포함)·블로그 */
    public static Collector naverCollector(Http http, Map<String, Object> nv, String kind) {
        return new Collector() {
            public String label() { return kind.equals("cafe") ? "네이버카페" : "네이버블로그"; }

            public List<Map<String, Object>> collect(String query) throws Http.CollectorError {
                String suffix = Json.str(nv.get("cafe_query_suffix"), "판매");
                String q = suffix.isEmpty() ? query : query + " " + suffix;
                List<Map<String, Object>> out = new ArrayList<>();
                int pages = Json.num(nv.get("max_pages"), 1);
                for (int p = 0; p < pages; p++) {
                    int start = 1 + p * 100;
                    if (start > 1000) break;
                    List<Doc> docs = naver(http, nv, kind, q, start, 100);
                    for (Doc d : docs) {
                        String ch = Channels.of(d.url);
                        out.add(item(ch != null ? ch : label(), "nv" + kind + ":" + Text.sha1short(d.url), d));
                    }
                    if (docs.size() < 100) break;
                }
                return out;
            }
        };
    }

    /** 다음 카페 */
    public static Collector kakaoCafeCollector(Http http, Map<String, Object> kk) {
        return new Collector() {
            public String label() { return "다음카페"; }

            public List<Map<String, Object>> collect(String query) throws Http.CollectorError {
                String suffix = Json.str(kk.get("query_suffix"), "판매");
                String q = suffix.isEmpty() ? query : query + " " + suffix;
                List<Map<String, Object>> out = new ArrayList<>();
                int pages = Json.num(kk.get("max_pages"), 1);
                boolean[] end = {true};
                for (int p = 1; p <= pages; p++) {
                    for (Doc d : kakao(http, kk, "cafe", q, p, 50, end)) {
                        String ch = Channels.of(d.url);
                        out.add(item(ch != null ? ch : "다음카페", "kkcafe:" + Text.sha1short(d.url), d));
                    }
                    if (end[0]) break;
                }
                return out;
            }
        };
    }

    /** 웹검색 → 쇼핑몰·중고거래 채널 주소만 남김 */
    public static Collector discovery(Http http, String engine, Map<String, Object> engineCfg, Map<String, Object> dc, Set<String> enabled) {
        return new Collector() {
            public String label() { return "웹검색(" + (engine.equals("naver") ? "네이버" : "다음") + ")→쇼핑·중고거래"; }

            public List<Map<String, Object>> collect(String query) throws Http.CollectorError {
                String fmt = Json.str(dc.get("query_format"), "{q} {hint}");
                List<Map<String, Object>> out = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                List<String> errors = new ArrayList<>();
                int targets = 0;
                for (Channels.Ch c : Channels.discovery()) {
                    if (!enabled.contains(c.name)) continue;
                    targets++;
                    String q = fmt.replace("{q}", query).replace("{hint}", c.hint).replace("{name}", c.name).trim();
                    List<Doc> docs;
                    try {
                        docs = engine.equals("naver") ? naver(http, engineCfg, "web", q, 1, 100)
                                : kakao(http, engineCfg, "web", q, 1, 50, null);
                    } catch (Http.NetworkError e) {
                        throw e;  // 인터넷이 끊기면 나머지 채널도 실패하므로 바로 멈춤
                    } catch (Http.CollectorError e) {
                        if (e.getMessage().contains("인증 실패") || e.getMessage().contains("키가 없습니다")) throw e;
                        errors.add(e.getMessage());
                        continue;
                    }
                    for (Doc d : docs) {
                        String ch = Channels.of(d.url);
                        if (ch == null || !enabled.contains(ch) || seen.contains(d.url)) continue;
                        seen.add(d.url);
                        out.add(item(ch, "web:" + Text.sha1short(d.url), d));
                    }
                }
                if (!errors.isEmpty() && out.isEmpty() && errors.size() == targets) throw new Http.CollectorError(errors.get(0));
                return out;
            }
        };
    }

    /** 설정에 따라 사용할 수집기 목록 */
    public static List<Collector> build(Http http, Map<String, Object> cfg) {
        List<Collector> out = new ArrayList<>();
        Set<String> on = enabledChannels(cfg);
        Map<String, Object> nv = Json.map(cfg.get("naver")), kk = Json.map(cfg.get("kakao")), dc = Json.map(cfg.get("discovery"));
        boolean nvOn = Json.bool(nv.get("enabled"), false), kkOn = Json.bool(kk.get("enabled"), false);
        Map<String, Object> src = Json.map(nv.get("sources"));
        if (nvOn && on.contains("네이버카페") && Json.bool(src.get("cafe"), true)) out.add(naverCollector(http, nv, "cafe"));
        if (nvOn && on.contains("네이버블로그") && Json.bool(src.get("blog"), true)) out.add(naverCollector(http, nv, "blog"));
        if (kkOn && on.contains("다음카페")) out.add(kakaoCafeCollector(http, kk));
        if (Json.bool(dc.get("enabled"), true)) {
            List<String> engines = dc.containsKey("engines") ? Json.strings(dc.get("engines")) : java.util.Arrays.asList("naver", "kakao");
            if (nvOn && engines.contains("naver")) out.add(discovery(http, "naver", nv, dc, on));
            if (kkOn && engines.contains("kakao")) out.add(discovery(http, "kakao", kk, dc, on));
        }
        return out;
    }

    public static Set<String> enabledChannels(Map<String, Object> cfg) {
        Map<String, Object> ch = Json.map(cfg.get("channels"));
        Set<String> on = new HashSet<>();
        for (String n : Channels.names()) if (Json.bool(ch.get(n), true)) on.add(n);
        return on;
    }
}
