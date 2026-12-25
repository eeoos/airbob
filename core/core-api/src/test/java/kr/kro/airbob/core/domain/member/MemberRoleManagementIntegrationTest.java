package kr.kro.airbob.core.domain.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.member.repository.MemberHistoryRepository;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.persistence.history.ChangeType;
import kr.kro.airbob.core.support.persistence.history.HistoryConstants;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("회원 역할 관리 통합 테스트")
@MockElasticsearchAndS3
class MemberRoleManagementIntegrationTest extends ContainerContextTest {

	private static final long TIMEOUT_SECONDS = 10;
	private static final String HISTORY_FAILURE_TRIGGER = "member_role_management_reject_history";

	@Autowired
	private MemberAdminService memberAdminService;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private MemberHistoryRepository memberHistoryRepository;
	@Autowired
	private SessionRedisRepository sessionRedisRepository;
	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private JsonMapper mapper;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private EntityManagerFactory entityManagerFactory;
	private final List<String> sessionIds = new ArrayList<>();

	@BeforeEach
	@AfterEach
	void clearDatabase() {
		UserContext.clear();
		jdbc.execute("DROP TRIGGER IF EXISTS " + HISTORY_FAILURE_TRIGGER);
		sessionIds.forEach(sessionRedisRepository::delete);
		sessionIds.clear();
		memberHistoryRepository.deleteAllInBatch();
		memberRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("MEMBER를 ADMIN으로 변경하면 현재 이력을 닫고 역할 변경 이력을 남긴다")
	void changeRoleClosesCurrentHistoryAndCreatesRoleChangeHistory() {
		Member actor = createAdmin("actor@test.com");
		Member target = createMember("target@test.com");
		createCurrentHistory(target, "가입");

		changeRoleAs(actor.getId(), target.getId(), MemberRole.ADMIN, "운영 관리자 지정");

		assertThat(memberRepository.findById(target.getId()).orElseThrow().getRole())
			.isEqualTo(MemberRole.ADMIN);
		assertThat(memberHistoryRepository.findAll())
			.filteredOn(history -> history.getMemberId().equals(target.getId()))
			.satisfiesExactlyInAnyOrder(
				history -> assertThat(history.getValidTo()).isBefore(HistoryConstants.FOREVER),
				history -> {
					assertThat(history.getValidTo()).isEqualTo(HistoryConstants.FOREVER);
					assertThat(history.getChangeType()).isEqualTo(ChangeType.ROLE_CHANGE);
					assertThat(history.getRole()).isEqualTo(MemberRole.ADMIN);
					assertThat(history.getChangeReason()).isEqualTo("운영 관리자 지정");
					assertThat(history.getHistoryCreatedBy()).isEqualTo(actor.getId());
				});
	}

	@Test
	@DisplayName("앞뒤 공백을 지운 사유가 255자면 잘리지 않고 지운 값 그대로 이력에 남는다")
	void storesStrippedReasonWithoutTruncation() throws Exception {
		Member actor = createAdmin("reason-actor@test.com");
		Member target = createMember("reason-target@test.com");
		String reason = "가".repeat(255);

		MockHttpServletResponse response = call(patch("/api/v1/admin/members/{memberId}/role", target.getId())
			.contentType(MediaType.APPLICATION_JSON)
			.content(mapper.createObjectNode().put("role", "ADMIN").put("reason", " " + reason + "\n").toString()),
			session(actor));

		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(roleChangeHistories(target.getId())).singleElement()
			.satisfies(history -> assertThat(history.getChangeReason()).isEqualTo(reason));
	}

	@ParameterizedTest
	@ValueSource(longs = {999_999, 0, -1})
	@DisplayName("없는 회원 ID(0·음수 포함)의 역할 변경은 404(M001)이고 이력을 남기지 않는다")
	void leavesNoHistoryForMissingTarget(long targetId) throws Exception {
		Member actor = createAdmin("missing-target-actor@test.com");

		assertRejected(changeRoleByApi(session(actor), targetId, "ADMIN"), 404, "M001");

		assertThat(memberHistoryRepository.count()).isZero();
	}

	@Test
	@DisplayName("역할이 바뀐 회원의 기존 세션은 그대로 인증되고, 바뀐 역할은 다시 로그인하지 않아도 다음 로그인 회원 조회와 관리자 요청부터 반영된다")
	void existingSessionsFollowRoleChangesThroughRealFilters() throws Exception {
		Member actor = createAdmin("session-actor@test.com");
		Member admin = createAdmin("session-admin@test.com");
		Member member = createMember("session-member@test.com");
		Cookie actorSession = session(actor);
		Cookie adminSession = session(admin);
		Cookie memberSession = session(member);
		assertCurrentRole(adminSession, "ADMIN");
		assertCurrentRole(memberSession, "MEMBER");

		assertThat(changeRoleByApi(actorSession, admin.getId(), "MEMBER").getStatus()).isEqualTo(200);
		assertThat(changeRoleByApi(actorSession, member.getId(), "ADMIN").getStatus()).isEqualTo(200);

		assertCurrentRole(adminSession, "MEMBER");
		assertCurrentRole(memberSession, "ADMIN");
		assertRejected(callAdminApi(adminSession), 403, "M006");
		assertThat(callAdminApi(memberSession).getStatus()).isEqualTo(200);

		// 운영 DB로 역할을 직접 되돌려도 다음 요청부터 반영
		jdbc.update("UPDATE member SET role = 'MEMBER' WHERE id = ?", member.getId());
		assertRejected(callAdminApi(memberSession), 403, "M006");
	}

	@Test
	@DisplayName("같은 대상을 같은 역할로 동시에 바꾸면 둘 다 성공하고 역할은 한 번만 바뀌어 변경 이력이 한 건이다")
	void concurrentSameRoleChangesRecordOneHistory() throws Exception {
		Member first = createAdmin("same-first@test.com");
		Member second = createAdmin("same-second@test.com");
		Member target = createMember("same-target@test.com");
		createCurrentHistory(target, "가입");

		assertThat(changeRolesConcurrently(target.getId(),
			new RoleChange(first.getId(), MemberRole.ADMIN), new RoleChange(second.getId(), MemberRole.ADMIN)))
			.containsOnlyNulls();

		assertThat(memberRepository.findById(target.getId()).orElseThrow().getRole()).isEqualTo(MemberRole.ADMIN);
		assertThat(roleChangeHistories(target.getId())).hasSize(1);
		assertContinuousHistory(target.getId(), MemberRole.ADMIN);
	}

	@Test
	@DisplayName("같은 대상을 서로 다른 역할로 동시에 바꾸면 둘 다 성공하고 최종 역할과 이력은 어느 한 순서로 하나씩 처리한 것과 같다")
	void concurrentOppositeRoleChangesMatchOneOrder() throws Exception {
		Member first = createAdmin("opposite-first@test.com");
		Member second = createAdmin("opposite-second@test.com");
		Member target = createMember("opposite-target@test.com");
		createCurrentHistory(target, "가입");

		assertThat(changeRolesConcurrently(target.getId(),
			new RoleChange(first.getId(), MemberRole.ADMIN), new RoleChange(second.getId(), MemberRole.MEMBER)))
			.containsOnlyNulls();

		// MEMBER 요청이 먼저면 바뀐 것 없이 ADMIN으로 한 번, ADMIN 요청이 먼저면 ADMIN 뒤 MEMBER로 두 번
		MemberRole finalRole = memberRepository.findById(target.getId()).orElseThrow().getRole();
		assertThat(roleChangeHistories(target.getId())).hasSize(finalRole == MemberRole.ADMIN ? 1 : 2);
		assertContinuousHistory(target.getId(), finalRole);
	}

	@Test
	@DisplayName("변경 이력 저장이 실패하면 역할 변경은 500(C003)이고, 역할과 이력은 요청 전과 같으며 대상은 관리자 API를 쓰지 못한다")
	void historyFailureRollsBackRoleChange() throws Exception {
		Member actor = createAdmin("history-failure-actor@test.com");
		Member target = createMember("history-failure-target@test.com");
		createCurrentHistory(target, "가입");
		Cookie actorSession = session(actor);
		Cookie targetSession = session(target);
		jdbc.execute("CREATE TRIGGER " + HISTORY_FAILURE_TRIGGER + " BEFORE INSERT ON member_history "
			+ "FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'history failure'");

		assertRejected(changeRoleByApi(actorSession, target.getId(), "ADMIN"), 500, "C003");

		assertThat(memberRepository.findById(target.getId()).orElseThrow().getRole()).isEqualTo(MemberRole.MEMBER);
		assertThat(memberHistoryRepository.findAll())
			.filteredOn(history -> history.getMemberId().equals(target.getId()))
			.singleElement()
			.satisfies(history -> {
				assertThat(history.getChangeType()).isEqualTo(ChangeType.CREATE);
				assertThat(history.getValidTo()).isEqualTo(HistoryConstants.FOREVER);
			});
		assertRejected(callAdminApi(targetSession), 403, "M006");
	}

	@Test
	@DisplayName("서로의 관리자 권한을 동시에 회수하면 한 명만 관리자 권한을 잃는다")
	void concurrentCrossRevocationLeavesExactlyOneActiveAdmin() throws Exception {
		Member adminA = createAdmin("admin-a@test.com");
		Member adminB = createAdmin("admin-b@test.com");

		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);
		try {
			Future<Throwable> revokeB = executor.submit(() -> changeRoleConcurrently(
				ready, start, adminA.getId(), adminB.getId(), MemberRole.MEMBER));
			Future<Throwable> revokeA = executor.submit(() -> changeRoleConcurrently(
				ready, start, adminB.getId(), adminA.getId(), MemberRole.MEMBER));

			assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
			start.countDown();

			List<Throwable> results = Arrays.asList(
				revokeB.get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
				revokeA.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
			assertThat(results).filteredOn(result -> result == null).hasSize(1);
			assertThat(results)
				.filteredOn(result -> result != null)
				.allSatisfy(result -> assertThat(result).isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ADMIN_ACCESS_DENIED)));
		} finally {
			executor.shutdown();
			if (!executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
				executor.shutdownNow();
				assertThat(executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
			}
		}

		long activeAdminCount = memberRepository.findAll().stream()
			.filter(member -> member.getStatus() == MemberStatus.ACTIVE)
			.filter(member -> member.getRole() == MemberRole.ADMIN)
			.count();
		assertThat(activeAdminCount).isEqualTo(1);
	}

