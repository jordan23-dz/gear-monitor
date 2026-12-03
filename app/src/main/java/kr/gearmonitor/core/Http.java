package kr.gearmonitor.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** HTTP 요청: 호출 간격 조절, 인터넷 오류 재시도 (PC 버전 HttpClient와 같은 동작) */
public final class Http {
    public static final String UA = "GearMonitor-Android/1.0 (illegal fishing gear online monitoring; public enforcement)";

    public static class CollectorError extends Exception {
        public CollectorError(String m) { super(m); }
    }

    /** 인터넷 연결 문제(주소 찾기 실패, 연결 끊김, 시간 초과) */
    public static class NetworkError extends CollectorError {
        public NetworkError(String m) { super(m); }
    }

    public interface Log { void log(String msg); }

    public long apiDelayMs = 200;
    public int[] retryWaitsSec = {5, 20, 60};
    public int timeoutMs = 20000;
    public Log log = m -> {};
    private final Map<String, Long> last = new HashMap<>();

    private void pace(String host) {
        long now = System.currentTimeMillis();
        Long t = last.get(host);
        if (t != null && now - t < apiDelayMs) sleep(apiDelayMs - (now - t));
        last.put(host, System.currentTimeMillis());
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    public String get(String url, Map<String, String> headers) throws CollectorError {
        String host = Channels.host(url);
        pace(host);
        for (int attempt = 0; ; attempt++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(timeoutMs);
                c.setReadTimeout(timeoutMs);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9");
                if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
                int code = c.getResponseCode();
                if (code >= 400) {
                    String body = read(c.getErrorStream());
                    if ((code == 500 || code == 502 || code == 503 || code == 504) && attempt < retryWaitsSec.length) {
                        sleep(retryWaitsSec[attempt] * 1000L);
                        continue;
                    }
                    throw new CollectorError("HTTP " + code + " " + url + " " + (body.length() > 300 ? body.substring(0, 300) : body));
                }
                return read(c.getInputStream());
            } catch (UnknownHostException | SocketTimeoutException | java.net.ConnectException | java.net.NoRouteToHostException
                     | javax.net.ssl.SSLException e) {
                if (attempt < retryWaitsSec.length) {
                    log.log("인터넷 연결 오류(" + e.getClass().getSimpleName() + "). " + retryWaitsSec[attempt] + "초 후 다시 시도합니다 ("
                            + (attempt + 1) + "/" + retryWaitsSec.length + ")");
                    sleep(retryWaitsSec[attempt] * 1000L);
                    continue;
                }
                throw new NetworkError("인터넷 연결 오류 " + url + ": " + e);
            } catch (IOException e) {
                if (attempt < retryWaitsSec.length) {
                    sleep(retryWaitsSec[attempt] * 1000L);
                    continue;
                }
                throw new NetworkError("인터넷 연결 오류 " + url + ": " + e);
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    public Map<String, Object> getJson(String url, Map<String, String> headers) throws CollectorError {
        String body = get(url, headers);
        try {
            return Json.map(Json.parse(body));
        } catch (IllegalArgumentException e) {
            throw new CollectorError("응답을 해석하지 못했습니다: " + e.getMessage());
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
