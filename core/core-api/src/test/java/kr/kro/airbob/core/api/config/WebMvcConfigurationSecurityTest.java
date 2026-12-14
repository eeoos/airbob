package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;

import kr.kro.airbob.core.api.input.InputGateInterceptor;
import kr.kro.airbob.core.api.security.AdminAuthFilter;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.support.cursor.resolver.CursorParamArgumentResolver;
import kr.kro.airbob.core.support.monitoring.QueryCountInterceptor;

@DisplayName("MVC 인증 및 인가 설정 테스트")
class WebMvcConfigurationSecurityTest {

	@Test
	@DisplayName("현재 회원 ID argument resolver를 MVC에 등록한다")
	void registersCurrentMemberIdArgumentResolver() {
		CurrentMemberIdArgumentResolver currentMemberIdArgumentResolver = mock(CurrentMemberIdArgumentResolver.class);
		WebMvcConfiguration config = new WebMvcConfiguration(
			currentMemberIdArgumentResolver,
			List.of(mock(CursorParamArgumentResolver.class)),
			mock(InputGateInterceptor.class),
			mock(QueryCountInterceptor.class));
		List<HandlerMethodArgumentResolver> resolvers = new ArrayList<>();

		config.addArgumentResolvers(resolvers);

		assertThat(resolvers).contains(currentMemberIdArgumentResolver);
	}

	@Test
	@DisplayName("관리자 API에 세션 인증 필터 다음으로 ADMIN 인가 필터를 적용한다")
	void adminPathIsProtected() {
		var sessionFilter = WebMvcConfiguration.sessionFilter(mock(SessionAuthFilter.class));
		var adminFilter = WebMvcConfiguration.adminFilter(mock(AdminAuthFilter.class));

		assertThat(sessionFilter.getUrlPatterns()).contains("/api/v1/*");
		assertThat(adminFilter.getUrlPatterns()).containsExactly("/api/v1/admin/*");
		assertThat(adminFilter.getOrder()).isGreaterThan(sessionFilter.getOrder());
	}
}
