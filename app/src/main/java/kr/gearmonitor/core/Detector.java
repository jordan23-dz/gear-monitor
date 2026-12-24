package kr.gearmonitor.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 불법어구 탐지 엔진 — PC 버전 monitor/detector.py를 그대로 옮긴 것입니다.
 * 규칙은 assets/illegal_gear_rules.json(PC 버전과 같은 파일)에서 읽습니다.
 */
public final class Detector {
    /** 탐지 방식이 바뀌면 올림 → 기존 데이터 자동 재판별 */
    public static final String ANALYZER_VERSION = "6-desc-cut";

    private static final int U = Rx.UNICODE;
    private static final int UI = U | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final String SHOP_SUFFIX = "(?:몰|샵|숍|상회|상사|마켓|스토어|쇼핑|마트|컴퍼니|아울렛|닷컴|코리아|공식|store|shop|mall|market|official|korea)";
    private static final Pattern SHOP_TOKEN = Pattern.compile("[\\[(【]?[^\\s\\[\\]()【】]+" + SHOP_SUFFIX + "[\\])】]?(?=\\s|$|[,.!/|:])", UI);
    private static final Pattern SELLER_LABEL = Pattern.compile("(?:판매자|판매처|상호|업체명|스토어명|상점명|셀러|seller|store)\\s*[:：]\\s*\\S+(?:\\s\\S+)?", UI);
    private static final Pattern TITLE_SUFFIX = Pattern.compile("\\s(?::|\\||ㅣ)\\s([^:|ㅣ]{1,30})$", U);
    private static final Set<String> TITLE_SUFFIX_PLATFORMS = new HashSet<>(Arrays.asList(
            "스마트스토어", "네이버쇼핑", "카카오", "밴드", "롯데ON", "SSG", "G마켓", "옥션", "11번가", "쿠팡"));

    private static final Pattern SALE_TITLE_END = Pattern.compile("((판매|처분|급처|양도)\\s*(합니다|해요|함|중)?|팝니다|정리\\s*(합니다|해요))\\s*[!.~]*$", U);
    private static final Pattern PRICE1 = Pattern.compile("(\\d[\\d,]*\\s*(원|만\\s*원|만원|천원)|₩\\s*\\d|\\d+\\s*(krw|usd|\\$))", U);
    private static final Pattern PRICE2 = Pattern.compile("\\$\\s*\\d", U);
    private static final Pattern SALE_TAG = Pattern.compile("[\\[(【<〔]\\s*(판매|팝니다|판매중)\\s*[\\])】>〕]", U);
    private static final Pattern TITLE_SALE = Pattern.compile("(판매|팝니다|팔아요|처분|급처|양도|분양|택포|정리\\s*(?:합니다|해요|함)|[\\[(【<〔]\\s*(판매|팝니다)\\s*[\\])】>〕]|\\d[\\d,]*\\s*(원|만\\s*원|만원))", U);
    private static final Pattern BUY_TAG = Pattern.compile("[\\[(【<〔]\\s*(구매|삽니다|구합니다)\\s*[\\])】>〕]", U);

    private static final Pattern NET_CTX = Pattern.compile("그물|망|통발|자망|투망|net|trap", U);
    private static final Pattern MESH_A = Pattern.compile("(?:망목|그물코|코\\s*크기|코사이즈|코|mesh)\\s*[:：]?\\s*(\\d+(?:\\.\\d+)?)\\s*(mm|㎜|밀리|cm|㎝|센치|센티)", U);
    private static final Pattern MESH_B = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(mm|㎜|밀리|cm|㎝|센치|센티)\\s*(?:망목|그물코|코|mesh)", U);
    private static final Pattern BULK = Pattern.compile("(\\d{2,5})\\s*(?:개입|개|ea|pcs|set|세트)", U);
    private static final Pattern MULTI_CTX = Pattern.compile("통발|trap|cage|그물|어망|net", U);
    private static final Pattern MULTI = Pattern.compile("(\\d{1,3})\\s*(?:칸|구멍|홀|입구|단|개\\s*입구|holes?|sections?|entrances?|doors?)", U);

