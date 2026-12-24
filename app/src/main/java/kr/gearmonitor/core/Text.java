package kr.gearmonitor.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 글자 정리 도우미 (PC 버전 detector.py의 clean_text·squash·fingerprint·similar와 같은 동작) */
public final class Text {
    private Text() {}

    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern WS = Pattern.compile("\\s+", Rx.UNICODE);
    // PC 버전 _PUNCT_RE와 같은 문자 집합(공백·특수문자). ❤️의 변형 선택자(U+FE0F) 포함
    private static final Pattern PUNCT = Pattern.compile(
            "[\\s\\-_·•.,/\\\\|()\\[\\]{}<>~!@#$%^&*+=:;\"'`?※★☆♥❤\\x{FE0F}▶▷◆◇■□【】「」『』“”‘’]+",
            Rx.UNICODE);

    public static String clean(String text) {
        if (text == null || text.isEmpty()) return "";
        String t = TAG.matcher(text).replaceAll(" ");
        t = t.replace("&quot;", "\"").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'");
        t = Normalizer.normalize(t, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return WS.matcher(t).replaceAll(" ").trim();
    }

    public static String squash(String text) {
        return PUNCT.matcher(text).replaceAll("");
    }

    private static final Set<String> FILLER = new HashSet<>(Arrays.asList(
            "재입고", "신상", "신제품", "특가", "할인", "무료배송", "당일발송", "최신", "정품", "새상품", "판매", "팝니다",
            "처분", "급처", "세일", "best", "hot", "new", "차", "개", "세트"));
    private static final Pattern TOKEN = Pattern.compile("[가-힣a-z]+");

    public static Set<String> titleTokens(String title) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = TOKEN.matcher(clean(title));
        while (m.find()) {
            String t = m.group();
            if (!FILLER.contains(t) && t.length() > 1) out.add(t);
        }
        return out;
    }

    public static boolean similar(String a, String b) {
        Set<String> ta = titleTokens(a), tb = titleTokens(b);
        if (ta.isEmpty() || tb.isEmpty()) return false;
        Set<String> inter = new HashSet<>(ta);
        inter.retainAll(tb);
        Set<String> uni = new HashSet<>(ta);
        uni.addAll(tb);
        return (double) inter.size() / uni.size() >= 0.6;
    }

    public static String fingerprint(String title) {
        String core = squash(clean(title)).replaceAll("\\d+", "");
        return hex(sha("SHA-1", core.getBytes(StandardCharsets.UTF_8))).substring(0, 12);
    }

    public static byte[] sha(String algo, byte[] data) {
        try {
            return MessageDigest.getInstance(algo).digest(data);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static String sha256(String s) { return hex(sha("SHA-256", s.getBytes(StandardCharsets.UTF_8))); }

    public static String sha1short(String s) { return hex(sha("SHA-1", s.getBytes(StandardCharsets.UTF_8))).substring(0, 16); }

    public static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** 파이썬의 html.unescape(re.sub('<[^>]+>','',t)).strip() 에 해당 */
    /** 파이썬 str.strip()과 같게 앞뒤 공백(유니코드 포함) 제거 */
    public static String pyStrip(String t) {
        if (t == null) return "";
        int a = 0, b = t.length();
        while (a < b && isPySpace(t.charAt(a))) a++;
        while (b > a && isPySpace(t.charAt(b - 1))) b--;
        return t.substring(a, b);
    }

    private static boolean isPySpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u001c' || c == '\u001d' || c == '\u001e' || c == '\u001f' || c == '\u0085';
    }

    public static String stripTags(String t) {
        if (t == null) return "";
        String s = TAG.matcher(t).replaceAll("");
        s = s.replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&nbsp;", " ").replace("&amp;", "&");
        return s.trim();
    }

    /** 숫자 표기: 12.0 → "12", 12.5 → "12.5" (파이썬 {:g}) */
    public static String g(double v) {
        if (v == Math.rint(v)) return Long.toString((long) v);
        return Double.toString(v);
    }
}
