package kr.kro.airbob.core.api.config;

import java.util.List;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import kr.kro.airbob.core.api.security.AdminAuthInterceptor;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.support.cursor.resolver.AbstractCursorParamArgumentResolver;
import kr.kro.airbob.core.support.monitoring.QueryCountInterceptor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Configuration
@Slf4j
@RequiredArgsConstructor
public class WebMvcConfiguration implements WebMvcConfigurer {

	private final CurrentMemberIdArgumentResolver currentMemberIdArgumentResolver;
	private final List<AbstractCursorParamArgumentResolver<?, ?>> cursorParamArgumentResolvers;
	private final AdminAuthInterceptor adminAuthInterceptor;
	private final QueryCountInterceptor queryCountInterceptor;

	@Override
	public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
		resolvers.addAll(cursorParamArgumentResolvers);
		resolvers.add(currentMemberIdArgumentResolver);
	}

	// 관리자 전용 경로 인가 가드 (인증은 SessionAuthFilter 가 선행)
	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(queryCountInterceptor)
			.addPathPatterns("/**")
			.excludePathPatterns(
				"/actuator/**",
				"/docs/**",
				"/error",
				"/favicon.ico",
				"/static/**",
				"/css/**",
				"/js/**",
				"/images/**",
				"/webjars/**");

		registry.addInterceptor(adminAuthInterceptor)
			.addPathPatterns("/api/v1/admin/**");
	}

	// 필터 등록 빈은 내장 Tomcat 시작 때 먼저 만들어짐
	// 인스턴스 메서드면 이 설정의 생성자 의존(관리자 인터셉터 → 회원 서비스 → JPA 저장소)까지 그때 만들어
	// Spring Boot 4에서는 그 시점에 EntityManager 빈을 찾지 못해 시작 실패, 그래서 static
	@Bean
	public static FilterRegistrationBean<SessionAuthFilter> sessionFilter(SessionAuthFilter sessionAuthFilter) {
		log.info("sessionFilter");
		FilterRegistrationBean<SessionAuthFilter> bean = new FilterRegistrationBean<>(sessionAuthFilter);

		bean.addUrlPatterns("/api/v1/*");

		bean.setOrder(1);
		return bean;
	}

	@Bean
	public static FilterRegistrationBean<CorsFilter> corsFilter() {
		CorsConfiguration config = new CorsConfiguration();

		// 자격 증명 허용
		config.setAllowCredentials(true);

		// 허용할 도메인 명시
		// 자격 증명을 허용하므로 누구나 배포할 수 있는 출처(*.vercel.app 등)는 넣지 않음
		config.setAllowedOriginPatterns(List.of(
			"http://localhost:3000", // 로컬 개발용
			"http://127.0.0.1:3000", // 로컬 개발용(Vite가 띄우는 주소, 프록시가 Origin을 그대로 넘김)
			"https://www.airbob.cloud", // 운영 메인
			"https://airbob.cloud" // 운영 루트
		));

		// 허용할 HTTP 메서드
		config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));

		// 허용할 헤더
		config.setAllowedHeaders(List.of("*"));
		config.setExposedHeaders(List.of("Location", "Retry-After"));

		// 브라우저가 preflight 결과를 캐싱할 시간 (1시간)
		config.setMaxAge(3600L);

		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", config);

		FilterRegistrationBean<CorsFilter> bean = new FilterRegistrationBean<>(new CorsFilter(source));

		// 인증 필터보다 먼저 실행되어 CORS 헤더를 발급
		bean.setOrder(Ordered.HIGHEST_PRECEDENCE);

		return bean;
	}
}