    /** 원래 표현과 비교용으로 정리한 표현 */
    private static final class Term {
        final String orig, key;
        Term(String orig, String key) { this.orig = orig; this.key = key; }
    }

    private static final class Rule {
        String id, name, category;
        int weight;
        List<Term> terms;          // 단어 목록 규칙
        List<List<Term>> groups;   // 조합 규칙(모든 묶음이 하나 이상 일치)
    }

    private static final class Group {
        final int weight;
        final List<Term> terms;
        Group(int w, List<Term> t) { weight = w; terms = t; }
    }

    private Map<String, Object> cfg;
    private Map<String, Object> levels, categories, spec, saleCfg;
    private final List<Rule> rules = new ArrayList<>();
    private final List<Map<String, Object>> excl = new ArrayList<>();
    private final List<List<Term>> exclTerms = new ArrayList<>();
    private final List<Group> sale = new ArrayList<>(), nonsale = new ArrayList<>();
    private List<Term> buy = new ArrayList<>();
    private Set<String> weak = new HashSet<>();
    private List<Term> reviewTitle = new ArrayList<>();
    private Map<String, Object> nameCfg;
    private List<Term> nameTerms = new ArrayList<>();
    private final List<Pattern> nickRes = new ArrayList<>();
    private final List<Pattern> nlUrl = new ArrayList<>(), nlTitle = new ArrayList<>(), descCut = new ArrayList<>(), catTail = new ArrayList<>();
    private final Set<String> catPlatforms = new HashSet<>();
    private Pattern catRe;
    private boolean catNoDesc;
    private String rulesText;

    public Detector(String rulesJson) { load(rulesJson); }

