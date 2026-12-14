package kr.kro.airbob.core.api.controller;

import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.data.autoconfigure.web.DataWebAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.RequestBodyJsonConfiguration;
import kr.kro.airbob.core.api.config.WebMvcConfiguration;
import kr.kro.airbob.core.api.input.ApiRouteCatalog;
import kr.kro.airbob.core.api.input.InputGateInterceptor;
import kr.kro.airbob.core.api.security.AdminAuthFilter;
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
 * {@code @RestController}와 웹 계층(직렬화, 예외 처리, 세션 필터, 관리자 필터, 인자 리졸버)만 기동
 * DB·Redis·Kafka·Elasticsearch는 제외, 서비스는 {@link MockedServices}의 목
 * 앱 전체를 띄우는 테스트의 컴포넌트 스캔에 잡히지 않도록 {@code @TestComponent}, 문서 테스트는 {@code classes}로 명시해 로드
 */
@TestComponent
@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackages = "kr.kro.airbob.core.api.controller.v1", useDefaultFilters = false, includeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = RestController.class), excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*\\$.*"))
@ImportAutoConfiguration({PropertyPlaceholderAutoConfiguration.class, WebMvcAutoConfiguration.class,
	JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, ValidationAutoConfiguration.class,
	DataWebAutoConfiguration.class})
@Import({WebMvcConfiguration.class, RequestBodyJsonConfiguration.class, ApiControllerAdvice.class,
	ApiRouteCatalog.class, InputGateInterceptor.class, SessionAuthFilter.class,
	SessionAuthenticationService.class, SessionReader.class, SessionRedisRepository.class, ClockConfiguration.class,
	AdminAuthFilter.class, QueryCountInterceptor.class, CurrentMemberIdArgumentResolver.class, CursorDecoder.class,
	CursorParamArgumentResolver.class, CouponCampaignCursorParamArgumentResolver.class,
	ReviewCursorParamArgumentResolver.class})
public class ControllerTestApplication {}
