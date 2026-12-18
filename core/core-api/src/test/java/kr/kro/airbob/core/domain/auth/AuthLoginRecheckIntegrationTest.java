package kr.kro.airbob.core.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongConsumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mindrot.jbcrypt.BCrypt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
import kr.kro.airbob.core.domain.member.MemberWriter;
import kr.kro.airbob.core.domain.member.repository.MemberHistoryRepository;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import tools.jackson.databind.json.JsonMapper;

// 실제 빈(트랜잭션 프록시 포함)으로 로그인을 부르고, 세션 저장 직후·재확인 전에 실제 MySQL의 다른 연결로 회원을 바꿈
// 세션 저장 시점에 트랜잭션과 회원 행 잠금이 없는지, 재확인이 DB의 현재 값과 커밋 전 회원 변경의 결과를 보는지 확인
@ContainerDataJpaTest(showSql = false)
@ActiveProfiles("test")
@ImportAutoConfiguration({DataRedisAutoConfiguration.class, JacksonAutoConfiguration.class})
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class, AuthService.class,
	SessionWriter.class, SessionRedisRepository.class, MemberService.class, MemberReader.class, MemberWriter.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("로그인의 세션 저장 뒤 재확인")
class AuthLoginRecheckIntegrationTest {

	private static final String EMAIL = "recheck@example.invalid";
	private static final String PASSWORD = "example-password";

	@Autowired
	private AuthService authService;
	@Autowired
	private MemberService memberService;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private MemberHistoryRepository historyRepository;
	@Autowired
	private StringRedisTemplate redis;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private JsonMapper mapper;
	@MockitoSpyBean
	private SessionRedisRepository sessions;

	private final List<String> duringSave = new ArrayList<>();
	private LongConsumer afterSave = memberId -> {};
	private MockMvc mvc;
	private Long memberId;

	@BeforeEach
	void setUp() {
		try (var connection = redis.getRequiredConnectionFactory().getConnection()) {
			connection.serverCommands().flushDb();
		}
		historyRepository.deleteAllInBatch();
		memberRepository.deleteAllInBatch();
		memberId = memberRepository.save(Member.builder().email(EMAIL).nickname("재확인")
			.password(BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4))).build()).getId();

		// 세션을 저장한 직후, 재확인 전에 실행되는 지점
		willAnswer(invocation -> {
			invocation.callRealMethod();
			duringSave.add(TransactionSynchronizationManager.isActualTransactionActive() ? "transaction" : "none");
			afterSave.accept(invocation.getArgument(1));
			return null;
		}).given(sessions).save(anyString(), anyLong());
		mvc = MockMvcBuilders.standaloneSetup(new AuthController(authService, memberService))
			.setControllerAdvice(new ApiControllerAdvice())
			.setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
			.build();
	}

	@Test
	@DisplayName("세션은 트랜잭션 밖에서 회원 행을 잠그지 않은 채 저장하고, 회원이 그대로면 로그인한다")
	void savesSessionOutsideTransactionAndMemberLock() throws Exception {
		afterSave = member -> duringSave.add(lockMemberRowFromAnotherConnection(member));

		MockHttpServletResponse response = login();

		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(duringSave).containsExactly("none", "locked");
		assertThat(sessions.touch(response.getCookie("SESSION_ID").getValue())).contains(memberId);
	}

	@ParameterizedTest
	@ValueSource(strings = {"DELETED", "DORMANT", "PASSWORD"})
	@DisplayName("비밀번호 확인 뒤 다른 연결이 회원을 활성이 아니게 하거나 비밀번호를 바꾸면 401(M003)이고 쿠키도 새 세션도 없으며 이전 세션은 그대로다")
	void rejectsMemberChangedAfterPasswordCheck(String change) throws Exception {
		sessions.save("presented-session", memberId);
		afterSave = member -> {
			if (change.equals("PASSWORD")) {
				jdbc.update("UPDATE member SET password = ? WHERE id = ?",
					BCrypt.hashpw("changed-password", BCrypt.gensalt(4)), member);
			} else {
				jdbc.update("UPDATE member SET status = ? WHERE id = ?", change, member);
			}
		};

		MockHttpServletResponse response = login(new Cookie("SESSION_ID", "presented-session"));

		assertRejectedWithoutNewSession(response);
		assertThat(redis.keys("AUTH_SESSION:*")).containsExactly("AUTH_SESSION:presented-session");
		assertThat(sessions.touch("presented-session")).contains(memberId);
	}

	@Test
	@DisplayName("탈퇴가 세션을 무효화하고 커밋하기 전이면 재확인은 그 커밋을 기다려 401(M003)로 거절하고 새 세션을 남기지 않는다")
	void waitsForUncommittedWithdrawalBeforeRecheck() throws Exception {
		CountDownLatch withdrawnUncommitted = new CountDownLatch(1);
		CountDownLatch releaseCommit = new CountDownLatch(1);
		CountDownLatch sessionSaved = new CountDownLatch(1);
		afterSave = member -> sessionSaved.countDown();
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		ExecutorService executor = Executors.newFixedThreadPool(2);

		try {
			// 탈퇴: 회원 행을 잠그고 상태를 바꾸고 세대 키를 지운 뒤 커밋 전에 멈춤
			CompletableFuture<Void> withdrawal = CompletableFuture
				.runAsync(() -> transaction.executeWithoutResult(status -> {
					memberService.deleteMember(memberId, "탈퇴");
					withdrawnUncommitted.countDown();
					await(releaseCommit);
				}), executor);
			assertThat(withdrawnUncommitted.await(5, TimeUnit.SECONDS)).isTrue();

			CompletableFuture<MockHttpServletResponse> login = CompletableFuture.supplyAsync(this::loginUnchecked,
				executor);

			// 세션은 새 세대로 저장했지만 재확인이 탈퇴의 행 잠금을 기다려 끝나지 않음
			assertThat(sessionSaved.await(5, TimeUnit.SECONDS)).isTrue();
			assertThatThrownBy(() -> login.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);

			releaseCommit.countDown();
			withdrawal.get(5, TimeUnit.SECONDS);
			assertRejectedWithoutNewSession(login.get(5, TimeUnit.SECONDS));
			assertThat(duringSave).containsExactly("none");
			assertThat(redis.keys("AUTH_SESSION:*")).isEmpty();
		} finally {
			releaseCommit.countDown();
			executor.shutdownNow();
		}
	}

	private void assertRejectedWithoutNewSession(MockHttpServletResponse response) throws Exception {
		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("M003");
		assertThat(response.getCookie("SESSION_ID")).isNull();
	}

	private MockHttpServletResponse login(Cookie... presented) throws Exception {
		var request = post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content(mapper.writeValueAsString(Map.of("email", EMAIL, "password", PASSWORD)));
		if (presented.length > 0) {
			request.cookie(presented);
		}
		return mvc.perform(request).andReturn().getResponse();
	}

	private MockHttpServletResponse loginUnchecked() {
		try {
			return login();
		} catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	// 다른 연결에서 기다리지 않고 회원 행 잠금, 로그인이 행을 쥐고 있으면 즉시 실패
	private String lockMemberRowFromAnotherConnection(Long member) {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
		return transaction.execute(status -> jdbc.queryForObject(
			"SELECT 'locked' FROM member WHERE id = ? FOR UPDATE NOWAIT", String.class, member));
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(10, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Timed out waiting for the test to release the withdrawal commit");
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(exception);
		}
	}
}
