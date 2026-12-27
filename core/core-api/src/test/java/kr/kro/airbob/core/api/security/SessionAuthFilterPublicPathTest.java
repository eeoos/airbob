package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("세션 인증 필터 공개 경로 테스트")
class SessionAuthFilterPublicPathTest {

	private final SessionRedisRepository sessions = mock(SessionRedisRepository.class);

	@Test
	@DisplayName("예약 쓰기 API는 익명 요청을 거절한다")
	void anonymousReservationWritesRequireAuthentication() throws Exception {
		for (RequestTarget target : new RequestTarget[] {
			new RequestTarget("POST", "/api/v1/reservation-quotes"),
			new RequestTarget("POST", "/api/v1/reservations"),
			new RequestTarget("DELETE", "/api/v1/reservations/reservation-uid/hold"),
			new RequestTarget("POST", "/api/v1/reservations/reservation-uid/payment-attempts")
		}) {
			SessionAuthFilter filter = createFilter();
			MockHttpServletRequest request = new MockHttpServletRequest(target.method(), target.path());
			MockHttpServletResponse response = new MockHttpServletResponse();
			MockFilterChain chain = new MockFilterChain();

			filter.doFilter(request, response, chain);

			assertThat(chain.getRequest()).as(target.path()).isNull();
			assertThat(response.getStatus()).as(target.path()).isEqualTo(401);
		}
	}

	@Test
	@DisplayName("익명 요청을 거절하는 401 본문은 result ERROR와 M004 오류이고 null인 data도 키로 남긴다")
	void rejectsAnonymousRequestsWithTheM004ErrorEnvelope() throws Exception {
		SessionAuthFilter filter = createFilter();
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(request, response, new MockFilterChain());

		ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults().build();
		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(objectMapper.readTree(response.getContentAsString()))
			.isEqualTo(objectMapper.readTree("""
				{"result":"ERROR","data":null,"error":{"code":"M004","message":"%s","data":null}}
				""".formatted(ErrorType.UNAUTHORIZED_ACCESS.getMessage())));
	}

	@Test
	@DisplayName("숙소 상세 GET은 익명 요청을 필터 체인에 전달한다")
	void anonymousAccommodationDetailGetPassesFilterChain() throws Exception {
		SessionAuthFilter filter = createFilter();
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/accommodations/42");
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isSameAs(request);
		assertThat(response.getStatus()).isEqualTo(200);
	}

	@Test
	@DisplayName("숙소 예약 가능 정보 GET은 익명 요청을 필터 체인에 전달한다")
	void anonymousAccommodationAvailabilityGetPassesFilterChain() throws Exception {
		SessionAuthFilter filter = createFilter();
		MockHttpServletRequest request = new MockHttpServletRequest(
			"GET",
			"/api/v1/accommodations/42/availability");
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isSameAs(request);
		assertThat(response.getStatus()).isEqualTo(200);
	}

	@Test
	@DisplayName("삭제된 CPU burn 경로는 더 이상 익명 공개 경로가 아니다")
	void staleCpuBurnPathRequiresAuthentication() throws Exception {
		SessionAuthFilter filter = createFilter();
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test/cpu-burn");
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(401);
	}

	@Test
	@DisplayName("무효한 세션 쿠키로 부른 로그인 필요 경로는 401이다")
	void invalidSessionIsRejected() throws Exception {
		SessionAuthFilter filter = createFilter();
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
		request.setCookies(new Cookie("SESSION_ID", "invalid-session"));
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(401);
		then(sessions).should().touch("invalid-session");
	}

