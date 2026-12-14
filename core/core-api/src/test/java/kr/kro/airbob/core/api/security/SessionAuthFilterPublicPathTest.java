package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.input.ApiRouteCatalog;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("세션 인증 필터 공개 경로 테스트")
class SessionAuthFilterPublicPathTest {

	private static final ApiRouteCatalog ROUTES = routeCatalog();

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
	@DisplayName("정방향 세션만 남고 회원별 활성 키가 없으면 인증을 거부한다")
	@SuppressWarnings("unchecked")
	void sessionWithoutActiveMemberKeyIsRejected() throws Exception {
		RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
		ValueOperations<String, Object> valueOperations = mock(ValueOperations.class);
		given(redisTemplate.opsForValue()).willReturn(valueOperations);
		given(valueOperations.get("SESSION:valid-session")).willReturn(10L);
		SessionAuthFilter filter = new SessionAuthFilter(
			new SessionAuthenticationService(
				new SessionReader(new SessionRedisRepository(redisTemplate, Clock.systemUTC()))),
			ROUTES,
			JsonMapper.builderWithJackson2Defaults().build());
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
		request.setCookies(new Cookie("SESSION_ID", "valid-session"));
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(401);
		then(redisTemplate).should().hasKey("MEMBER_SESSION_ACTIVE:10");
	}

