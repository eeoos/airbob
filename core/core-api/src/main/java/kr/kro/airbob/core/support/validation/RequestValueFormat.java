package kr.kro.airbob.core.support.validation;

import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/**
 * 경로·쿼리·헤더 원문 값의 형식 규칙
 * 스프링 변환기가 받아 주는 느슨한 표기(공백, 16진, + 부호, 전각·아랍 숫자, 짧은 UUID)를 변환 전에 거절하려는 것
 * 경로·쿼리 원문은 퍼센트 인코딩을 푼 값, 헤더는 받은 값 그대로, 규칙은 스프링과 무관한 순수 함수
 */
public final class RequestValueFormat {

	// 앞에 -가 하나 붙을 수 있는 ASCII 10진 숫자(앞자리 0 허용)
	private static final Pattern DECIMAL_INTEGER = Pattern.compile("-?[0-9]+");
	// 8-4-4-4-12 꼴 36자, 대소문자 무관
	private static final Pattern UUID_TEXT = Pattern.compile(
		"[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}");
	// 공통 코드 그룹·코드 식별자: 영문자로 시작, 영문·숫자·밑줄만, 50자 이하
	private static final Pattern COMMON_CODE_IDENTIFIER = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,49}");
	// 결제 키: 공백 없는 ASCII(U+0021~U+007E) 1~200자, 토스 문서가 형식 정규식 대신 권하는 검사
	private static final Pattern PAYMENT_KEY = Pattern.compile("[\\x21-\\x7E]{1,200}");
	// 예약 체크아웃 Idempotency-Key: 영문자·숫자·.·_·:·- 8~128자, 대소문자 구분
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");

	private RequestValueFormat() {}

	/**
	 * 10진 정수 원문의 64비트 값
	 * 표기가 다르거나 범위를 넘으면 빈 값
	 */
	public static OptionalLong parseLong(String value) {
		if (value == null || !DECIMAL_INTEGER.matcher(value).matches()) {
			return OptionalLong.empty();
		}
		try {
			return OptionalLong.of(Long.parseLong(value));
		} catch (NumberFormatException exception) {
			return OptionalLong.empty();
		}
	}

	/**
	 * 10진 정수 원문의 32비트 값
	 * 표기가 다르거나 범위를 넘으면 빈 값
	 */
	public static OptionalInt parseInt(String value) {
		if (value == null || !DECIMAL_INTEGER.matcher(value).matches()) {
			return OptionalInt.empty();
		}
		try {
			return OptionalInt.of(Integer.parseInt(value));
		} catch (NumberFormatException exception) {
			return OptionalInt.empty();
		}
	}

	public static boolean isUuid(String value) {
		return value != null && UUID_TEXT.matcher(value).matches();
	}

	public static boolean isCommonCodeIdentifier(String value) {
		return value != null && COMMON_CODE_IDENTIFIER.matcher(value).matches();
	}

	public static boolean isPaymentKey(String value) {
		return value != null && PAYMENT_KEY.matcher(value).matches();
	}

	public static boolean isIdempotencyKey(String value) {
		return value != null && IDEMPOTENCY_KEY.matcher(value).matches();
	}
}
