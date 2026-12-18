package kr.kro.airbob.core.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mindrot.jbcrypt.BCrypt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.ApiControllerAdvice;
import kr.kro.airbob.core.api.controller.v1.auth.AuthController;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import kr.kro.airbob.testsupport.SharedContainers;
import tools.jackson.databind.json.JsonMapper;

// 비밀번호 확인과 세션 저장 뒤 재확인 사이에 실제 MySQL의 다른 연결로 회원을 바꿔, 재확인이 DB의 현재 값을 읽는지 확인
// 세션 저장 시점에 이 스레드에 트랜잭션이 없고 회원 행이 잠기지 않았는지도 확인
@ContainerDataJpaTest(showSql = false)
@ActiveProfiles("test")
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class, MemberReader.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("로그인의 세션 저장 뒤 재확인")
class AuthLoginRecheckIntegrationTest {

	private static final String EMAIL = "recheck@example.invalid";
	private static final String PASSWORD = "example-password";

	private static LettuceConnectionFactory connections;
	private static StringRedisTemplate redis;

	@Autowired
	private MemberReader memberReader;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private JsonMapper mapper;

	private final List<String> duringSave = new ArrayList<>();
	private LongConsumer changeDuringSave = memberId -> {};
	private SessionRedisRepository sessions;
	private MockMvc mvc;
	private Long memberId;

	@BeforeAll
	static void connect() {
		connections = new LettuceConnectionFactory(SharedContainers.REDIS.getHost(),
			SharedContainers.REDIS.getMappedPort(6379));
		connections.afterPropertiesSet();
		redis = new StringRedisTemplate(connections);
	}

	@AfterAll
	static void disconnect() {
		connections.destroy();
	}

	@BeforeEach
	void setUp() {
		try (var connection = connections.getConnection()) {
			connection.serverCommands().flushDb();
		}
		memberRepository.deleteAllInBatch();
		memberId = memberRepository.save(Member.builder().email(EMAIL).nickname("재확인")
			.password(BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4))).build()).getId();

		// 저장소에 쓴 직후, 재확인 전에 실행되는 지점
		sessions = new SessionRedisRepository(redis, Clock.systemUTC()) {
			@Override
			public void save(String sessionId, Long member) {
				super.save(sessionId, member);
				duringSave.add(TransactionSynchronizationManager.isActualTransactionActive() ? "transaction" : "none");
				duringSave.add(lockMemberRowFromAnotherConnection(member));
				changeDuringSave.accept(member);
			}
		};
		AuthService authService = new AuthService(memberReader, new SessionWriter(sessions));
		mvc = MockMvcBuilders.standaloneSetup(new AuthController(authService, mock(MemberService.class)))
			.setControllerAdvice(new ApiControllerAdvice())
			.setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
			.build();
	}

	@Test
	@DisplayName("세션은 트랜잭션 밖에서 회원 행을 잠그지 않은 채 저장하고, 회원이 그대로면 로그인한다")
	void savesSessionOutsideTransactionAndMemberLock() throws Exception {
		MockHttpServletResponse response = login(null);

		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(duringSave).containsExactly("none", "locked");
		assertThat(sessions.touch(response.getCookie("SESSION_ID").getValue())).contains(memberId);
	}

	@ParameterizedTest
	@ValueSource(strings = {"DELETED", "DORMANT", "PASSWORD"})
	@DisplayName("비밀번호 확인 뒤 다른 연결이 회원을 활성이 아니게 하거나 비밀번호를 바꾸면 401(M003)이고 쿠키도 새 세션도 없으며 이전 세션은 그대로다")
	void rejectsMemberChangedAfterPasswordCheck(String change) throws Exception {
		sessions.save("presented-session", memberId);
		duringSave.clear();
		changeDuringSave = member -> {
			if (change.equals("PASSWORD")) {
				jdbc.update("UPDATE member SET password = ? WHERE id = ?",
					BCrypt.hashpw("changed-password", BCrypt.gensalt(4)), member);
			} else {
				jdbc.update("UPDATE member SET status = ? WHERE id = ?", change, member);
			}
		};

		MockHttpServletResponse response = login(new Cookie("SESSION_ID", "presented-session"));

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("M003");
		assertThat(response.getCookie("SESSION_ID")).isNull();
		assertThat(redis.keys("AUTH_SESSION:*")).containsExactly("AUTH_SESSION:presented-session");
		assertThat(sessions.touch("presented-session")).contains(memberId);
	}

	private MockHttpServletResponse login(Cookie presented) throws Exception {
		var request = post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content(mapper.writeValueAsString(Map.of("email", EMAIL, "password", PASSWORD)));
		if (presented != null) {
			request.cookie(presented);
		}
		return mvc.perform(request).andReturn().getResponse();
	}

	// 다른 연결에서 기다리지 않고 회원 행 잠금, 로그인이 행을 쥐고 있으면 즉시 실패
	private String lockMemberRowFromAnotherConnection(Long member) {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
		return transaction.execute(status -> jdbc.queryForObject(
			"SELECT 'locked' FROM member WHERE id = ? FOR UPDATE NOWAIT", String.class, member));
	}
}