	@Test
	@DisplayName("요청 영속성 컨텍스트에 미리 로드된 관리자도 잠금 후 최신 권한으로 재검증한다")
	void requestBoundStaleActorsCannotBothRevokeEachOther() throws Exception {
		Member adminA = createAdmin("request-admin-a@test.com");
		Member adminB = createAdmin("request-admin-b@test.com");

		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch bothActorsPreloaded = new CountDownLatch(2);
		CountDownLatch firstRevocationCompleted = new CountDownLatch(1);
		try {
			Future<Throwable> revokeB = executor.submit(() -> changeRoleWithRequestBoundEntityManager(
				adminA.getId(), adminB.getId(), bothActorsPreloaded, null, firstRevocationCompleted));
			Future<Throwable> revokeA = executor.submit(() -> changeRoleWithRequestBoundEntityManager(
				adminB.getId(), adminA.getId(), bothActorsPreloaded, firstRevocationCompleted, null));

			assertThat(revokeB.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isNull();
			assertThat(revokeA.get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ADMIN_ACCESS_DENIED));
		} finally {
			executor.shutdown();
			if (!executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
				executor.shutdownNow();
				assertThat(executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
			}
		}

		long activeAdminCount = memberRepository.findAll().stream()
			.filter(member -> member.getStatus() == MemberStatus.ACTIVE)
			.filter(member -> member.getRole() == MemberRole.ADMIN)
			.count();
		assertThat(activeAdminCount).isEqualTo(1);
	}

	private List<Throwable> changeRolesConcurrently(Long targetId, RoleChange... changes) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(changes.length);
		CountDownLatch ready = new CountDownLatch(changes.length);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<Throwable>> futures = new ArrayList<>();
			for (RoleChange change : changes) {
				futures.add(executor.submit(() -> changeRoleConcurrently(
					ready, start, change.actorId(), targetId, change.role())));
			}
			assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<Throwable> results = new ArrayList<>();
			for (Future<Throwable> future : futures) {
				results.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
			}
			return results;
		} finally {
			executor.shutdown();
			if (!executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
				executor.shutdownNow();
				assertThat(executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
			}
		}
	}

