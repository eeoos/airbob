package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.CorsFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import kr.kro.airbob.core.api.security.AdminAuthInterceptor;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.support.cursor.resolver.CursorParamArgumentResolver;
import kr.kro.airbob.core.support.monitoring.QueryCountInterceptor;

@DisplayName("일반 API CORS 설정 테스트")
class WebMvcConfigurationCorsTest {

	private final CorsFilter corsFilter = createWebMvcConfig().corsFilter().getFilter();

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"http://localhost:3000", "https://www.airbob.cloud"})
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

	private WebMvcConfiguration createWebMvcConfig() {
		return new WebMvcConfiguration(
			mock(CurrentMemberIdArgumentResolver.class),
			List.of(mock(CursorParamArgumentResolver.class)),
			mock(SessionAuthFilter.class),
			mock(AdminAuthInterceptor.class),
			mock(QueryCountInterceptor.class));
	}

	private MockHttpServletRequest request(String method, String path) {
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setRequestURI(path);
		return request;
	}
}
