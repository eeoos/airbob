package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.io.IOException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.CorsFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

@DisplayName("일반 API CORS 설정 테스트")
class WebMvcConfigurationCorsTest {

	private final CorsFilter corsFilter = WebMvcConfiguration.corsFilter().getFilter();

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"http://localhost:3000", "http://127.0.0.1:3000", "https://www.airbob.cloud"})
	@DisplayName("로컬과 운영 프런트엔드 origin에 자격 증명을 포함한 요청을 허용한다")
	void allowsCredentialedRequestsFromFrontendOrigins(String allowedOrigin) throws ServletException, IOException {
		MockHttpServletRequest request = request("GET", "/api/v1/accommodations");
		request.addHeader(HttpHeaders.ORIGIN, allowedOrigin);
		MockHttpServletResponse response = new MockHttpServletResponse();
		FilterChain chain = mock(FilterChain.class);

		corsFilter.doFilter(request, response, chain);

		then(chain).should().doFilter(request, response);
		assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo(allowedOrigin);
		assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).isEqualTo("true");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"https://airbob-front-git-main.vercel.app", "https://attacker.vercel.app"})
	@DisplayName("누구나 배포할 수 있는 vercel.app origin의 요청은 CORS로 거절하고 허용 헤더를 주지 않는다")
	void rejectsRequestsFromVercelOrigins(String origin) throws ServletException, IOException {
		MockHttpServletRequest request = request("GET", "/api/v1/accommodations");
		request.addHeader(HttpHeaders.ORIGIN, origin);
		MockHttpServletResponse response = new MockHttpServletResponse();
		FilterChain chain = mock(FilterChain.class);

		corsFilter.doFilter(request, response, chain);

		then(chain).shouldHaveNoInteractions();
		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"GET", "HEAD"})
	@DisplayName("운영 프런트엔드 origin의 공개 조회 사전 요청에 GET과 HEAD를 허용한다")
	void allowsPreflightForPublicReadMethods(String method) throws ServletException, IOException {
		MockHttpServletRequest request = request("OPTIONS", "/api/v1/common-codes/AMENITY");
		request.addHeader(HttpHeaders.ORIGIN, "https://www.airbob.cloud");
		request.addHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method);
		MockHttpServletResponse response = new MockHttpServletResponse();
		FilterChain chain = mock(FilterChain.class);

		corsFilter.doFilter(request, response, chain);

		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS)).contains(method);
	}

	private MockHttpServletRequest request(String method, String path) {
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setRequestURI(path);
		return request;
	}
}