	private Throwable changeRoleConcurrently(
		CountDownLatch ready,
		CountDownLatch start,
		Long actorId,
		Long targetId,
		MemberRole role) {
		try {
			return new TransactionTemplate(transactionManager).execute(status -> {
				try {
					UserContext.set(new UserInfo(actorId));
					ready.countDown();
					if (!start.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
						throw new IllegalStateException("동시 역할 변경 시작 대기 시간이 초과되었습니다.");
					}
					memberAdminService.changeRole(actorId, targetId, role, "동시 역할 변경");
					return null;
				} catch (InterruptedException exception) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("동시 역할 변경 작업이 중단되었습니다.", exception);
				} finally {
					UserContext.clear();
				}
			});
		} catch (Throwable throwable) {
			return throwable;
		}
	}

	private Throwable changeRoleWithRequestBoundEntityManager(
		Long actorId,
		Long targetId,
		CountDownLatch bothActorsPreloaded,
		CountDownLatch waitFor,
		CountDownLatch signalAfterCompletion) {
		EntityManager entityManager = entityManagerFactory.createEntityManager();
		TransactionSynchronizationManager.bindResource(
			entityManagerFactory, new EntityManagerHolder(entityManager));
		try {
			UserContext.set(new UserInfo(actorId));
			Member preloadedActor = memberRepository.findById(actorId).orElseThrow();
			assertThat(entityManager.contains(preloadedActor)).isTrue();
			bothActorsPreloaded.countDown();
			if (!bothActorsPreloaded.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
				throw new IllegalStateException("요청별 관리자 사전 로드 대기 시간이 초과되었습니다.");
			}
			if (waitFor != null && !waitFor.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
				throw new IllegalStateException("선행 권한 회수 완료 대기 시간이 초과되었습니다.");
			}

			memberAdminService.changeRole(
				actorId, targetId, MemberRole.MEMBER, "관리자 권한 회수");
			return null;
		} catch (Throwable throwable) {
			return throwable;
		} finally {
			if (signalAfterCompletion != null) {
				signalAfterCompletion.countDown();
			}
			UserContext.clear();
			TransactionSynchronizationManager.unbindResource(entityManagerFactory);
			entityManager.close();
		}
	}

	private Member createAdmin(String email) {
		Member member = createMember(email);
		member.changeRole(MemberRole.ADMIN);
		return memberRepository.saveAndFlush(member);
	}

	private Member createMember(String email) {
		return memberRepository.saveAndFlush(Member.builder()
			.email(email)
			.password("password")
			.nickname("역할 관리 회원")
			.build());
	}

	private void createCurrentHistory(Member member, String reason) {
		memberHistoryRepository.saveAndFlush(MemberHistory.openSystem(
			member, ChangeType.CREATE, reason, "TEST", LocalDateTime.now(ZoneOffset.UTC)));
	}

	private void changeRoleAs(Long actorId, Long targetId, MemberRole role, String reason) {
		try {
			UserContext.set(new UserInfo(actorId));
			memberAdminService.changeRole(actorId, targetId, role, reason);
		} finally {
			UserContext.clear();
		}
	}

	private List<MemberHistory> roleChangeHistories(Long memberId) {
		return memberHistoryRepository.findAll().stream()
			.filter(history -> history.getMemberId().equals(memberId))
			.filter(history -> history.getChangeType() == ChangeType.ROLE_CHANGE)
			.toList();
	}

	// 이력이 시각 순으로 빈틈없이 이어지고, 역할 변경 이력마다 앞 이력의 역할에서 실제로 바뀌었으며, 현재 이력이 최종 역할인지
	private void assertContinuousHistory(Long memberId, MemberRole finalRole) {
		List<MemberHistory> histories = memberHistoryRepository.findAll().stream()
			.filter(history -> history.getMemberId().equals(memberId))
			.sorted(Comparator.comparing(MemberHistory::getValidFrom))
			.toList();
		for (int index = 1; index < histories.size(); index++) {
			MemberHistory previous = histories.get(index - 1);
			MemberHistory current = histories.get(index);
			assertThat(previous.getValidTo()).isEqualTo(current.getValidFrom());
			assertThat(current.getRole()).isNotEqualTo(previous.getRole());
		}
		assertThat(histories.getLast().getValidTo()).isEqualTo(HistoryConstants.FOREVER);
		assertThat(histories.getLast().getRole()).isEqualTo(finalRole);
	}

	private Cookie session(Member member) {
		String sessionId = "member-role-management-" + member.getId();
		sessionRedisRepository.save(sessionId, member.getId());
		sessionIds.add(sessionId);
		return new Cookie("SESSION_ID", sessionId);
	}

	private MockHttpServletResponse changeRoleByApi(Cookie session, Long targetId, String role) throws Exception {
		return call(patch("/api/v1/admin/members/{memberId}/role", targetId)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"role\":\"" + role + "\",\"reason\":\"역할 변경\"}"), session);
	}

	private MockHttpServletResponse callAdminApi(Cookie session) throws Exception {
		return call(get("/api/v1/admin/common-code-groups"), session);
	}

	private MockHttpServletResponse call(MockHttpServletRequestBuilder request, Cookie session) throws Exception {
		return mvc.perform(request.cookie(session)).andReturn().getResponse();
	}

	private void assertCurrentRole(Cookie session, String role) throws Exception {
		MockHttpServletResponse response = call(get("/api/v1/auth/me"), session);
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(mapper.readTree(response.getContentAsString()).at("/data/role").asString()).isEqualTo(role);
	}

	private void assertRejected(MockHttpServletResponse response, int status, String code) throws Exception {
		assertThat(response.getStatus()).isEqualTo(status);
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo(code);
	}

	private record RoleChange(Long actorId, MemberRole role) {
	}
}
