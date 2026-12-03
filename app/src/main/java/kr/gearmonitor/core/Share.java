package kr.gearmonitor.core;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 다른 앱(당근·번개장터·쿠팡·테무 등)에서 '공유'로 받은 글을 게시물로 바꿉니다.
 * 공유 내용에 상품명이 없고 주소만 있으면, 그 페이지 한 개를 열어 제목(og:title)과 설명을 읽습니다.
 */
public final class Share {
    private Share() {}

    private static final Pattern URL_RE = Pattern.compile("https?://[^\\s<>\"']+");
    private static final Pattern OG = Pattern.compile(
            "<meta[^>]+(?:property|name)\\s*=\\s*[\"'](og:title|og:description|description|twitter:title)[\"'][^>]*content\\s*=\\s*[\"']([^\"']*)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern OG_REV = Pattern.compile(
            "<meta[^>]+content\\s*=\\s*[\"']([^\"']*)[\"'][^>]*(?:property|name)\\s*=\\s*[\"'](og:title|og:description|description|twitter:title)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE = Pattern.compile("<title[^>]*>([^<]*)</title>", Pattern.CASE_INSENSITIVE);

    /** 공유받은 글(text)과 제목(subject)으로 등록용 정보를 만듦 */
    public static Map<String, Object> fromShared(String subject, String text, boolean fetchPage) {
        String all = ((subject == null ? "" : subject) + " " + (text == null ? "" : text)).trim();
        Matcher m = URL_RE.matcher(all);
        String url = m.find() ? m.group().replaceAll("[).,]+$", "") : "";
        String rest = (text == null ? "" : text).replace(url, " ").replaceAll("\\s+", " ").trim();
        String title = subject != null && !subject.trim().isEmpty() ? subject.trim() : rest;
        String desc = rest.equals(title) ? "" : rest;
        String finalUrl = url;
        if (fetchPage && !url.isEmpty() && (title.isEmpty() || title.length() < 6)) {
            String[] meta = fetchMeta(url);
            if (meta != null) {
                if (!meta[0].isEmpty()) title = title.isEmpty() ? meta[0] : title + " " + meta[0];
                if (!meta[1].isEmpty()) desc = (desc + " " + meta[1]).trim();
                if (!meta[2].isEmpty()) finalUrl = meta[2];
            }
        }
        if (title.isEmpty()) title = url;
        return Json.of("url", finalUrl, "title", title.length() > 300 ? title.substring(0, 300) : title,
                "description", desc.length() > 1500 ? desc.substring(0, 1500) : desc, "query", "공유 등록");
    }

    /** [제목, 설명, 최종 주소] — 실패하면 null */
    public static String[] fetchMeta(String url) {
        try {
            String cur = url;
            for (int hop = 0; hop < 5; hop++) {  // 짧은 링크(link.coupang.com 등)는 다른 주소로 넘겨줌
                HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) GearMonitor/1.0");
                c.setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                    cur = new URL(new URL(cur), c.getHeaderField("Location")).toString();
                    c.disconnect();
                    continue;
                }
                if (code >= 400) return new String[]{"", "", cur};
                String ct = c.getContentType() == null ? "" : c.getContentType();
                Charset cs = StandardCharsets.UTF_8;
                int k = ct.toLowerCase().indexOf("charset=");
                if (k >= 0) try { cs = Charset.forName(ct.substring(k + 8).split(";")[0].trim()); } catch (Exception ignored) {}
                String html;
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0 && bo.size() < 512 * 1024) bo.write(buf, 0, n);
                    html = new String(bo.toByteArray(), cs);
                }
                c.disconnect();
                String title = "", desc = "";
                for (Pattern p : new Pattern[]{OG, OG_REV}) {
                    Matcher m = p.matcher(html);
                    while (m.find()) {
                        String key = (p == OG ? m.group(1) : m.group(2)).toLowerCase();
                        String val = Text.stripTags(p == OG ? m.group(2) : m.group(1));
                        if ((key.equals("og:title") || key.equals("twitter:title")) && title.isEmpty()) title = val;
                        if ((key.equals("og:description") || key.equals("description")) && desc.isEmpty()) desc = val;
                    }
                }
                if (title.isEmpty()) {
                    Matcher t = TITLE.matcher(html);
                    if (t.find()) title = Text.stripTags(t.group(1));
                }
                return new String[]{title.trim(), desc.trim(), cur};
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }
}
