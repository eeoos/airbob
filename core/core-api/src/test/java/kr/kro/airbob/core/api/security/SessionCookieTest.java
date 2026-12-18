package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("세션 쿠키 속성")
class SessionCookieTest {

	@Test
	@DisplayName("Set-Cookie 값에 HttpOnly·Secure·SameSite=Lax·Path=/와 세션 절대 수명인 Max-Age=43200(12시간)이 있다")
	void rendersHttpOnlySecureLaxCookie() {
		String header = SessionCookie.create("session-value").toString();

		assertThat(header).startsWith("SESSION_ID=session-value")
			.contains("; HttpOnly", "; Secure", "; SameSite=Lax", "; Path=/", "; Max-Age=43200");
	}

	@Test
	@DisplayName("만료 쿠키는 빈 값과 Max-Age=0에 발급 때와 같은 경로·속성이라 브라우저의 세션 쿠키를 바로 지운다")
	void rendersExpiredCookieWithSameAttributes() {
		String header = SessionCookie.createExpired().toString();

		assertThat(header).startsWith("SESSION_ID=;")
			.contains("; HttpOnly", "; Secure", "; SameSite=Lax", "; Path=/", "; Max-Age=0");
	}
}
