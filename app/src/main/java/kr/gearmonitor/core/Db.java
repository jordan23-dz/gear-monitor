package kr.gearmonitor.core;

import java.util.List;
import java.util.Map;

/**
 * 데이터베이스 접근 창구. 앱에서는 안드로이드 SQLite(AndroidDb), 개발 검증 때는 다른 구현을 씁니다.
 * 주의: 안드로이드 rawQuery는 조회 인자를 모두 문자열로 넘기므로, 조회문의 LIMIT·OFFSET 숫자는 SQL에 직접 넣습니다.
 */
public interface Db {
    /** INSERT/UPDATE/DELETE/CREATE 실행 (인자에 null 가능) */
    void exec(String sql, Object... args);

    /** INSERT 실행 후 새 행 번호 */
    long insert(String sql, Object... args);

    /** SELECT 결과: 열 이름 → 값(Long, Double, String, null) */
    List<Map<String, Object>> query(String sql, Object... args);

    void begin();

    void commit();
}