	@Test
	@DisplayName("유효한 세션은 세션 저장소를 한 번만 불러 확인·연장하고 로그인 회원으로 넘긴다")
	void validSessionIsAuthenticatedWithOneStoreCall() throws Exception {
		given(sessions.touch("valid-session")).willReturn(Optional.of(10L));
		SessionAuthFilter filter = createFilter();
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
		request.setCookies(new Cookie("SESSION_ID", "valid-session"));
		MockHttpServletResponse response = new MockHttpServletResponse();
		AtomicReference<UserInfo> user = new AtomicReference<>();

		filter.doFilter(request, response, (req, res) -> user.set(UserContext.get()));

		assertThat(user.get().id()).isEqualTo(10L);
		assertThat(UserContext.get()).isNull();
		then(sessions).should().touch("valid-session");
		then(sessions).shouldHaveNoMoreInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"/api/v1/auth/login", "/api/v1/members"})
	@DisplayName("가입·로그인 경로는 쿠키가 있어도 세션을 확인하지 않고 로그인 회원 없이 넘겨, 감사 기록에 요청자가 남지 않는다")
	void sessionFreePathsSkipSessionCheck(String path) throws Exception {
		SessionAuthFilter filter = createFilter();
		MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
		request.setCookies(new Cookie("SESSION_ID", "valid-session"));
		AtomicReference<UserInfo> user = new AtomicReference<>(new UserInfo(-1L));

		filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> user.set(UserContext.get()));

		assertThat(user.get()).isNull();
		then(sessions).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("로그인이 필요한 경로에 쿠키가 없으면 세션 저장소를 부르지 않고 401이다")
	void protectedPathWithoutCookieSkipsSessionStore() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();

		createFilter().doFilter(new MockHttpServletRequest("GET", "/api/v1/auth/me"), response,
			new MockFilterChain());

		assertThat(response.getStatus()).isEqualTo(401);
		then(sessions).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("로그인이 필요한 경로에서 세션 저장소가 실패하면 401로 단정하지 않고 예외를 필터 밖으로 던진다")
	void protectedPathPropagatesSessionStoreFailure() {
		willThrow(new RedisConnectionFailureException("session store down")).given(sessions).touch("valid-session");
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
		request.setCookies(new Cookie("SESSION_ID", "valid-session"));
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		assertThatThrownBy(() -> createFilter().doFilter(request, response, chain))
			.isInstanceOf(RedisConnectionFailureException.class);
		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isNotEqualTo(401);
	}

	@ParameterizedTest
	@CsvSource({
		"GET, /api/v1/accommodations/42",
		"HEAD, /api/v1/accommodations/42",
		"GET, /api/v1/promotions",
		"GET, /api/v1/promotions/7",
		"GET, /api/v1/coupons"})
	@DisplayName("공개 GET 경로에서 세션 저장소가 실패하면 쿠키 없는 요청처럼 넘기고 로그에 세션 ID를 남기지 않는다")
	@ExtendWith(OutputCaptureExtension.class)
	void publicGetContinuesAnonymouslyOnSessionStoreFailure(String method, String path, CapturedOutput output)
		throws Exception {
		willThrow(new QueryTimeoutException("session store timed out")).given(sessions).touch("secret-session-id");
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setCookies(new Cookie("SESSION_ID", "secret-session-id"));
		MockHttpServletResponse response = new MockHttpServletResponse();
		AtomicReference<UserInfo> user = new AtomicReference<>(new UserInfo(-1L));

		createFilter().doFilter(request, response, (req, res) -> user.set(UserContext.get()));

		assertThat(user.get()).isNull();
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(output).contains("session store timed out").doesNotContain("secret-session-id");
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"/api/v1/accommodations/42",
		"/api/v1/accommodations/42/availability",
		"/api/v1/accommodations/42/reviews",
		"/api/v1/search/accommodations",
		"/api/v1/common-codes/AMENITY",
		"/api/v1/promotions",
		"/api/v1/promotions/7",
		"/api/v1/coupons"})
	@DisplayName("공개 GET 경로의 HEAD 요청도 GET처럼 익명으로 필터 체인에 전달한다")
	void passesAnonymousHeadOnPublicGetPaths(String path) throws Exception {
		SessionAuthFilter filter = createFilter();
		MockHttpServletRequest request = new MockHttpServletRequest("HEAD", path);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isSameAs(request);
		assertThat(response.getStatus()).isEqualTo(200);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"HEAD:/api/v1/auth/me",
		"GET:/api/v1/members/wishlists/1",
		"PUT:/api/v1/members/wishlists",
		"GET:/api/v1/coupons/1/issue"})
	@DisplayName("로그인이 필요한 경로는 메서드를 지원하는지와 관계없이 익명 요청을 401(M004)로 먼저 거절한다")
	void rejectsAnonymousRequestOnProtectedPathBeforeMethodCheck(String target) throws Exception {
		SessionAuthFilter filter = createFilter();
		String[] parts = target.split(":", 2);
		MockHttpServletRequest request = new MockHttpServletRequest(parts[0], parts[1]);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(401);
	}

	private SessionAuthFilter createFilter() {
		return new SessionAuthFilter(new SessionAuthenticationService(new SessionReader(sessions)),
			JsonMapper.builderWithJackson2Defaults().build());
	}

	private record RequestTarget(String method, String path) {
	}
}
