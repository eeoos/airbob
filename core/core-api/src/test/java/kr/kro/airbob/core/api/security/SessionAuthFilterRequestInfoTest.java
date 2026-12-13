package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Clock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("세션 인증 필터의 요청 로그 테스트")
class SessionAuthFilterRequestInfoTest {

	private static final String PAYMENT_KEY = "tk_x2_secret_payment_key";
	private static final String REMOTE_ADDRESS = "192.0.2.10";

	private final FilterChain chain = (request, response) -> {};
	private SessionAuthFilter filter;
	private Logger filterLogger;
	private ListAppender<ILoggingEvent> logs;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setUp() {
		RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
		ValueOperations<String, Object> values = mock(ValueOperations.class);
		given(redisTemplate.opsForValue()).willReturn(values);
		given(values.get("SESSION:valid-session")).willReturn(10L);
		given(redisTemplate.hasKey("MEMBER_SESSION_ACTIVE:10")).willReturn(true);
		filter = new SessionAuthFilter(
			new SessionAuthenticationService(
				new SessionReader(new SessionRedisRepository(redisTemplate, Clock.systemUTC()))),
			JsonMapper.builderWithJackson2Defaults().build());
		filterLogger = (Logger)LoggerFactory.getLogger(SessionAuthFilter.class);
		logs = new ListAppender<>();
		logs.start();
		filterLogger.addAppender(logs);
	}

	@AfterEach
	void stopCapturingLogs() {
		filterLogger.detachAppender(logs);
	}

	@Test
	@DisplayName("결제 키 조회 경로는 인증된 요청과 401 거절 모두 결제 키를 가린 경로로 로그에 남긴다")
	void masksPaymentKeyInRequestLogs() throws Exception {
		filter.doFilter(authenticated("GET", "/api/v1/payments/" + PAYMENT_KEY), new MockHttpServletResponse(), chain);
		MockHttpServletResponse anonymousResponse = new MockHttpServletResponse();
		filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/payments/" + PAYMENT_KEY), anonymousResponse,
			chain);

		assertThat(anonymousResponse.getStatus()).isEqualTo(401);
		assertThat(logs.list).hasSize(2).allSatisfy(event -> assertThat(event.getFormattedMessage())
			.contains("GET /api/v1/payments/{paymentKey}")
			.doesNotContain(PAYMENT_KEY));
	}

	@Test
	@DisplayName("결제 확인과 주문 ID 조회 같은 고정 경로는 가리지 않고 그대로 로그에 남긴다")
	void keepsFixedPaymentPathsInRequestLogs() throws Exception {
		filter.doFilter(authenticated("POST", "/api/v1/payments/confirm"), new MockHttpServletResponse(), chain);
		filter.doFilter(authenticated("GET", "/api/v1/payments/orders/order-uid"), new MockHttpServletResponse(),
			chain);

		assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).satisfiesExactly(
			message -> assertThat(message).endsWith("POST /api/v1/payments/confirm"),
			message -> assertThat(message).endsWith("GET /api/v1/payments/orders/order-uid"));
	}

	private static MockHttpServletRequest authenticated(String method, String path) {
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setRemoteAddr(REMOTE_ADDRESS);
		request.setCookies(new Cookie("SESSION_ID", "valid-session"));
		return request;
	}
}
