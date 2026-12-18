package kr.kro.airbob.core.api.security;

import org.springframework.http.ResponseCookie;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import kr.kro.airbob.core.domain.auth.SessionLifetime;

/**
 * 로그인 세션 ID를 담는 HttpOnly·Secure·SameSite=Lax 쿠키
 * 이름과 속성은 이 클래스에서만 정함
 * SameSite는 브라우저 기본값에 기대지 않고 명시, 다른 사이트의 fetch·XHR·폼 POST에는 쿠키를 싣지 않음
 * 다른 사이트의 링크로 이동하는 최상위 GET에는 실림
 * Set-Cookie 값을 직접 만들어 운영 응답(Tomcat)과 REST Docs 예시(MockMvc)에 같은 속성
 */
public final class SessionCookie {

	public static final String NAME = "SESSION_ID";

	// 서버 세션의 절대 수명(12시간), 유휴 수명(1시간)은 서버가 요청마다 판단
	// 유휴 수명으로 맞추면 계속 쓰는 중에도 브라우저가 1시간 뒤 쿠키를 버림
	private static final long MAX_AGE_SECONDS = SessionLifetime.ABSOLUTE_TIMEOUT.toSeconds();

	private SessionCookie() {}

	public static ResponseCookie create(String sessionId) {
		return builder(sessionId).maxAge(MAX_AGE_SECONDS).build();
	}

	/** 브라우저의 세션 쿠키를 바로 지우는 쿠키(Max-Age=0), 경로와 속성은 발급 때와 같음 */
	public static ResponseCookie createExpired() {
		return builder("").maxAge(0).build();
	}

	/** 요청의 세션 ID, 쿠키가 없으면 null */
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

	private static ResponseCookie.ResponseCookieBuilder builder(String value) {
		return ResponseCookie.from(NAME, value)
			.httpOnly(true)
			.secure(true)
			.sameSite("Lax")
			.path("/");
	}
}
