package kr.gearmonitor.core;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 점검 채널 정의 — PC 버전 monitor/channels.py와 같은 목록 */
public final class Channels {
    private Channels() {}

    public static final class Ch {
        public final String name, hint, method;
        public final List<String> domains;
        Ch(String name, List<String> domains, String hint, String method) {
            this.name = name; this.domains = domains; this.hint = hint; this.method = method;
        }
    }

    private static Ch c(String n, String[] d, String h, String m) { return new Ch(n, Arrays.asList(d), h, m); }

    public static final List<Ch> ALL = Collections.unmodifiableList(Arrays.asList(
            c("스마트스토어", new String[]{"smartstore.naver.com", "brand.naver.com"}, "스마트스토어", "웹검색(네이버·다음)"),
            c("네이버쇼핑", new String[]{"shopping.naver.com", "search.shopping.naver.com", "msearch.shopping.naver.com"}, "네이버쇼핑", "웹검색(네이버·다음)"),
            c("네이버카페", new String[]{"cafe.naver.com"}, "", "네이버 카페 검색 API"),
            c("네이버블로그", new String[]{"blog.naver.com"}, "", "네이버 블로그 검색 API"),
            c("다음카페", new String[]{"cafe.daum.net"}, "", "다음 카페 검색 API"),
            c("당근", new String[]{"daangn.com"}, "당근", "웹검색"),
            c("번개장터", new String[]{"bunjang.co.kr"}, "번개장터", "웹검색"),
            c("쿠팡", new String[]{"coupang.com"}, "쿠팡", "웹검색(네이버·다음)"),
            c("11번가", new String[]{"11st.co.kr"}, "11번가", "웹검색(네이버·다음)"),
            c("G마켓", new String[]{"gmarket.co.kr"}, "G마켓", "웹검색"),
            c("옥션", new String[]{"auction.co.kr"}, "옥션", "웹검색"),
            c("롯데ON", new String[]{"lotteon.com"}, "롯데온", "웹검색(네이버·다음)"),
            c("SSG", new String[]{"ssg.com"}, "SSG", "웹검색"),
            c("카카오", new String[]{"store.kakao.com", "gift.kakao.com", "shoppinghow.kakao.com", "pf.kakao.com", "kakao.com"}, "카카오 톡스토어", "웹검색(네이버·다음)"),
            c("밴드", new String[]{"band.us"}, "밴드", "웹검색(공개 글) + 공유로 등록"),
            c("테무", new String[]{"temu.com"}, "테무", "웹검색 + 공유로 등록"),
            c("알리익스프레스", new String[]{"aliexpress.com", "aliexpress.us", "aliexpress.ru"}, "알리익스프레스", "웹검색 + 공유로 등록")));

    public static final Map<String, String> ALIASES = new HashMap<>();
    static {
        ALIASES.put("중고나라", "네이버카페");
        ALIASES.put("옥션(G마켓)", "옥션");
        ALIASES.put("롯데온", "롯데ON");
    }

    public static List<String> names() {
        List<String> n = new ArrayList<>();
        for (Ch c : ALL) n.add(c.name);
        return n;
    }

    /** 웹검색으로 찾는 채널(자체 검색 API가 있는 카페·블로그 제외) */
    public static List<Ch> discovery() {
        List<Ch> out = new ArrayList<>();
        for (Ch c : ALL) if (!c.name.equals("네이버카페") && !c.name.equals("네이버블로그") && !c.name.equals("다음카페")) out.add(c);
        return out;
    }

    public static String host(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            String u = url.contains("://") ? url : "https://" + url;
            String h = new URI(u.replace(" ", "%20")).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            // 한글 등이 섞인 주소: 직접 잘라냄
            String u = url.replaceFirst("^[a-zA-Z]+://", "");
            int k = u.indexOf('/');
            String h = k >= 0 ? u.substring(0, k) : u;
            k = h.indexOf(':');
            if (k >= 0) h = h.substring(0, k);
            return h.toLowerCase(Locale.ROOT);
        }
    }

    /** 주소로 채널 판별. 목록에 없는 사이트면 null */
    public static String of(String url) {
        String h = host(url);
        if (h.isEmpty()) return null;
        String best = null;
        int bestLen = -1;
        for (Ch c : ALL)
            for (String d : c.domains)
                if ((h.equals(d) || h.endsWith("." + d)) && d.length() > bestLen) {
                    best = c.name;
                    bestLen = d.length();
                }
        return best;
    }
}
