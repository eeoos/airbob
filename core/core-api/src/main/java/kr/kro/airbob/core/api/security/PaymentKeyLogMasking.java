package kr.kro.airbob.core.api.security;

import java.util.regex.Pattern;

import org.springframework.web.util.UrlPathHelper;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 로그에 남길 요청 경로의 결제 키 가림
 * 결제 키 조회 경로(/api/v1/payments/{paymentKey})의 키 조각만 {paymentKey}로 바꿈, 고정 경로 confirm·orders는 그대로
 * MVC 경로 매칭과 같게 퍼센트 디코딩과 세미콜론 매개변수 제거 뒤 판정해, 표기를 바꾼 같은 경로도 가림
 * 디코딩으로 살아난 줄바꿈 등 제어 문자는 유니코드 이스케이프(백슬래시와 u, 16진수 네 자리)로 바꿔 로그 한 건이 한 줄을 유지
 */
public final class PaymentKeyLogMasking {

	private static final Pattern PAYMENT_KEY_PATH = Pattern.compile(
		"^(/api/v1/payments/)(?!(?:confirm|orders)(?:/|$))[^/]+");

	private PaymentKeyLogMasking() {}

	public static String maskRequestPath(HttpServletRequest request) {
		return maskPath(UrlPathHelper.defaultInstance.getPathWithinApplication(request));
	}

	private static String maskPath(String path) {
		return escapeControlCharacters(PAYMENT_KEY_PATH.matcher(path).replaceFirst("$1{paymentKey}"));
	}

	private static String escapeControlCharacters(String value) {
		StringBuilder escaped = new StringBuilder(value.length());
		value.codePoints().forEach(codePoint -> {
			if (Character.isISOControl(codePoint)) {
				escaped.append(String.format("\\u%04x", codePoint));
			} else {
				escaped.appendCodePoint(codePoint);
			}
		});
		return escaped.toString();
	}
}
