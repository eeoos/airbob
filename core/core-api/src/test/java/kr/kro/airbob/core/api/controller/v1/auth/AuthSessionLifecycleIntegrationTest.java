package kr.kro.airbob.core.api.controller.v1.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mindrot.jbcrypt.BCrypt;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.GenericContainer;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.config.RedisConfiguration;
import kr.kro.airbob.core.api.controller.ApiControllerAdvice;
import kr.kro.airbob.core.api.input.ApiRouteCatalog;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionIssuer;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.SessionWriter;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberProfile;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.member.MemberStatus;
import kr.kro.airbob.core.domain.member.MemberWriter;
import kr.kro.airbob.core.domain.member.repository.MemberHistoryRepository;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.testsupport.SharedContainers;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

// 실제 MVC, 인증, 세션 저장소, Redis 직렬화를 거침
// MySQL Repository만 목
@ExtendWith(SharedContainers.CleanupExtension.class)
@Tag("context")
class AuthSessionLifecycleIntegrationTest {
	private static final String EMAIL = "docs@example.invalid";
	private static final String PASSWORD = "example-password";
	private static final String PASSWORD_HASH = BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4));

	static final GenericContainer<?> REDIS = SharedContainers.REDIS;

	private static LettuceConnectionFactory connections;
	private static RedisTemplate<String, Object> redis;
	private final JsonMapper mapper = JsonMapper.builderWithJackson2Defaults()
		.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
	private MockMvc mvc;

	@BeforeAll
	static void connectToIsolatedRedis() {
		connections = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
		connections.afterPropertiesSet();
		redis = new RedisConfiguration().redisTemplate(connections);
		redis.afterPropertiesSet();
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
		Member member = Member.builder().id(10L).email(EMAIL).password(PASSWORD_HASH)
			.nickname("여행자").status(MemberStatus.ACTIVE).build();
		given(members.findByEmailAndStatus(EMAIL, MemberStatus.ACTIVE)).willReturn(Optional.of(member));
		given(members.findByIdAndStatusForUpdate(10L, MemberStatus.ACTIVE)).willReturn(Optional.of(member));
		given(members.findProfileByIdAndStatus(10L, MemberStatus.ACTIVE))
			.willReturn(Optional.of(new MemberProfile(10L, EMAIL, "여행자")));

		SessionRedisRepository sessions = new SessionRedisRepository(redis, Clock.systemUTC());
		MemberReader memberReader = new MemberReader(members);
		SessionWriter sessionWriter = new SessionWriter(sessions);
		AuthService authentication = new AuthService(memberReader, new SessionIssuer(memberReader, sessionWriter),
			sessionWriter);
		MemberService profiles = new MemberService(new MemberReader(members),
			new MemberWriter(members, mock(MemberHistoryRepository.class), Clock.systemUTC()), sessionWriter);
		mvc = MockMvcBuilders.standaloneSetup(new AuthController(authentication, profiles))
			.setControllerAdvice(new ApiControllerAdvice(ApiRouteCatalog.from(Map.of())))
			.setCustomArgumentResolvers(new CurrentMemberIdArgumentResolver())
			.setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
			.addFilter(new SessionAuthFilter(new SessionAuthenticationService(new SessionReader(sessions)),
				ApiRouteCatalog.from(Map.of()), mapper),
				"/api/v1/*")
			.build();
	}

	@Test
	void loginCookieAuthenticatesUntilLogoutRevokesTheRedisSession() throws Exception {
		Cookie session = login();
		assertThat(session.isHttpOnly()).isTrue();
		assertThat(session.getSecure()).isTrue();
		assertThat(session.getAttribute("SameSite")).isEqualTo("Lax");
		assertThat(session.getPath()).isEqualTo("/");
		assertThat(session.getMaxAge()).isEqualTo(3600);
		assertThat(redis.getExpire("SESSION:" + session.getValue())).isBetween(3590L, 3600L);
		assertThat(redis.hasKey("MEMBER_SESSION_ACTIVE:10")).isTrue();

		mvc.perform(get("/api/v1/auth/me").cookie(session))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.id").value(10))
			.andExpect(jsonPath("$.data.email").value(EMAIL))
			.andExpect(jsonPath("$.data.nickname").value("여행자"));

		MockHttpServletResponse logout = mvc.perform(post("/api/v1/auth/logout").cookie(session))
			.andExpect(status().isOk()).andReturn().getResponse();
		assertThat(mapper.readTree(logout.getContentAsString()))
			.isEqualTo(mapper.readTree("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}"));
		assertThat(logout.getHeader("Set-Cookie")).isNull();
		assertThat(redis.hasKey("SESSION:" + session.getValue())).isFalse();
		assertThat(redis.opsForZSet().score("MEMBER_SESSIONS:10", session.getValue())).isNull();

		mvc.perform(get("/api/v1/auth/me").cookie(session))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M004"));
		mvc.perform(post("/api/v1/auth/logout").cookie(session))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.error.code").value("M004"));
	}

	@Test
	void logoutRevokesOnlyThePresentedSession() throws Exception {
		Cookie first = login();
		Cookie second = login();
		assertThat(second.getValue()).isNotEqualTo(first.getValue());

		mvc.perform(post("/api/v1/auth/logout").cookie(first)).andExpect(status().isOk());
		mvc.perform(get("/api/v1/auth/me").cookie(first)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/auth/me").cookie(second)).andExpect(status().isOk());
	}

	@Test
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
		assertThat(redis.hasKey("MEMBER_SESSION_ACTIVE:10")).isFalse();
		assertThat(redis.opsForZSet().size("MEMBER_SESSIONS:10")).isZero();
	}

	private Cookie login() throws Exception {
		MockHttpServletResponse response = mvc.perform(post("/api/v1/auth/login")
			.contentType(MediaType.APPLICATION_JSON)
			.content(mapper.writeValueAsString(Map.of("email", EMAIL, "password", PASSWORD))))
			.andExpect(status().isOk()).andReturn().getResponse();
		assertThat(mapper.readTree(response.getContentAsString()))
			.isEqualTo(mapper.readTree("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}"));
		assertThat(response.getCookie("SESSION_ID")).isNotNull();
		return response.getCookie("SESSION_ID");
	}
}
