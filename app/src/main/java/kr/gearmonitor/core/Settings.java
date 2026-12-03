package kr.gearmonitor.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** '설정' 화면: API 키 조회(비밀값 제외)·변경·연결 시험 (PC 버전 monitor/settings.py와 같은 동작) */
public final class Settings {
    private Settings() {}

    private static String mask(Object v) {
        String s = Search.hasValue(v) ? Search.normalizeKey(v) : "";
        return s.length() > 6 ? s.substring(0, 4) + "…" + s.substring(s.length() - 2) + " (" + s.length() + "자)" : "";
    }

    public static Map<String, Object> publicView(Map<String, Object> cfg) {
        Map<String, Object> nv = Json.map(cfg.get("naver")), kk = Json.map(cfg.get("kakao")), sc = Json.map(cfg.get("schedule"));
        return Json.of(
                "naver", Json.of("api", Json.str(nv.get("api"), "hub"),
                        "client_id", Search.hasValue(nv.get("client_id")) ? Json.str(nv.get("client_id"), "") : "",
                        "has_secret", Search.hasValue(nv.get("client_secret")), "enabled", Json.bool(nv.get("enabled"), false)),
                "kakao", Json.of("has_key", Search.hasValue(kk.get("rest_api_key")), "enabled", Json.bool(kk.get("enabled"), false),
                        "key_hint", mask(kk.get("rest_api_key"))),
                "eleventh", Json.of("has_key", false, "enabled", false, "key_hint", "", "unsupported", true),
                "schedule", Json.of("interval_hours", Json.num(sc.get("interval_hours"), 3), "batch_queries", Json.num(sc.get("batch_queries"), 6),
                        "wifi_only", Json.bool(sc.get("wifi_only"), false), "notify_high", Json.bool(sc.get("notify_high"), true)));
    }

    /** 화면에서 보낸 값으로 cfg를 고침. 비밀값은 빈칸이면 그대로 둠. 바뀐 항목 목록 반환 */
    public static List<String> applyUpdate(Map<String, Object> cfg, Map<String, Object> body) {
        List<String> changed = new ArrayList<>();
        Map<String, Object> nv = sub(cfg, "naver"), n = Json.map(body.get("naver"));
        String api = Json.str(n.get("api"), "");
        if ((api.equals("hub") || api.equals("devcenter")) && !api.equals(nv.get("api"))) { nv.put("api", api); changed.add("네이버 키 종류"); }
        String id = Search.normalizeKey(n.get("client_id"));
        if (!id.isEmpty() && !id.equals(Search.normalizeKey(nv.get("client_id")))) { nv.put("client_id", id); changed.add("네이버 Client ID"); }
        String sec = Search.normalizeKey(n.get("client_secret"));
        if (!sec.isEmpty()) { nv.put("client_secret", sec); changed.add("네이버 Client Secret"); }
        if (Json.bool(n.get("clear"), false)) { nv.put("client_id", ""); nv.put("client_secret", ""); changed.add("네이버 키 삭제"); }
        nv.put("enabled", Search.hasValue(nv.get("client_id")) && Search.hasValue(nv.get("client_secret")));

        Map<String, Object> kk = sub(cfg, "kakao"), k = Json.map(body.get("kakao"));
        String key = Search.normalizeKey(k.get("rest_api_key"));
        if (!key.isEmpty()) { kk.put("rest_api_key", key); changed.add("카카오 REST API 키"); }
        if (Json.bool(k.get("clear"), false)) { kk.put("rest_api_key", ""); changed.add("카카오 키 삭제"); }
        kk.put("enabled", Search.hasValue(kk.get("rest_api_key")));

        Map<String, Object> s = Json.map(body.get("schedule"));
        if (!s.isEmpty()) {
            Map<String, Object> sc = sub(cfg, "schedule");
            for (String f : new String[]{"interval_hours", "batch_queries"}) {
                if (s.containsKey(f)) {
                    int v = Math.max(f.equals("interval_hours") ? 1 : 1, Math.min(f.equals("interval_hours") ? 24 : 20, Json.num(s.get(f), 0)));
                    if (v != Json.num(sc.get(f), -1)) { sc.put(f, v); changed.add(f.equals("interval_hours") ? "정기 수집 간격" : "한 번에 돌 검색어 수"); }
                }
            }
            for (String f : new String[]{"wifi_only", "notify_high"}) {
                if (s.containsKey(f) && Json.bool(s.get(f), false) != Json.bool(sc.get(f), false)) {
                    sc.put(f, Json.bool(s.get(f), false));
                    changed.add(f.equals("wifi_only") ? "와이파이에서만 수집" : "고위험 알림");
                }
            }
        }
        return changed;
    }

    private static Map<String, Object> sub(Map<String, Object> cfg, String k) {
        if (!(cfg.get(k) instanceof Map)) cfg.put(k, new java.util.LinkedHashMap<String, Object>());
        return Json.map(cfg.get(k));
    }

    /** 저장하지 않고 '입력한 값'으로 시험할 임시 설정 */
    public static Map<String, Object> mergedForTest(Map<String, Object> cfg, Map<String, Object> body) {
        Map<String, Object> tmp = Json.map(Json.parse(Json.write(cfg)));
        applyUpdate(tmp, body == null ? Json.of() : body);
        return tmp;
    }

    public static List<Object> runTests(Map<String, Object> cfg) {
        Http http = new Http();
        http.apiDelayMs = 0;
        http.retryWaitsSec = new int[]{2};
        List<Object> out = new ArrayList<>();
        Map<String, Object> nv = Json.map(cfg.get("naver")), kk = Json.map(cfg.get("kakao"));
        if (Json.bool(nv.get("enabled"), false)) {
            String[][] k = {{"cafe", "네이버 카페 검색"}, {"blog", "네이버 블로그 검색"}, {"web", "네이버 웹문서 검색"}};
            for (String[] x : k) out.add(attempt(x[1], () -> Search.naver(http, nv, x[0], "통발", 1, 1)));
        } else out.add(Json.of("name", "네이버", "ok", null, "msg", "키가 없어 시험하지 않았습니다."));
        if (Json.bool(kk.get("enabled"), false)) {
            String[][] k = {{"cafe", "다음 카페 검색"}, {"web", "다음 웹문서 검색"}};
            for (String[] x : k) out.add(attempt(x[1], () -> Search.kakao(http, kk, x[0], "통발", 1, 1, null)));
        } else out.add(Json.of("name", "카카오(다음)", "ok", null, "msg", "키가 없어 시험하지 않았습니다."));
        return out;
    }

    private interface Call { Object run() throws Http.CollectorError; }

    private static Map<String, Object> attempt(String label, Call c) {
        try {
            c.run();
            return Json.of("name", label, "ok", true, "msg", "연결 성공");
        } catch (Http.CollectorError e) {
            String m = e.getMessage();
            String shortMsg;
            if (m.contains("HTTP 401") || m.contains("HTTP 403") || m.contains("인증")) shortMsg = "인증 실패 — 키 값이 맞는지, 이 API가 애플리케이션에 추가되어 있는지 확인하세요.";
            else if (e instanceof Http.NetworkError) shortMsg = "인터넷 연결 오류 — 연결 상태를 확인하세요.";
            else if (m.contains("HTTP 429")) shortMsg = "호출 한도 초과 — 잠시 후 다시 시도하세요.";
            else shortMsg = m.split("\n")[0].length() > 160 ? m.split("\n")[0].substring(0, 160) : m.split("\n")[0];
            return Json.of("name", label, "ok", false, "msg", shortMsg, "detail", m.length() > 400 ? m.substring(0, 400) : m);
        }
    }
}
