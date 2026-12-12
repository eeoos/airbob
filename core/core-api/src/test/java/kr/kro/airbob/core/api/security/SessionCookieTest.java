package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.tomcat.util.http.Rfc6265CookieProcessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("세션 쿠키 속성")
class SessionCookieTest {

	@Test
	@DisplayName("Tomcat이 쓰는 Set-Cookie 헤더에 HttpOnly·Secure·SameSite=Lax·Path=/·Max-Age=3600이 있다")
	void rendersHttpOnlySecureLaxCookie() {
		String header = new Rfc6265CookieProcessor()
			.generateHeader(SessionCookie.create("session-value"), new MockHttpServletRequest());

		assertThat(header).startsWith("SESSION_ID=session-value")
			.contains("; HttpOnly", "; Secure", "; SameSite=Lax", "; Path=/", "; Max-Age=3600");
	}
}
