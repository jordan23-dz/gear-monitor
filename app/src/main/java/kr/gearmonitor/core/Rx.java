package kr.gearmonitor.core;

import java.util.regex.Pattern;

/**
 * 정규식 옵션 도우미.
 * PC(자바)에서는 공백·숫자를 유니코드 기준으로 보려면 UNICODE_CHARACTER_CLASS 옵션이 필요하지만,
 * 안드로이드는 이 옵션을 지원하지 않고(넣으면 오류) 원래부터 유니코드 기준으로 동작합니다.
 * 그래서 지원될 때만 켭니다.
 */
public final class Rx {
    private Rx() {}

    public static final int UNICODE = detect();
    /** 파이썬 re.I 와 같게: 대소문자 무시(유니코드 포함) */
    public static final int I = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static int detect() {
        try {
            Pattern.compile("\\s", Pattern.UNICODE_CHARACTER_CLASS);
            return Pattern.UNICODE_CHARACTER_CLASS;
        } catch (RuntimeException e) {  // 안드로이드: IllegalArgumentException("Unsupported flags")
            return 0;
        }
    }
}
