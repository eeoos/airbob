package kr.kro.airbob.core.api.security;

import org.springframework.http.ResponseCookie;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 로그인 세션 ID를 담는 HttpOnly·Secure·SameSite=Lax 쿠키
 * 이름과 속성은 이 클래스에서만 정함
 * SameSite는 브라우저 기본값에 기대지 않고 명시, 다른 사이트의 fetch·XHR·폼 POST에는 쿠키를 싣지 않음
 * 다른 사이트의 링크로 이동하는 최상위 GET에는 실림
 * Set-Cookie 값을 직접 만들어 운영 응답(Tomcat)과 REST Docs 예시(MockMvc)에 같은 속성
 */
public final class SessionCookie {

	public static final String NAME = "SESSION_ID";

	// 서버의 세션 TTL(1시간)과 같다.
	private static final int MAX_AGE_SECONDS = 3600;

	private SessionCookie() {}

	public static ResponseCookie create(String sessionId) {
		return ResponseCookie.from(NAME, sessionId)
			.httpOnly(true)
			.secure(true)
			.sameSite("Lax")
			.path("/")
			.maxAge(MAX_AGE_SECONDS)
			.build();
	}

	/** 요청의 세션 ID. 쿠키가 없으면 null이다. */
	public static String read(HttpServletRequest request) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			return null;
		}
		for (Cookie cookie : cookies) {
			if (NAME.equals(cookie.getName())) {
				return cookie.getValue();
			}
		}
		return null;
	}
}