    public void load(String rulesJson) {
        this.rulesText = rulesJson;
        cfg = Json.obj(rulesJson);
        levels = Json.map(cfg.get("levels"));
        categories = Json.map(cfg.get("categories"));
        rules.clear();
        for (Object o : Json.list(cfg.get("rules"))) {
            Map<String, Object> r = Json.map(o);
            Rule rr = new Rule();
            rr.id = Json.str(r.get("id"), "");
            rr.name = Json.str(r.get("name"), "");
            rr.category = Json.str(r.get("category"), "");
            rr.weight = Json.num(r.get("weight"), 0);
            if (r.containsKey("terms")) rr.terms = squashed(Json.strings(r.get("terms")));
            if (r.containsKey("all_of")) {
                rr.groups = new ArrayList<>();
                for (Object g : Json.list(r.get("all_of"))) rr.groups.add(squashed(Json.strings(g)));
            }
            rules.add(rr);
        }
        excl.clear();
        exclTerms.clear();
        for (Object o : Json.list(cfg.get("exclusions"))) {
            Map<String, Object> e = Json.map(o);
            excl.add(e);
            exclTerms.add(squashed(Json.strings(e.get("terms"))));
        }
        spec = Json.map(cfg.get("spec_checks"));
        saleCfg = Json.map(cfg.get("sale_intent"));
        sale.clear();
        nonsale.clear();
        for (Object o : Json.list(saleCfg.get("sale_terms"))) {
            Map<String, Object> g = Json.map(o);
            sale.add(new Group(Json.num(g.get("weight"), 0), spaced(Json.strings(g.get("terms")))));
        }
        for (Object o : Json.list(saleCfg.get("non_sale_terms"))) {
            Map<String, Object> g = Json.map(o);
            nonsale.add(new Group(Json.num(g.get("weight"), 0), spaced(Json.strings(g.get("terms")))));
        }
        buy = spaced(Json.strings(saleCfg.get("buy_terms")));
        // 강한 판매 표현으로 치지 않는 단어(쇼핑 버튼·제휴 링크 문구 — 리뷰 블로그에도 흔함)
        weak = new HashSet<>();
        for (String w : Json.strings(saleCfg.get("not_strong_terms"))) weak.add(Text.clean(w));
        reviewTitle = spaced(Json.strings(saleCfg.get("review_title_terms")));
        // 판매글 하나가 아닌 페이지(상점·카테고리·검색·커뮤니티)
        Map<String, Object> nl = Json.map(saleCfg.get("non_listing"));
        nlUrl.clear(); nlTitle.clear(); descCut.clear(); catTail.clear(); catPlatforms.clear();
        for (String x : Json.strings(nl.get("url_patterns"))) nlUrl.add(Pattern.compile(x, U | Rx.I));
        for (String x : Json.strings(nl.get("title_patterns"))) nlTitle.add(Pattern.compile(x, U | Rx.I));
        for (String x : Json.strings(saleCfg.get("description_cut"))) descCut.add(Pattern.compile(x, U | Rx.I));
        // 쇼핑몰 검색 카테고리 꼬리표(' - 격리박스/치어망')
        Map<String, Object> cs = Json.map(saleCfg.get("category_suffix"));
        catPlatforms.addAll(Json.strings(cs.get("platforms")));
        for (String x : Json.strings(cs.get("strip_patterns"))) catTail.add(Pattern.compile(x, U));
        catRe = Pattern.compile("\\s-\\s*([^-]{1," + Json.num(cs.get("max_len"), 20) + "})$", U);
        catNoDesc = Json.bool(cs.get("ignore_description"), false);
        // 이름(판매자·작성자·블로그·카페)에 어구 명칭이 들어간 글
        nameCfg = Json.map(cfg.get("name_filter"));
        List<String> nt = new ArrayList<>();
        for (Object o : Json.list(cfg.get("rules"))) nt.addAll(Json.strings(Json.map(o).get("terms")));
        nt.addAll(Json.strings(nameCfg.get("extra_terms")));
        nameTerms = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        TreeSet<String> alts = new TreeSet<>((a, b) -> a.length() != b.length() ? b.length() - a.length() : a.compareTo(b));
        for (String t0 : nt) {
            String k = Text.squash(Text.clean(t0));
            if (k.length() >= 2 && seen.add(k)) {
                nameTerms.add(new Term(t0, k));
                alts.add(Text.clean(t0));
            }
        }
        String G = "(?:" + (alts.isEmpty() ? "(?!)" : join(alts)) + ")";
        String suf = alts(Json.strings(nameCfg.get("nick_suffixes")));
        String lab = alts(Json.strings(nameCfg.get("nick_labels")));
        nickRes.clear();
        nickRes.add(Pattern.compile("[^\\s\\[\\]()<>【】]*" + G + "[^\\s\\[\\]()<>【】]*?(?:\\s?님|" + suf + ")(?=$|의|[\\s,.!?~^/|:\\]\\)】>])", U));
        nickRes.add(Pattern.compile("(?:" + lab + ")\\s*[)\\]]?\\s*[:：]?\\s*[^\\s]*" + G + "[^\\s]*", U));
        nickRes.add(Pattern.compile("[^\\s\\[\\]()<>【】]*" + G + "[^\\s\\[\\]()<>【】]*의\\s*(?:블로그|포스트|카페|채널|티스토리|유튜브|이야기|일기|일상|낚시|해루질|바다|캠핑)", U));
    }

    private static String join(Collection<String> xs) {
        StringBuilder sb = new StringBuilder();
        for (String x : xs) sb.append(sb.length() > 0 ? "|" : "").append(Pattern.quote(x));
        return sb.toString();
    }

    private static String alts(List<String> xs) {
        TreeSet<String> s = new TreeSet<>((a, b) -> a.length() != b.length() ? b.length() - a.length() : a.compareTo(b));
        for (String x : xs) s.add(x.toLowerCase(Locale.ROOT));
        return s.isEmpty() ? "(?!)" : join(s);
    }

    /** 판매자·작성자·블로그·카페 이름에 든 어구 명칭(없으면 빈 목록) */
    public List<String> nameHasGear(String name) {
        List<String> out = new ArrayList<>();
        String sq = Text.squash(Text.clean(name == null ? "" : name));
        if (sq.isEmpty()) return out;
        for (Term t : nameTerms) if (sq.contains(t.key)) out.add(t.orig);
        return out;
    }

