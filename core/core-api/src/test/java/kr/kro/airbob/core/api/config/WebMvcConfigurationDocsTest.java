package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.util.ServletRequestPathUtils;

import kr.kro.airbob.core.api.security.AdminAuthInterceptor;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.support.cursor.resolver.CursorParamArgumentResolver;
import kr.kro.airbob.core.support.monitoring.QueryCountInterceptor;

@DisplayName("API 문서 경로의 MVC 설정 테스트")
class WebMvcConfigurationDocsTest {

	@Test
	@DisplayName("bootJar에 넣은 API 문서(/docs/**)는 쿼리 수 메트릭에서 빼고 API 요청은 기록한다")
	void excludesDocsFromQueryCountMetrics() {
		QueryCountInterceptor queryCountInterceptor = mock(QueryCountInterceptor.class);
		WebMvcConfiguration config = new WebMvcConfiguration(
			mock(CurrentMemberIdArgumentResolver.class),
			List.of(mock(CursorParamArgumentResolver.class)),
			mock(SessionAuthFilter.class),
			mock(AdminAuthInterceptor.class),
			queryCountInterceptor);
		InspectableInterceptorRegistry registry = new InspectableInterceptorRegistry();

		config.addInterceptors(registry);

		MappedInterceptor queryCountMapping = registry.entries().stream()
			.filter(MappedInterceptor.class::isInstance)
			.map(MappedInterceptor.class::cast)
			.filter(mapped -> mapped.getInterceptor() == queryCountInterceptor)
			.findFirst()
			.orElseThrow();
		assertThat(queryCountMapping.matches(request("/docs/index.html"))).isFalse();
		assertThat(queryCountMapping.matches(request("/api/v1/accommodations"))).isTrue();
	}

	private static MockHttpServletRequest request(String path) {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
		ServletRequestPathUtils.parseAndCache(request);
		return request;
	}

	private static class InspectableInterceptorRegistry extends InterceptorRegistry {
		List<Object> entries() {
			return getInterceptors();
		}
	}
}
