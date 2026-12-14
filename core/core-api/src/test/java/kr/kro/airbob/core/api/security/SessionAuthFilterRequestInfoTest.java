package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import kr.kro.airbob.core.api.input.ApiRouteCatalog;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("세션 인증 필터의 이력 요청 정보와 요청 로그 테스트")
class SessionAuthFilterRequestInfoTest {

	private static final String PAYMENT_KEY = "tk_x2_secret_payment_key";
	private static final String REMOTE_ADDRESS = "192.0.2.10";

	private final AtomicReference<UserInfo> userInfo = new AtomicReference<>();
	private final FilterChain chain = (request, response) -> userInfo.set(UserContext.get());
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
			ApiRouteCatalog.from(Map.of()),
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

	@ParameterizedTest
	@ValueSource(strings = {"/api/v1/%70ayments/", "/api/v1/payments;v=1/", "/api;a=b/v1/payments/",
		"/api/v1/payments%3Bv=1/", "/api/v1/PAYMENTS/", "/api/v1/payments/x/"})
	@DisplayName("표준 표기가 아닌 결제 경로는 키 위치를 판정하지 않고 경로 전체를 가려 로그에 남긴다")
	void masksWholePathOfNonCanonicalPaymentPaths(String prefix) throws Exception {
		filter.doFilter(authenticated("GET", prefix + PAYMENT_KEY + "/"), new MockHttpServletResponse(), chain);

		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.asString()
			.endsWith("GET /{masked}")
			.doesNotContain(PAYMENT_KEY);
	}

	@ParameterizedTest
	@ValueSource(strings = {"/api/v1/payment-operations/11111111-1111-4111-8111-111111111111",
		"/api/v1/admin/payment-operations/manual-review",
		"/api/v1/reservations/22222222-2222-4222-8222-222222222222/payment-attempts"})
	@DisplayName("결제 키를 경로에 두지 않는 결제 작업·결제 시도 경로는 가리지 않고 그대로 로그에 남긴다")
	void keepsPaymentOperationAndAttemptPathsInRequestLogs(String path) throws Exception {
		filter.doFilter(authenticated("GET", path), new MockHttpServletResponse(), chain);

		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.asString()
			.endsWith("GET " + path);
	}

	@Test
	@DisplayName("고정 결제 경로에 섞인 유니코드 줄 구분자도 이스케이프한다")
	void escapesLineSeparatorInFixedPaymentPath() throws Exception {
		filter.doFilter(authenticated("GET", "/api/v1/payments/orders/o-1\u2028FORGED"), new MockHttpServletResponse(),
			chain);

		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.asString()
			.endsWith("GET /api/v1/payments/orders/o-1\\u2028FORGED")
			.doesNotContainPattern("\\R");
	}

	@ParameterizedTest
	@ValueSource(strings = {"%0A", "%E2%80%A8", "%E2%80%A9"})
	@DisplayName("디코딩으로 살아난 줄바꿈과 유니코드 줄·문단 구분자는 이스케이프해 요청 로그 한 건이 한 줄을 유지한다")
	void escapesDecodedLineBreaksInRequestLogs(String lineBreak) throws Exception {
		MockHttpServletRequest request = authenticated("GET", "/api/v1/accommodations/1" + lineBreak + "FORGED-LINE");
		request.setCharacterEncoding("UTF-8");
		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.asString()
			.containsPattern("GET /api/v1/accommodations/1\\\\u(000a|2028|2029)FORGED-LINE$")
			.doesNotContainPattern("\\R");
	}

	@Test
	@DisplayName("결제 키 조회 경로 끝에 /가 붙어도 키를 가려 로그에 남긴다")
	void masksPaymentKeyWithTrailingSlash() throws Exception {
		filter.doFilter(authenticated("GET", "/api/v1/payments/" + PAYMENT_KEY + "/"), new MockHttpServletResponse(),
			chain);

		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.asString()
			.endsWith("GET /api/v1/payments/{paymentKey}/")
			.doesNotContain(PAYMENT_KEY);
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

	@Test
	@DisplayName("이력의 클라이언트 IP는 nginx가 접속 주소로 덮어쓰는 X-Real-IP에서만 읽고 X-Forwarded-For는 보지 않는다")
	void readsClientIpOnlyFromRealIpHeader() throws Exception {
		MockHttpServletRequest request = authenticated("PATCH", "/api/v1/accommodations/1");
		request.addHeader("X-Real-IP", "203.0.113.7");
		request.addHeader("X-Forwarded-For", "198.51.100.1, 203.0.113.7");

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(userInfo.get().clientIp()).isEqualTo("203.0.113.7");
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "not-an-ip", "198.51.100.1, 203.0.113.7", "2001:db8::1 ",
		"2001:db8:0:0:0:0:0:1%very-long-interface-name-0"})
	@DisplayName("X-Real-IP가 IP 하나가 아니거나 45자를 넘으면 접속 주소를 기록한다")
	void fallsBackToRemoteAddressForInvalidRealIp(String realIp) throws Exception {
		MockHttpServletRequest request = authenticated("PATCH", "/api/v1/accommodations/1");
		request.addHeader("X-Real-IP", realIp);

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(userInfo.get().clientIp()).isEqualTo(REMOTE_ADDRESS);
	}

	@Test
	@DisplayName("IPv6 주소의 X-Real-IP도 그대로 기록한다")
	void acceptsIpv6RealIp() throws Exception {
		MockHttpServletRequest request = authenticated("PATCH", "/api/v1/accommodations/1");
		request.addHeader("X-Real-IP", "2001:db8::1");

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(userInfo.get().clientIp()).isEqualTo("2001:db8::1");
	}

	@Test
	@DisplayName("X-Real-IP 없이 X-Forwarded-For가 쉼표뿐이어도 예외 없이 접속 주소를 기록한다")
	void ignoresCommaOnlyForwardedFor() throws Exception {
		MockHttpServletRequest request = authenticated("PATCH", "/api/v1/accommodations/1");
		request.addHeader("X-Forwarded-For", ",");

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(userInfo.get().clientIp()).isEqualTo(REMOTE_ADDRESS);
	}

	@ParameterizedTest
	@ValueSource(strings = {"BATCH", "PAYMENT_OPERATION", "SOURCE_SYSTEM_LONGER_THAN_THIRTY_CHARS"})
	@DisplayName("X-Source-System 헤더로 시스템 출처나 긴 값을 보내도 이력 출처는 API로 기록한다")
	void recordsApiSourceRegardlessOfHeader(String sourceSystem) throws Exception {
		MockHttpServletRequest request = authenticated("PATCH", "/api/v1/accommodations/1");
		request.addHeader("X-Source-System", sourceSystem);

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(userInfo.get().sourceSystem()).isEqualTo("API");
	}

	private static MockHttpServletRequest authenticated(String method, String path) {
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setRemoteAddr(REMOTE_ADDRESS);
		request.setCookies(new Cookie("SESSION_ID", "valid-session"));
		return request;
	}
}