    /** 글 속의 닉네임·호칭(빠라뽕님, 작살왕, 닉네임: 빠라뽕 등)을 뺀다 */
    public String stripNicknames(String text, List<String> removedOut) {
        String t = Text.clean(text == null ? "" : text);
        for (Pattern p : nickRes) {
            Matcher m = p.matcher(t);
            while (m.find()) removedOut.add(String.join(" ", m.group().trim().split("\\s+")));
            t = p.matcher(t).replaceAll(" ");
        }
        return t;
    }

    private static List<Term> squashed(List<String> ts) {
        List<Term> out = new ArrayList<>();
        for (String t : ts) out.add(new Term(t, Text.squash(Text.clean(t))));
        return out;
    }

    // 판매 판별 단어는 띄어쓰기를 살려 비교(예: '해루질 문어'가 '질문'으로 잘못 잡히지 않도록)
    private static List<Term> spaced(List<String> ts) {
        List<Term> out = new ArrayList<>();
        for (String t : ts) out.add(new Term(t, Text.clean(t)));
        return out;
    }

    private static List<String> hits(List<Term> terms, String text) {
        List<String> out = new ArrayList<>();
        for (Term t : terms) if (!t.key.isEmpty() && text.contains(t.key)) out.add(t.orig);
        return out;
    }

    public Map<String, Object> config() { return cfg; }
    public String rulesText() { return rulesText; }
    public Map<String, Object> categories() { return categories; }
    public Map<String, Object> saleCfg() { return saleCfg; }
    public Map<String, Object> spec() { return spec; }
    public List<String> searchTerms() { return Json.strings(cfg.get("search_terms")); }
    public int level(String k) { return Json.num(levels.get(k), 0); }

    public String levelOf(int score) {
        if (score >= level("high")) return "높음";
        if (score >= level("medium")) return "중간";
        if (score >= level("low")) return "낮음";
        return "해당없음";
    }

    public List<String> strictPlatforms() { return Json.strings(saleCfg.get("strict_platforms")); }

    // ---------------- 판매자·상점 이름 빼기 ----------------
    /** [정리된 제목, 정리된 설명] 과 뺀 부분 목록 */
    public static String[] stripSeller(String title, String description, String platform, String seller, List<String> removedOut) {
        List<String> removed = new ArrayList<>();
        String t = Text.clean(title), d = Text.clean(description);
        if (platform != null && TITLE_SUFFIX_PLATFORMS.contains(platform)) {
            Matcher m = TITLE_SUFFIX.matcher(t);
            if (m.find()) {
                removed.add(m.group(1).trim());
                t = t.substring(0, m.start());
            }
        }
        if (seller != null && !seller.isEmpty()) {
            String sn = Text.clean(seller);
            if (sn.length() >= 2) {
                if (t.contains(sn) || d.contains(sn)) removed.add(sn);
                t = t.replace(sn, " ");
                d = d.replace(sn, " ");
            }
        }
        String[] parts = {t, d};
        for (int k = 0; k < 2; k++) {
            String part = parts[k];
            Matcher m = SELLER_LABEL.matcher(part);
            while (m.find()) removed.add(m.group());
            part = SELLER_LABEL.matcher(part).replaceAll(" ");
            Matcher s2 = SHOP_TOKEN.matcher(part);
            while (s2.find()) removed.add(s2.group());
            part = SHOP_TOKEN.matcher(part).replaceAll(" ");
            parts[k] = part;
        }
        removedOut.addAll(new LinkedHashSet<>(removed));
        return parts;
    }

