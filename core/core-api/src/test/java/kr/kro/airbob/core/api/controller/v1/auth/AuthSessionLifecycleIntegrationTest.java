package kr.kro.airbob.core.api.controller.v1.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mindrot.jbcrypt.BCrypt;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.controller.ApiControllerAdvice;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.SessionWriter;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberProfile;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.member.MemberRole;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.member.MemberStatus;
import kr.kro.airbob.core.domain.member.MemberWriter;
import kr.kro.airbob.core.domain.member.repository.MemberHistoryRepository;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.testsupport.SharedContainers;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

// 실제 MVC, 인증 필터, 세션 저장소, Redis를 거침
// MySQL Repository만 목, 세션 수명은 주입한 시계로 판단하므로 시계를 옮겨 확인
@ExtendWith(SharedContainers.CleanupExtension.class)
@Tag("context")
@DisplayName("로그인 세션 수명")
class AuthSessionLifecycleIntegrationTest {
	private static final String EMAIL = "docs@example.invalid";
	private static final String OTHER_EMAIL = "other@example.invalid";
	private static final String PASSWORD = "example-password";
	private static final String PASSWORD_HASH = BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4));
	private static final Instant LOGIN = Instant.parse("2026-12-18T00:00:00Z");
	private static final Duration ALMOST_HOUR = Duration.ofMinutes(59).plusSeconds(59);

	private static LettuceConnectionFactory connections;
	private static StringRedisTemplate redis;
	private final JsonMapper mapper = JsonMapper.builderWithJackson2Defaults()
		.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
	private final AdjustableClock clock = new AdjustableClock(LOGIN);
	private MockMvc mvc;

	@BeforeAll
	static void connectToIsolatedRedis() {
		connections = new LettuceConnectionFactory(SharedContainers.REDIS.getHost(),
			SharedContainers.REDIS.getMappedPort(6379));
		connections.afterPropertiesSet();
		redis = new StringRedisTemplate(connections);
	}

	@AfterAll
	static void closeRedisConnections() {
		connections.destroy();
	}

	@BeforeEach
	void setUp() {
		UserContext.clear();
		try (var connection = connections.getConnection()) {
			connection.serverCommands().flushDb();
		}
		MemberRepository members = mock(MemberRepository.class);
		activeMember(members, 10L, EMAIL);
		activeMember(members, 20L, OTHER_EMAIL);

		SessionRedisRepository sessions = new SessionRedisRepository(redis, clock);
		MemberReader memberReader = new MemberReader(members);
		SessionWriter sessionWriter = new SessionWriter(sessions);
		AuthService authentication = new AuthService(memberReader, sessionWriter);
		MemberService profiles = new MemberService(memberReader,
			new MemberWriter(members, mock(MemberHistoryRepository.class), Clock.systemUTC()));
		mvc = MockMvcBuilders.standaloneSetup(new AuthController(authentication, profiles))
			.setControllerAdvice(new ApiControllerAdvice())
			.setCustomArgumentResolvers(new CurrentMemberIdArgumentResolver())
			.setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
			.addFilter(new SessionAuthFilter(new SessionAuthenticationService(new SessionReader(sessions)), mapper),
				"/api/v1/*")
			.build();
	}

	@Test
	@DisplayName("로그인 쿠키는 로그아웃 전까지 인증되고, 로그아웃은 Redis 세션을 지우고 쿠키를 바로 만료시킨다")
	void loginCookieAuthenticatesUntilLogoutRevokesTheRedisSession() throws Exception {
		Cookie session = login(EMAIL);
		assertThat(session.isHttpOnly()).isTrue();
		assertThat(session.getSecure()).isTrue();
		assertThat(session.getAttribute("SameSite")).isEqualTo("Lax");
		assertThat(session.getPath()).isEqualTo("/");
		assertThat(session.getMaxAge()).isEqualTo(43200);
		assertThat(redis.getExpire("AUTH_SESSION:" + session.getValue())).isBetween(3590L, 3600L);
		assertThat(redis.hasKey("AUTH_SESSION_GENERATION:10")).isTrue();

		mvc.perform(get("/api/v1/auth/me").cookie(session))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.id").value(10))
			.andExpect(jsonPath("$.data.email").value(EMAIL))
			.andExpect(jsonPath("$.data.nickname").value("여행자"));

		MockHttpServletResponse logout = mvc.perform(post("/api/v1/auth/logout").cookie(session))
			.andExpect(status().isOk()).andReturn().getResponse();
		assertThat(mapper.readTree(logout.getContentAsString()))
			.isEqualTo(mapper.readTree("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}"));
		assertThat(logout.getCookie("SESSION_ID").getValue()).isEmpty();
		assertThat(logout.getCookie("SESSION_ID").getMaxAge()).isZero();
		assertThat(redis.hasKey("AUTH_SESSION:" + session.getValue())).isFalse();

		mvc.perform(get("/api/v1/auth/me").cookie(session))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M004"));
		mvc.perform(post("/api/v1/auth/logout").cookie(session))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M004"));
	}

	@Test
	@DisplayName("로그아웃은 요청한 세션 하나만 무효화하고 같은 회원의 다른 세션은 그대로다")
	void logoutRevokesOnlyThePresentedSession() throws Exception {
		Cookie first = login(EMAIL);
		Cookie second = login(EMAIL);
		assertThat(second.getValue()).isNotEqualTo(first.getValue());

		mvc.perform(post("/api/v1/auth/logout").cookie(first)).andExpect(status().isOk());
		mvc.perform(get("/api/v1/auth/me").cookie(first)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/auth/me").cookie(second)).andExpect(status().isOk());
	}

	@Test
	@DisplayName("로그인에 성공하면 요청에 실려 온 세션을 무효화하고 새 값을 발급하며, 같은 회원의 다른 기기 세션은 그대로다")
	void loginRevokesPresentedSession() throws Exception {
		Cookie presented = login(EMAIL);
		Cookie otherDevice = login(EMAIL);

		Cookie issued = login(OTHER_EMAIL, presented);

		assertThat(issued.getValue()).isNotEqualTo(presented.getValue());
		mvc.perform(get("/api/v1/auth/me").cookie(presented)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/auth/me").cookie(issued))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.id").value(20));
		mvc.perform(get("/api/v1/auth/me").cookie(otherDevice)).andExpect(status().isOk());
	}

	@Test
	@DisplayName("로그인이 실패하면 요청에 실려 온 세션은 그대로이고, 무효한 쿠키가 실려 있어도 로그인은 401(M004)이 아니다")
	void failedLoginKeepsPresentedSession() throws Exception {
		Cookie presented = login(EMAIL);

		mvc.perform(post("/api/v1/auth/login").cookie(presented)
			.contentType(MediaType.APPLICATION_JSON)
			.content(mapper.writeValueAsString(Map.of("email", OTHER_EMAIL, "password", "wrong-password"))))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M003"));
		mvc.perform(post("/api/v1/auth/login").cookie(presented)
			.contentType(MediaType.APPLICATION_JSON).content("{"))
			.andExpect(status().isBadRequest());

		mvc.perform(get("/api/v1/auth/me").cookie(presented)).andExpect(status().isOk());
		assertThat(login(EMAIL, new Cookie("SESSION_ID", "invalid-session")).getValue()).isNotBlank();
	}

	@Test
	@DisplayName("마지막 요청 뒤 1시간 안에 다시 쓰면 세션이 이어지고, 1시간 동안 요청이 없으면 401(M004)이다")
	void idleTimeoutSlidesWithUse() throws Exception {
		Cookie session = login(EMAIL);

		clock.set(LOGIN.plus(ALMOST_HOUR));
		mvc.perform(get("/api/v1/auth/me").cookie(session)).andExpect(status().isOk());
		clock.set(LOGIN.plus(ALMOST_HOUR).plus(ALMOST_HOUR));
		mvc.perform(get("/api/v1/auth/me").cookie(session)).andExpect(status().isOk());

		clock.set(LOGIN.plus(ALMOST_HOUR).plus(ALMOST_HOUR).plus(Duration.ofHours(1)));
		mvc.perform(get("/api/v1/auth/me").cookie(session))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M004"));
	}

	@Test
	@DisplayName("1시간 안쪽 간격으로 계속 써도 발급 뒤 12시간이 되면 401(M004)이다")
	void absoluteTimeoutEndsSessionInUse() throws Exception {
		Cookie session = login(EMAIL);
		for (Instant now = LOGIN.plus(ALMOST_HOUR); now
			.isBefore(LOGIN.plus(Duration.ofHours(12))); now = now.plus(ALMOST_HOUR)) {
			clock.set(now);
			mvc.perform(get("/api/v1/auth/me").cookie(session)).andExpect(status().isOk());
		}

		clock.set(LOGIN.plus(Duration.ofHours(12)));
		mvc.perform(get("/api/v1/auth/me").cookie(session))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M004"));
	}

	@Test
	@DisplayName("거절한 로그인은 쿠키도 Redis 세션도 만들지 않는다")
	void rejectedCredentialsDoNotIssueCookiesOrRedisSessions() throws Exception {
		MockHttpServletResponse wrongPassword = mvc.perform(post("/api/v1/auth/login")
			.contentType(MediaType.APPLICATION_JSON)
			.content(mapper.writeValueAsString(Map.of("email", EMAIL, "password", "wrong-password"))))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M003"))
			.andReturn().getResponse();
		MockHttpServletResponse missingMember = mvc.perform(post("/api/v1/auth/login")
			.contentType(MediaType.APPLICATION_JSON)
			.content(mapper.writeValueAsString(Map.of("email", "missing@example.invalid", "password", PASSWORD))))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M003"))
			.andExpect(jsonPath("$.error.message").value("이메일 또는 비밀번호가 일치하지 않습니다."))
			.andReturn().getResponse();

		assertThat(missingMember.getContentAsString()).isEqualTo(wrongPassword.getContentAsString());
		assertThat(wrongPassword.getCookie("SESSION_ID")).isNull();
		assertThat(missingMember.getCookie("SESSION_ID")).isNull();
		assertThat(redis.keys("AUTH_SESSION*")).isEmpty();
	}

	private Cookie login(String email, Cookie... presented) throws Exception {
		MockHttpServletRequestBuilder request = post("/api/v1/auth/login")
			.contentType(MediaType.APPLICATION_JSON)
			.content(mapper.writeValueAsString(Map.of("email", email, "password", PASSWORD)));
		if (presented.length > 0) {
			request.cookie(presented);
		}
		MockHttpServletResponse response = mvc.perform(request)
			.andExpect(status().isOk()).andReturn().getResponse();
		assertThat(mapper.readTree(response.getContentAsString()))
			.isEqualTo(mapper.readTree("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}"));
		assertThat(response.getCookie("SESSION_ID")).isNotNull();
		return response.getCookie("SESSION_ID");
	}

	private static void activeMember(MemberRepository members, Long id, String email) {
		Member member = Member.builder().id(id).email(email).password(PASSWORD_HASH)
			.nickname("여행자").status(MemberStatus.ACTIVE).build();
		given(members.findByEmailAndStatus(email, MemberStatus.ACTIVE)).willReturn(Optional.of(member));
		given(members.findPasswordByIdAndStatusForShare(id, MemberStatus.ACTIVE))
			.willReturn(Optional.of(PASSWORD_HASH));
		given(members.findProfileByIdAndStatus(id, MemberStatus.ACTIVE))
			.willReturn(Optional.of(new MemberProfile(id, email, "여행자", MemberRole.MEMBER)));
	}

	static final class AdjustableClock extends Clock {
		private final AtomicReference<Instant> instant;

		private AdjustableClock(Instant instant) {
			this.instant = new AtomicReference<>(instant);
		}

		void set(Instant instant) {
			this.instant.set(instant);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return Clock.fixed(instant(), zone);
		}

		@Override
		public Instant instant() {
			return instant.get();
		}
	}
}
