package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("세션 쿠키 속성")
class SessionCookieTest {

	@Test
	@DisplayName("Set-Cookie 값에 HttpOnly·Secure·SameSite=Lax·Path=/·Max-Age=3600이 있다")
	void rendersHttpOnlySecureLaxCookie() {
		String header = SessionCookie.create("session-value").toString();

		assertThat(header).startsWith("SESSION_ID=session-value")
			.contains("; HttpOnly", "; Secure", "; SameSite=Lax", "; Path=/", "; Max-Age=3600");
	}
}