    // ---------------- 판매글 판별 ----------------
    public Object[] saleIntent(String text, String platform, String title) {
        List<String> why = new ArrayList<>();
        if (saleCfg.isEmpty()) return new Object[]{"판매", 0, why};
        String t = Text.clean(text);
        int score = 0;
        boolean strong = false;
        String tt = Text.clean(title);
        if (SALE_TITLE_END.matcher(tt).find()) {
            score += 3;
            strong = true;
            why.add("+3 제목이 판매 표현으로 끝남");
        }
        boolean strict = platform != null && strictPlatforms().contains(platform);
        List<Group> all = new ArrayList<>(sale);
        all.addAll(nonsale);
        for (Group g : all) {
            List<String> h = hits(g.terms, t);
            if (!h.isEmpty()) {
                score += g.weight;
                // 블로그·카페에서는 '구매하기·무료배송·구매링크' 같은 쇼핑 문구만으로는 판매글로 보지 않음
                if (g.weight >= 3) {
                    if (!strict) strong = true;
                    else for (String x : h) if (!weak.contains(Text.clean(x))) { strong = true; break; }
                }
                why.add((g.weight > 0 ? "+" : "") + g.weight + " " + String.join(", ", h.subList(0, Math.min(3, h.size()))));
            }
        }
        if (PRICE1.matcher(t).find() || PRICE2.matcher(t).find()) {
            int w = Json.num(saleCfg.get("price_pattern_weight"), 2);
            score += w;
            why.add("+" + w + " 가격 표기");
        }
        Map<String, Object> pb = Json.map(saleCfg.get("platform_bonus"));
        if (platform != null && Json.strings(pb.get("platforms")).contains(platform)) {
            int w = Json.num(pb.get("score"), 5);
            score += w;
            why.add("+" + w + " 쇼핑·거래 플랫폼(" + platform + ")");
            strong = true;
        }
        if (SALE_TAG.matcher(t).find()) {
            score += 3;
            strong = true;
            why.add("+3 [판매] 말머리");
        }
        boolean buyTag = BUY_TAG.matcher(t).find();
        List<String> b = hits(buy, t);
        if (b.isEmpty() && buyTag) b.add("[구매] 말머리");
        boolean shop = platform != null && Json.strings(pb.get("platforms")).contains(platform);
        if (!shop) {
            List<String> rv = hits(reviewTitle, tt);
            if (!rv.isEmpty() && !TITLE_SALE.matcher(tt).find()) {
                why.add("후기·정보글 제목(" + String.join(", ", rv.subList(0, Math.min(3, rv.size()))) + ") — 판매 표현 없음");
                return new Object[]{"비판매", score, why};
            }
        }
        int threshold = Json.num(saleCfg.get("threshold"), 3);
        String label;
        if (!b.isEmpty() && !strong) {
            label = "구매";
            why.add("구매 표현: " + String.join(", ", b.subList(0, Math.min(3, b.size()))));
        } else if (score >= threshold && (strong || !strict)) {
            label = "판매";
        } else if (score >= threshold && strict) {
            label = "비판매";
            why.add(platform + "은 분명한 판매 표현(팝니다·판매합니다·[판매] 등)이 있어야 판매글로 인정");
        } else if (!b.isEmpty()) {
            label = "구매";
            why.add("구매 표현: " + String.join(", ", b.subList(0, Math.min(3, b.size()))));
        } else {
            label = "비판매";
        }
        return new Object[]{label, score, why};
    }

    // ---------------- 탐지 ----------------
    /** 쇼핑몰 제목 → {상품명, 검색 카테고리}. 해당 플랫폼이 아니거나 카테고리가 없으면 {제목, ""} */
    public String[] splitCategory(String title, String platform) {
        if (platform == null || !catPlatforms.contains(platform)) return new String[]{title, ""};
        String t = title == null ? "" : title;
        for (Pattern p : catTail) t = p.matcher(t).replaceAll("");
        t = Text.pyStrip(t);
        Matcher m = catRe.matcher(t);
        if (!m.find()) return new String[]{t, ""};
        return new String[]{Text.pyStrip(t.substring(0, m.start())), Text.pyStrip(m.group(1))};
    }

    /** 판매글 하나가 아닌 페이지면 이유, 아니면 "" */
    public String nonListing(String title, String url) {
        String u = url == null ? "" : url;
        if (!u.isEmpty()) for (Pattern p : nlUrl) if (p.matcher(u).find()) return "상점·카테고리·검색·커뮤니티 페이지(주소 기준)";
        for (Pattern p : nlTitle) if (p.matcher(title == null ? "" : title).find()) return "상점·카테고리·검색·커뮤니티 페이지(제목 기준)";
        return "";
    }

    /** 설명 속 '이 상품과 비슷해요'·'추천 상품' 같은 다른 상품 목록부터 뒤는 버림 */
    public String cutDescription(String d) {
        d = d == null ? "" : d;
        for (Pattern p : descCut) {
            Matcher m = p.matcher(d);
            if (m.find()) d = d.substring(0, m.start());
        }
        return d;
    }

