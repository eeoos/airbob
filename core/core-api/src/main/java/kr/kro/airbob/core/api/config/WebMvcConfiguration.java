package kr.kro.airbob.core.api.config;

import java.util.List;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.MediaType;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.multipart.MultipartResolver;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.ContentNegotiationConfigurer;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpServletRequest;
import kr.kro.airbob.core.api.input.InputGateInterceptor;
import kr.kro.airbob.core.api.security.AdminAuthFilter;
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
	private final InputGateInterceptor inputGateInterceptor;
	private final QueryCountInterceptor queryCountInterceptor;

	@Override
	public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
		resolvers.addAll(cursorParamArgumentResolvers);
		resolvers.add(currentMemberIdArgumentResolver);
	}

	// Accept 헤더를 보지 않고 응답은 늘 JSON
	// 핸들러가 변경을 반영한 뒤 응답을 쓰는 단계에서 406, 오류 응답이면 500이 나던 경로 차단
	// 정적 리소스(/docs/index.html)는 파일 확장자로 형식을 정해 영향 없음
	@Override
	public void configureContentNegotiation(ContentNegotiationConfigurer configurer) {
		configurer.ignoreAcceptHeader(true).defaultContentType(MediaType.APPLICATION_JSON);
	}

	// 입력 관문(405·경로·쿼리 원문 검사)은 /api/v1 핸들러의 인자 해석 전에 먼저
	// 요청별 쿼리 수 측정(actuator·문서·정적 리소스 제외)
	// 관리자 인가는 핸들러 조회 전에 돌도록 AdminAuthFilter(필터)가 담당
	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(inputGateInterceptor).addPathPatterns("/api/v1/**");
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
	}

	// DispatcherServlet이 핸들러를 정하기 전에 multipart 요청을 감싸지 않게 함
	// 감싼 요청은 파일을 받지 않는 핸들러의 인자 해석(@RequestParam의 파일 조회)에서도 파트를 해석해 boundary 없는 빈 본문이 400을 냄
	// 파트는 파일을 받는 핸들러의 입력 관문 파트 검사와 파일 인자 해석(MultipartResolutionDelegate)에서만 읽음
	// 크기 한도는 서블릿 multipart 설정(spring.servlet.multipart)이 그대로 적용, 임시 파일은 Tomcat이 요청 끝에 지움
	@Bean(DispatcherServlet.MULTIPART_RESOLVER_BEAN_NAME)
	public static MultipartResolver multipartResolver() {
		return new StandardServletMultipartResolver() {

			@Override
			public boolean isMultipart(HttpServletRequest request) {
				return false;
			}
		};
	}

	// 필터 등록 빈은 내장 Tomcat 시작 때 먼저 만들어짐
	// 인스턴스 메서드면 이 설정의 생성자 의존(쿼리 수 인터셉터 등)까지 그때 만들어
	// Spring Boot 4에서는 그 시점에 JPA 쪽 빈(EntityManager)을 찾지 못해 시작 실패할 수 있음, 그래서 static
	@Bean
	public static FilterRegistrationBean<SessionAuthFilter> sessionFilter(SessionAuthFilter sessionAuthFilter) {
		log.info("sessionFilter");
		FilterRegistrationBean<SessionAuthFilter> bean = new FilterRegistrationBean<>(sessionAuthFilter);

		bean.addUrlPatterns("/api/v1/*");

		bean.setOrder(1);
		return bean;
	}

	// 관리자 인가는 세션 필터(1)가 UserContext를 채운 뒤, 핸들러 조회 전
	@Bean
	public static FilterRegistrationBean<AdminAuthFilter> adminFilter(AdminAuthFilter adminAuthFilter) {
		FilterRegistrationBean<AdminAuthFilter> bean = new FilterRegistrationBean<>(adminAuthFilter);
		bean.addUrlPatterns("/api/v1/admin/*");
		bean.setOrder(2);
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

		// 허용할 HTTP 메서드(공개 GET 경로의 HEAD 포함)
		config.setAllowedMethods(List.of("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));

		// 허용할 헤더
		config.setAllowedHeaders(List.of("*"));
		config.setExposedHeaders(List.of("Location", "Retry-After"));

		// 브라우저가 preflight 결과를 캐싱할 시간 (1시간)
		config.setMaxAge(3600L);

		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", config);

		FilterRegistrationBean<CorsFilter> bean = new FilterRegistrationBean<>(new CorsFilter(source));

		// 인증 필터보다 먼저 실행되어 CORS 헤더를 발급
		// 요청 인코딩을 UTF-8로 고정하는 Boot 문자 인코딩 필터(HIGHEST_PRECEDENCE) 다음, 경로 해석이 요청 인코딩을 씀
		bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);

		return bean;
	}
}