	@Test
	@DisplayName("유효한 세션은 존재 여부 조회 없이 단일 GET으로 인증한다")
	@SuppressWarnings("unchecked")
	void validSessionIsAuthenticatedWithSingleGet() throws Exception {
		RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
		ValueOperations<String, Object> valueOperations = mock(ValueOperations.class);
		given(redisTemplate.opsForValue()).willReturn(valueOperations);
		given(valueOperations.get("SESSION:valid-session")).willReturn(10L);
		given(redisTemplate.hasKey("MEMBER_SESSION_ACTIVE:10")).willReturn(true);
		SessionAuthFilter filter = new SessionAuthFilter(
			new SessionAuthenticationService(
				new SessionReader(new SessionRedisRepository(redisTemplate, Clock.systemUTC()))),
			ROUTES,
			JsonMapper.builderWithJackson2Defaults().build());
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
		request.setCookies(new Cookie("SESSION_ID", "valid-session"));
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(chain.getRequest()).isSameAs(request);
		assertThat(response.getStatus()).isEqualTo(200);
		then(valueOperations).should().get("SESSION:valid-session");
		then(redisTemplate).should(never()).hasKey("SESSION:valid-session");
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"/api/v1/accommodations/42",
		"/api/v1/accommodations/42/availability",
		"/api/v1/accommodations/42/reviews",
		"/api/v1/search/accommodations",
		"/api/v1/common-codes/AMENITY"})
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
	@ValueSource(strings = {"GET:/api/v1/search/accommodations;x=1", "GET:/api/v1/%73earch/accommodations",
		"HEAD:/api/v1/accommodations/42;x=1/reviews", "GET:/api/v1/common-codes/%41MENITY",
		"POST:/api/v1/auth/login;x=1", "POST:/api/v1/%6Dembers"})
	@DisplayName("공개 경로는 MVC처럼 퍼센트 인코딩을 풀고 ; 매개변수를 뗀 경로로 판정해 세션 없이 필터 체인에 넘긴다")
	void passesAnonymousPublicPathsWrittenDifferently(String target) throws Exception {
		SessionAuthFilter filter = createFilter();
		String[] parts = target.split(":", 2);
		MockHttpServletRequest request = new MockHttpServletRequest(parts[0], parts[1]);
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isSameAs(request);
	}

	@ParameterizedTest
	@ValueSource(strings = {"GET:/api/v1/members;x=1/me/coupons", "GET:/api/v1/members/", "GET:/api/v1/auth/login/x",
		"GET:/api/v1/accommodations/42/reviews/1", "GET:/api/v1/search/accommodations/1",
		"GET:/api/v1/common-codes/AMENITY/WIFI", "GET:/api/v1/accommodations", "GET:/api/v1/accommodations/",
		"GET:/api/v1/admin/common-codes/AMENITY", "GET:/api/v1/%2561ccommodations/42"})
	@DisplayName("공개 경로 패턴과 조각 수·고정 이름이 다른 경로는 표기와 관계없이 세션 없으면 401(M004)이다")
	void rejectsAnonymousPathsOutsidePublicPatterns(String target) throws Exception {
		SessionAuthFilter filter = createFilter();
		String[] parts = target.split(":", 2);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(new MockHttpServletRequest(parts[0], parts[1]), response, chain);

		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(401);
	}

	@ParameterizedTest
	@ValueSource(strings = {"HEAD:/api/v1/auth/me", "GET:/api/v1/members/wishlists/1", "PUT:/api/v1/members/wishlists"})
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

	@ParameterizedTest
	@ValueSource(strings = {"PUT:/api/v1/accommodations/42", "POST:/api/v1/accommodations/42/availability",
		"PUT:/api/v1/accommodations/42/reviews", "POST:/api/v1/search/accommodations",
		"POST:/api/v1/common-codes/AMENITY", "OPTIONS:/api/v1/accommodations/42",
		"OPTIONS:/api/v1/search/accommodations", "PUT:/api/v1/%73earch/accommodations",
		"PUT:/api/v1/search;x=1/accommodations"})
	@DisplayName("공개 GET 경로에 지원하지 않는 메서드(사전 요청이 아닌 OPTIONS, 표기를 바꾼 경로 포함)는 세션 없이도 필터 체인에 넘겨 MVC가 405로 답하게 한다")
	void passesAnonymousUnsupportedMethodOnPublicPath(String target) throws Exception {
		SessionAuthFilter filter = createFilter();
		String[] parts = target.split(":", 2);
		MockHttpServletRequest request = new MockHttpServletRequest(parts[0], parts[1]);
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isSameAs(request);
	}

	@ParameterizedTest
	@ValueSource(strings = {"PATCH:/api/v1/accommodations/42", "DELETE:/api/v1/accommodations/42",
		"POST:/api/v1/accommodations/42/reviews", "DELETE:/api/v1/%61ccommodations/42",
		"POST:/api/v1/accommodations;x=1/42/reviews", "PATCH:/api/v1/accommodations/42;x=1"})
	@DisplayName("공개 GET 경로라도 같은 경로가 지원하는 로그인 필수 메서드는 표기를 바꿔도 세션 없으면 401(M004)이다")
	void rejectsAnonymousSupportedMethodOnPublicPath(String target) throws Exception {
		SessionAuthFilter filter = createFilter();
		String[] parts = target.split(":", 2);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(new MockHttpServletRequest(parts[0], parts[1]), response, chain);

		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(401);
	}

	/**
	 * 공개 GET 경로와 같은 경로의 로그인 필수 메서드 매핑
	 * 필터는 경로별 지원 메서드만 보므로 핸들러는 인자 없는 자리 표시 메서드 하나
	 */
	private static ApiRouteCatalog routeCatalog() {
		try {
			HandlerMethod handler = new HandlerMethod(new RouteStub(), RouteStub.class.getDeclaredMethod("handle"));
			Map<RequestMappingInfo, HandlerMethod> mappings = new LinkedHashMap<>();
			mappings.put(route("/api/v1/accommodations/{accommodationId}", RequestMethod.GET, RequestMethod.PATCH,
				RequestMethod.DELETE), handler);
			mappings.put(route("/api/v1/accommodations/{accommodationId}/availability", RequestMethod.GET), handler);
			mappings.put(route("/api/v1/accommodations/{accommodationId}/reviews", RequestMethod.GET,
				RequestMethod.POST), handler);
			mappings.put(route("/api/v1/search/accommodations", RequestMethod.GET), handler);
			mappings.put(route("/api/v1/common-codes/{group}", RequestMethod.GET), handler);
			return ApiRouteCatalog.from(mappings);
		} catch (NoSuchMethodException exception) {
			throw new IllegalStateException(exception);
		}
	}

	private static RequestMappingInfo route(String pattern, RequestMethod... methods) {
		return RequestMappingInfo.paths(pattern).methods(methods).build();
	}

	@SuppressWarnings("unchecked")
	private SessionAuthFilter createFilter() {
		RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
		return new SessionAuthFilter(
			new SessionAuthenticationService(
				new SessionReader(new SessionRedisRepository(redisTemplate, Clock.systemUTC()))),
			ROUTES,
			JsonMapper.builderWithJackson2Defaults().build());
	}

	private record RequestTarget(String method, String path) {
	}

	private static final class RouteStub {
		void handle() {}
	}
}