    public Map<String, Object> analyze(String title, String description, String platform, String seller) {
        return analyze(title, description, platform, seller, null);
    }

    public Map<String, Object> analyze(String title, String description, String platform, String seller, String url) {
        title = title == null ? "" : title;
        description = cutDescription(description);
        List<String> sellerRemoved = new ArrayList<>();
        // 쇼핑몰 검색 카테고리 꼬리표는 상품명이 아님
        String[] pc = splitCategory(title, platform);
        String cat = pc[1];
        String descForGear = (catNoDesc && platform != null && catPlatforms.contains(platform)) ? "" : description;
        String[] g = stripSeller(pc[0], descForGear, platform, seller, sellerRemoved);
        // 글 속 닉네임·호칭(빠라뽕님, 작살왕, 닉네임: 빠라뽕 …)도 뺌
        List<String> nick = new ArrayList<>();
        g[0] = stripNicknames(g[0], nick);
        g[1] = stripNicknames(g[1], nick);
        for (String x : nick) if (!sellerRemoved.contains(x)) sellerRemoved.add(x);
        String text = Text.clean(g[0] + " " + g[1]);
        String sq = Text.squash(text);
        List<Map<String, Object>> matches = new ArrayList<>();

        for (Rule r : rules) {
            List<String> hit = new ArrayList<>();
            if (r.terms != null) hit = hits(r.terms, sq);
            else if (r.groups != null) {
                boolean all = true;
                List<String> firsts = new ArrayList<>();
                for (List<Term> grp : r.groups) {
                    List<String> h = hits(grp, sq);
                    if (h.isEmpty()) { all = false; break; }
                    firsts.add(h.get(0));
                }
                if (all) hit = firsts;
            }
            if (!hit.isEmpty())
                matches.add(match(r.id, r.name, r.category, r.weight, hit.subList(0, Math.min(5, hit.size()))));
        }

        // 규격 검사 — 망목(그물코) 크기
        Map<String, Object> mesh = Json.map(spec.get("mesh"));
        if (!mesh.isEmpty() && NET_CTX.matcher(text).find()) {
            List<Double> sizes = new ArrayList<>();
            for (Pattern p : new Pattern[]{MESH_A, MESH_B}) {
                Matcher m = p.matcher(text);
                while (m.find()) {
                    double v = Double.parseDouble(m.group(1));
                    String u = m.group(2);
                    if (u.equals("cm") || u.equals("㎝") || u.equals("센치") || u.equals("센티")) v *= 10;
                    sizes.add(v);
                }
            }
            double maxMm = Json.dbl(mesh.get("max_mm"), 0);
            if (!sizes.isEmpty()) {
                double mn = sizes.stream().mapToDouble(Double::doubleValue).min().getAsDouble();
                if (mn <= maxMm)
                    matches.add(match("S-MESH", mesh.get("name") + " (" + Text.g(mn) + "mm ≤ " + Text.g(maxMm) + "mm)",
                            Json.str(mesh.get("category"), "net"), Json.num(mesh.get("weight"), 0), java.util.Collections.singletonList("망목 " + Text.g(mn) + "mm")));
            }
        }
        // 규격 검사 — 통발 대량
        Map<String, Object> bulk = Json.map(spec.get("trap_bulk"));
        if (!bulk.isEmpty() && (text.contains("통발") || text.contains("trap"))) {
            int mx = maxGroup(BULK, text);
            if (mx >= 0 && mx >= Json.num(bulk.get("min_count"), 9999))
                matches.add(match("S-BULK", bulk.get("name") + " (" + mx + "개)", Json.str(bulk.get("category"), "net"),
                        Json.num(bulk.get("weight"), 0), java.util.Collections.singletonList(mx + "개")));
        }
        // 규격 검사 — 다단 연결 통발(지네통발)
        Map<String, Object> multi = Json.map(spec.get("trap_multi"));
        if (!multi.isEmpty() && MULTI_CTX.matcher(text).find()) {
            int mx = maxGroup(MULTI, text);
            boolean named = false;
            for (Map<String, Object> m : matches) {
                Object id = m.get("rule");
                if ("N04".equals(id) || "N05".equals(id)) named = true;
            }
            if (mx >= 0 && mx >= Json.num(multi.get("min_sections"), 9999) && !named)
                matches.add(match("S-MULTI", multi.get("name") + " (" + mx + "칸)", Json.str(multi.get("category"), "net"),
                        Json.num(multi.get("weight"), 0), java.util.Collections.singletonList(mx + "칸")));
        }

        int penalty = 0;
        List<Map<String, Object>> excluded = new ArrayList<>();
        String sqEx = cat.isEmpty() ? sq : Text.squash(Text.clean(text + " " + cat));  // 제외어는 검색 카테고리까지 봄
        for (int k = 0; k < excl.size(); k++) {
            List<String> h = hits(exclTerms.get(k), sqEx);
            if (!h.isEmpty()) {
                int p = Json.num(excl.get(k).get("penalty"), 0);
                penalty += p;
                excluded.add(Json.of("name", excl.get(k).get("name"), "evidence", h.subList(0, Math.min(3, h.size())), "penalty", -p));
            }
        }
        int raw = 0;
        for (Map<String, Object> m : matches) raw += Json.num(m.get("weight"), 0);
        int score = matches.isEmpty() ? 0 : Math.max(0, Math.min(100, raw - penalty));

        // 유형: 가장 높은 점수 순(같으면 먼저 나온 순)
        Map<String, Integer> catMax = new LinkedHashMap<>();
        for (Map<String, Object> m : matches) {
            String c = (String) m.get("category");
            catMax.merge(c, Json.num(m.get("weight"), 0), Math::max);
        }
        List<String> cats = new ArrayList<>(catMax.keySet());
        cats.sort((a, b) -> catMax.get(b) - catMax.get(a));
        List<String> legal = new ArrayList<>();
        for (String c : cats) if (categories.containsKey(c)) legal.add(Json.str(Json.map(categories.get(c)).get("legal_basis"), ""));

        Object[] si = saleIntent(title + " " + description, platform, title);
        // 블로그·카페 등에서 작성자·블로그·카페 이름 자체에 어구 명칭이 있으면 제외
        // (쇼핑·거래 플랫폼은 상점 이름만 빼고 상품명으로 판단)
        boolean shop = platform != null && Json.strings(Json.map(saleCfg.get("platform_bonus")).get("platforms")).contains(platform);
        List<String> nameHit = Json.bool(nameCfg.get("exclude_if_name_has_gear_term"), true) && !shop ? nameHasGear(seller) : new ArrayList<>();
        String nlWhy = nonListing(title, url);
        if (!nlWhy.isEmpty()) {
            si[0] = "비판매";
            @SuppressWarnings("unchecked") List<String> ev = new ArrayList<>((List<String>) si[2]);
            ev.add("판매글 하나가 아닌 페이지: " + nlWhy);
            si[2] = ev;
        }
        if (!nameHit.isEmpty()) {
            si[0] = "비판매";
            @SuppressWarnings("unchecked") List<String> ev = new ArrayList<>((List<String>) si[2]);
            ev.add("판매자·작성자 이름('" + Text.clean(seller) + "')에 어구 명칭(" + String.join(", ", nameHit.subList(0, Math.min(2, nameHit.size()))) + ")이 들어 있어 제외");
            si[2] = ev;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sale", si[0]);
        out.put("sale_score", si[1]);
        out.put("sale_evidence", si[2]);
        out.put("seller_removed", sellerRemoved);
        out.put("score", score);
        out.put("level", levelOf(score));
        out.put("categories", cats);
        out.put("matches", matches);
        out.put("exclusions", excluded);
        out.put("legal_basis", legal);
        return out;
    }

    private static int maxGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        int mx = -1;
        while (m.find()) mx = Math.max(mx, Integer.parseInt(m.group(1)));
        return mx;
    }

    private static Map<String, Object> match(String id, String name, String cat, int w, List<String> ev) {
        return Json.of("rule", id, "name", name, "category", cat, "weight", w, "evidence", new ArrayList<>(ev));
    }
}
