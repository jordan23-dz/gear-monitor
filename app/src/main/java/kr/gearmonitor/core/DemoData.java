package kr.gearmonitor.core;

import java.util.Map;
import java.util.Random;

/** 체험용 가상 데이터(상품명·판매자·주소는 모두 지어낸 예시) — 설정 화면의 '샘플 데이터 넣기' */
public final class DemoData {
    private DemoData() {}

    private static final Object[][] DEMO = {
            {"스마트스토어", "해루질 빠라뽕 스텐 개불펌프 대형 쏙 맛조개 채취기", 23900, "바다장비몰"},
            {"스마트스토어", "빠 라 뽕 갯벌 펌프 개불잡이 (특대)", 19800, "갯벌왕"},
            {"쿠팡", "스테인리스 조개펌프 갯벌 펌프 해루질 필수템", 17500, "로켓해양"},
            {"11번가", "손형망틀 조개 채취 형망틀 해루질용", 45000, "어촌상회"},
            {"G마켓", "고무 작살총 수중총 스피어건 110cm 스쿠버", 89000, "다이브존"},
            {"알리익스프레스", "Fish Shocker High Voltage Inverter Electrofishing Machine 12V", 68000, "Global Fishing Store"},
            {"테무", "Stainless clam pump yabby pump bait pump beach", 9900, "Temu seller"},
            {"테무", "Trammel net 3 layers fishing net 30m mesh 1cm", 15900, "Temu seller"},
            {"당근", "전기 고기잡이 배터리 충격기 팝니다 (민물 천렵용)", 150000, "강변사람"},
            {"번개장터", "인버터 승압기 장어잡이 세트 배터리포함", 230000, "장어킹"},
            {"네이버카페", "[판매] 삼중망 자망 그물 50미터 2틀 처분합니다", 80000, "중고나라"},
            {"다음카페", "실뱀장어 그물 치어망 일괄 판매", 120000, "OO낚시카페"},
            {"카카오", "접이식 통발 100개 세트 꽃게 장어 통발", 99000, "통발도매"},
            {"쿠팡", "3중그물 삼중자망 그물 망목 15mm 40m", 41000, "그물마트"},
            {"11번가", "삼지촉 작살 해루질 문어 낙지", 15000, "해루질샵"},
            {"롯데ON", "자망 그물 유자망 30m 꽃게용", 55000, "그물마트"},
            {"밴드", "[판매] 고기잡이 폭약 팝니다", null, "OO천렵밴드"},
            {"쿠팡", "지네통발 10m 접이식 새우 장어 통발", 18900, "어구마트"},
            {"알리익스프레스", "Foldable fishing net trap 20 holes shrimp cage centipede net", 7900, "Net Factory"},
            {"번개장터", "연결통발 20칸 2개 팝니다", 30000, "바다삼촌"},
            {"SSG", "낚시 갸프 알루미늄 신축형 2m", 28000, "피싱몰"},
    };

    public static int load(Engine e) {
        Random rnd = new Random(7);
        int n = 0;
        String[] plan = {"차단완료", "차단완료", "차단요청", "검토중", "검토중", "오탐"};
        e.store.begin();
        try {
            for (int i = 0; i < DEMO.length; i++) {
                Object[] d = DEMO[i];
                Map<String, Object> item = Json.of("platform", d[0], "source_key", "demo:" + i, "url", "https://sample.invalid/" + d[0] + "/" + (1000 + i),
                        "title", d[1], "price", d[2], "seller", d[3], "description", null, "query", "샘플", "raw", Json.of("sample", true));
                Object[] r = e.process(item, false);
                if (r[0] != null) {
                    n++;
                    if (rnd.nextInt(3) == 0 && n <= plan.length * 3) e.store.setStatus((Long) r[0], plan[rnd.nextInt(plan.length)], "샘플담당자", "체험용 처리 기록");
                }
            }
        } finally {
            e.store.commit();
        }
        return n;
    }
}
