package kr.kro.airbob.core.api.controller;

import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.autoconfigure.data.web.SpringDataWebAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.WebMvcConfiguration;
import kr.kro.airbob.core.api.security.AdminAuthInterceptor;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.support.cursor.resolver.CouponCampaignCursorParamArgumentResolver;
import kr.kro.airbob.core.support.cursor.resolver.CursorParamArgumentResolver;
import kr.kro.airbob.core.support.cursor.resolver.ReviewCursorParamArgumentResolver;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.monitoring.QueryCountInterceptor;

/**
 * 컨트롤러 문서 테스트의 Spring 컨텍스트
 * {@code @RestController}와 웹 계층(직렬화, 예외 처리, 세션 필터, 관리자 인터셉터, 인자 리졸버)만 기동
 * DB·Redis·Kafka·Elasticsearch는 제외, 서비스는 {@link MockedServices}의 목
 * 앱 전체를 띄우는 테스트의 컴포넌트 스캔에 잡히지 않도록 {@code @TestComponent}, 문서 테스트는 {@code classes}로 명시해 로드
 */
@TestComponent
@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackages = "kr.kro.airbob.core.api.controller.v1", useDefaultFilters = false, includeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = RestController.class), excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*\\$.*"))
@ImportAutoConfiguration({PropertyPlaceholderAutoConfiguration.class, WebMvcAutoConfiguration.class,
	JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, ValidationAutoConfiguration.class,
	SpringDataWebAutoConfiguration.class})
@Import({WebMvcConfiguration.class, GlobalExceptionHandler.class, SessionAuthFilter.class,
	SessionAuthenticationService.class, SessionReader.class, SessionRedisRepository.class, ClockConfiguration.class,
	AdminAuthInterceptor.class, QueryCountInterceptor.class, CurrentMemberIdArgumentResolver.class, CursorDecoder.class,
	CursorParamArgumentResolver.class, CouponCampaignCursorParamArgumentResolver.class,
	ReviewCursorParamArgumentResolver.class})
public class ControllerTestApplication {}
