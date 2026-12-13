package kr.kro.airbob.core.api.security;

import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.web.util.UrlPathHelper;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 로그에 남길 요청 경로의 결제 키 가림
 * 표기를 바꾼 같은 경로를 정규식으로 쫓지 않고, 의심스러운 경로는 통째로 가림
 * - 원래 URI가 인코딩·세미콜론 없는 표준 표기일 때만 결제 경로를 판정: 고정 경로 confirm·orders는 그대로, 결제 키 조회는 키 조각만 {paymentKey}
 * - 그 밖에 디코딩한 경로에 payments(대소문자 무관)나 세미콜론이 있으면 경로 전체를 /{masked}로 가림
 * - 결제 키를 경로에 두는 자원은 /payments/뿐이라 결제 작업·결제 시도 경로(payment-operations, payment-attempts)는 대상 아님
 * - 로그 한 건이 한 줄을 유지하도록 제어 문자와 유니코드 줄·문단 구분자는 유니코드 이스케이프(백슬래시와 u, 16진수 네 자리)로 변환
 */
public final class PaymentKeyLogMasking {

	private static final String MASKED_PATH = "/{masked}";
	private static final Pattern FIXED_PAYMENT_PATH = Pattern.compile("^/api/v1/payments/(?:confirm|orders/[^/]+)$");
	private static final Pattern PAYMENT_KEY_PATH = Pattern.compile("^(/api/v1/payments/)[^/]+(/?)$");
	private static final int LINE_SEPARATOR = 0x2028;
	private static final int PARAGRAPH_SEPARATOR = 0x2029;

	private PaymentKeyLogMasking() {}

	public static String maskRequestPath(HttpServletRequest request) {
		String rawUri = request.getRequestURI();
		String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
		return escapeLineBreakingCharacters(mask(rawUri, path));
	}

	private static String mask(String rawUri, String path) {
		boolean canonical = rawUri.indexOf('%') < 0 && rawUri.indexOf(';') < 0;
		if (canonical && FIXED_PAYMENT_PATH.matcher(path).matches()) {
			return path;
		}
		if (canonical && PAYMENT_KEY_PATH.matcher(path).matches()) {
			return PAYMENT_KEY_PATH.matcher(path).replaceFirst("$1{paymentKey}$2");
		}
		if (path.toLowerCase(Locale.ROOT).contains("payments") || path.indexOf(';') >= 0
			|| rawUri.indexOf(';') >= 0) {
			return MASKED_PATH;
		}
		return path;
	}

	private static String escapeLineBreakingCharacters(String value) {
		StringBuilder escaped = new StringBuilder(value.length());
		value.codePoints().forEach(codePoint -> {
			if (Character.isISOControl(codePoint) || codePoint == LINE_SEPARATOR || codePoint == PARAGRAPH_SEPARATOR) {
				escaped.append(String.format("\\u%04x", codePoint));
			} else {
				escaped.appendCodePoint(codePoint);
			}
		});
		return escaped.toString();
	}
}
