package kr.kro.airbob.core.api.security;

import java.util.regex.Pattern;

import org.springframework.web.util.UrlPathHelper;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 로그에 남길 요청 경로의 결제 키 가림
 * 결제 키 조회 경로(/api/v1/payments/{paymentKey})의 키 조각만 {paymentKey}로 바꿈, 고정 경로 confirm·orders는 그대로
 * MVC 경로 매칭과 같게 퍼센트 디코딩과 세미콜론 매개변수 제거 뒤 판정해, 표기를 바꾼 같은 경로도 가림
 */
public final class PaymentKeyLogMasking {

	// 예외의 자원 경로처럼 앞의 /가 없는 경로도 판정
	private static final Pattern PAYMENT_KEY_PATH = Pattern.compile(
		"^(/?api/v1/payments/)(?!(?:confirm|orders)(?:/|$))[^/]+");

	private PaymentKeyLogMasking() {}

	public static String maskRequestPath(HttpServletRequest request) {
		return maskPath(UrlPathHelper.defaultInstance.getPathWithinApplication(request));
	}

	public static String maskPath(String path) {
		if (path == null) {
			return null;
		}
		return PAYMENT_KEY_PATH.matcher(path).replaceFirst("$1{paymentKey}");
	}
}
