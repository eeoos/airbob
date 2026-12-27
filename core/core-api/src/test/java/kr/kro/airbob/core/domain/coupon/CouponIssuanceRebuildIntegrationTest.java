package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.LongStream;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.coupon.CouponRebuildRejection.Reason;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssuePublisher;
import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssueSavingProgress;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueLookup;
import kr.kro.airbob.core.domain.coupon.redis.CouponRebuildStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.PromotionFixture;
import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 잃은 발급 기록의 재건
 * 저장된 발급, 격리 기록, 저장 소비자의 진행을 함께 보므로 실제 MySQL, 쿠폰 전용 Redis, Kafka에서 확인
 * Redis를 죽이는 테스트가 있어 자기 Redis 컨테이너 사용
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
@EmbeddedKafka(partitions = 3, topics = {CouponIssueConfirmedV1.TOPIC,
	"COUPON_ISSUANCE.events.DLT"}, bootstrapServersProperty = "spring.kafka.bootstrap-servers", brokerProperties = "auto.create.topics.enable=false")
class CouponIssuanceRebuildIntegrationTest extends ContainerContextTest {

	private static final String SAVING_LISTENER = "coupon-issue-saving";
	private static final long COUPON = 1L;
	private static final long OTHER_COUPON = 2L;
	private static final long MISSING_MEMBER = 999_999L;
	private static final CouponRedisContainer REDIS_CONTAINER = new CouponRedisContainer();
	private static final CouponRedisFixture REDIS;

	static {
		REDIS_CONTAINER.start();
		REDIS = new CouponRedisFixture(REDIS_CONTAINER);
	}

	@Autowired
	private CouponIssuanceRebuildService rebuildService;
	@Autowired
	private CouponIssueSavingService savingService;
	@Autowired
	private CouponIssueSavingProgress savingProgress;
	@Autowired
	private CouponIssuePublisher publisher;
	@Autowired
	private CouponIssuanceStore store;
	@Autowired
	private KafkaListenerEndpointRegistry listeners;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@MockitoSpyBean
	private CouponRebuildStore rebuildStore;

	@DynamicPropertySource
	static void couponRedis(DynamicPropertyRegistry registry) {
		registry.add("coupon.redis.host", () -> REDIS_CONTAINER.properties().host());
		registry.add("coupon.redis.port", () -> REDIS_CONTAINER.properties().port());
	}

	@AfterAll
	static void stopRedis() {
		REDIS.close();
		REDIS_CONTAINER.stop();
	}

	@BeforeEach
	void setUp() {
		for (String table : List.of("coupon_issue_quarantine", "coupon_saved_count", "outbox", "member_coupon",
			"coupon")) {
			jdbc.update("DELETE FROM " + table);
		}
		insertMembersOnce();
		REDIS.clear();
		REDIS.markReady();
		// 새 브로커가 오프셋 토픽을 만드는 시간이 재건의 확인 제한 3초에 들지 않게 먼저 확인
		Awaitility.await().atMost(Duration.ofSeconds(30)).until(savingProgress::awaitSaved);
	}

	// 회원은 테스트가 바꾸지 않아 클래스마다 한 번만 넣음
	private void insertMembersOnce() {
		if (jdbc.queryForObject("SELECT COUNT(*) FROM member", Integer.class) > 0) {
			return;
		}
		jdbc.batchUpdate("""
			INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
			VALUES (?, '회원', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic', NOW(6))
			""", LongStream.rangeClosed(1, 2_500).mapToObj(id -> new Object[] {id}).toList());
	}

	@AfterEach
	void stopListeners() {
		listeners.getListenerContainers().forEach(MessageListenerContainer::stop);
	}

	@Nested
	@DisplayName("되살린 뒤의 판정")
	class JudgmentAfterRebuildTest {

		@Test
		@DisplayName("저장된 회원은 중복, 받은 적 없는 회원은 남은 재고만큼만 확정하고 모두 저장된다")
		void issuesOnlyRemainingStock() {
			openCampaign(COUPON, 100);
			saveIssues(COUPON, 1, 70);
			// 저장되지 못한 채 기록과 함께 사라지는 5건
			issueMembers(COUPON, 71, 75);
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(store.issue(COUPON, 70).result()).isEqualTo(Result.ALREADY_ISSUED);
			// 71번 회원은 발급이 사라졌으므로 다시 받음
			List<CouponIssueId> confirmed = issueMembers(COUPON, 71, 100);
			assertThat(store.issue(COUPON, 101).result()).isEqualTo(Result.SOLD_OUT);
			assertThat(savingService.save(confirmed)).isEmpty();
			assertThat(savedNumbers(COUPON)).containsExactlyElementsOf(
				LongStream.rangeClosed(1, 100).mapToObj(number -> (int)number).toList());
		}

		@Test
		@DisplayName("가운데 빈 번호부터 다시 주어 번호가 겹치지 않는다")
		void fillsNumberGapFirst() {
			openCampaign(COUPON, 3);
			List<CouponIssueId> issues = issueMembers(COUPON, 1, 3);
			savingService.save(List.of(issues.get(0), issues.get(2)));
			loseEveryRecord();

			rebuildService.rebuild();

			List<CouponIssueId> confirmed = issueMembers(COUPON, 4, 4);
			assertThat(confirmed).extracting(CouponIssueId::issueNumber).containsExactly(2);
			assertThat(store.issue(COUPON, 5).result()).isEqualTo(Result.SOLD_OUT);
			assertThat(savingService.save(confirmed)).isEmpty();
		}

		@Test
		@DisplayName("발급 정보는 저장된 설정과 발급 수, 빈 번호, 발급 종료까지 잃기 전과 같다")
		void restoresTheSameRecords() {
			openCampaign(COUPON, 2_000);
			List<CouponIssueId> issues = issueMembers(COUPON, 1, 1_500);
			savingService.save(issues.subList(0, 500));
			savingService.save(issues.subList(1_000, 1_500));
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(REDIS.campaign(COUPON)).containsEntry("total", "2000").containsEntry("last", "1500")
				.containsEntry("unsaved", "0").doesNotContainKey("closed");
			assertThat(REDIS.memberCount(COUPON)).isEqualTo(1_000);
			assertThat(REDIS.returned(COUPON)).hasSize(500).contains("501", "1000");
			assertThat(REDIS.ends()).containsOnlyKeys("1");
		}

		@Test
		@DisplayName("시작 전 캠페인은 재고 준비를 다시 하지 않아도 제시간에 총수량만큼 확정한다")
		void opensUpcomingCampaignOnTime() {
			Instant start = REDIS.time().plus(Duration.ofHours(1));
			Instant end = start.plus(Duration.ofHours(1));
			openCampaign(COUPON, 10);
			changePeriod(COUPON, start, end);
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(REDIS.campaign(COUPON)).containsEntry("start", CouponRedisFixture.micros(start))
				.containsEntry("end", CouponRedisFixture.micros(end));
			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.NOT_STARTED);
			REDIS.changeStart(COUPON, REDIS.time().minusSeconds(1));
			issueMembers(COUPON, 1, 10);
			assertThat(store.issue(COUPON, 11).result()).isEqualTo(Result.SOLD_OUT);
		}

		@Test
		@DisplayName("준비되지 않았거나 비활성이거나 종료된 캠페인은 되살리지 않고, 매진된 캠페인은 매진으로 답한다")
		void restoresOnlyListedCampaigns() {
			openCampaign(COUPON, 2);
			saveIssues(COUPON, 1, 2);
			openUnlistedCampaigns();
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(store.issue(COUPON, 5).result()).isEqualTo(Result.SOLD_OUT);
			for (long couponId = 2; couponId <= 4; couponId++) {
				assertThat(store.issue(couponId, 5).result()).isEqualTo(Result.DATABASE_REQUIRED);
			}
		}

		@Test
		@DisplayName("되살릴 캠페인이 하나도 없어도 기록 유실은 풀려, 이후에 준비한 캠페인이 열린다")
		void opensEvenWithoutCampaigns() {
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.DATABASE_REQUIRED);
		}
	}

	@Nested
	@DisplayName("격리된 발급")
	class QuarantinedIssueTest {

		@Test
		@DisplayName("재고를 차지하고 그 회원은 다시 받지 못하며, 저장되지 않은 수에 든다")
		void keepsStockOfQuarantinedIssue() {
			openCampaign(COUPON, 2);
			saveIssues(COUPON, 1, 1);
			CouponIssueId quarantined = quarantine(issueMembers(COUPON, MISSING_MEMBER, MISSING_MEMBER).getFirst(),
				CouponIssueQuarantineStatus.QUARANTINED);
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(store.issue(COUPON, 5).result()).isEqualTo(Result.SOLD_OUT);
			assertThat(store.issue(COUPON, MISSING_MEMBER).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(REDIS.campaign(COUPON)).containsEntry("unsaved", "1");
			assertThat(REDIS.waiting("pending")).isEmpty();
			// 되살린 기록으로 취소하면 재고가 돌아옴
			store.cancel(List.of(quarantined), true);
			assertThat(issueMembers(COUPON, 5, 5)).extracting(CouponIssueId::issueNumber).containsExactly(2);
		}

		@ParameterizedTest
		@EnumSource(names = {"CANCELING", "CANCELED"})
		@DisplayName("취소됐거나 취소 중인 발급은 받지 않은 것으로 되살려 번호를 다시 준다")
		void releasesStockOfCanceledIssue(CouponIssueQuarantineStatus status) {
			openCampaign(COUPON, 2);
			List<CouponIssueId> issues = issueMembers(COUPON, 1, 2);
			quarantine(issues.get(0), status);
			savingService.save(List.of(issues.get(1)));
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(issueMembers(COUPON, 1, 1)).extracting(CouponIssueId::issueNumber).containsExactly(1);
			assertThat(store.issue(COUPON, 3).result()).isEqualTo(Result.SOLD_OUT);
		}

		@ParameterizedTest
		@ValueSource(ints = {9, 3})
		@DisplayName("총수량을 넘거나 저장된 발급과 겹친 번호로 격리된 발급은 재고를 차지하지 않는다")
		void ignoresNumberWithoutStock(int issueNumber) {
			openCampaign(COUPON, 5);
			saveIssues(COUPON, 1, 3);
			quarantine(new CouponIssueId(COUPON, 4, issueNumber, REDIS.time()),
				CouponIssueQuarantineStatus.QUARANTINED);
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(REDIS.returned(COUPON)).isEmpty();
			assertThat(issueMembers(COUPON, 5, 6)).extracting(CouponIssueId::issueNumber).containsExactly(4, 5);
			assertThat(store.issue(COUPON, 7).result()).isEqualTo(Result.SOLD_OUT);
			assertThat(store.issue(COUPON, 4).result()).isEqualTo(Result.ALREADY_ISSUED);
		}

		@Test
		@DisplayName("이미 저장된 쿠폰이 있으면 격리 기록은 세지 않아, 그 기록을 취소해도 다시 받지 못한다")
		void prefersSavedCoupon() {
			openCampaign(COUPON, 5);
			CouponIssueId saved = saveIssues(COUPON, 1, 1).getFirst();
			quarantine(saved, CouponIssueQuarantineStatus.QUARANTINED);
			loseEveryRecord();

			rebuildService.rebuild();

			assertThat(REDIS.campaign(COUPON)).containsEntry("unsaved", "0").containsEntry("last", "1");
			store.cancel(List.of(saved), false);
			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
		}
	}

	@Nested
	@DisplayName("거절")
	class RejectionTest {

		@Test
		@DisplayName("발급 기록이 온전하면 거절하고 발급은 계속된다")
		void rejectsWhenNothingIsLost() {
			openCampaign(COUPON, 5);
			issueMembers(COUPON, 1, 1);
			openUnlistedCampaigns();
			for (long couponId = 2; couponId <= 4; couponId++) {
				REDIS.deleteCampaign(couponId);
			}

			assertRejected(Reason.NOTHING_TO_REBUILD);

			issueMembers(COUPON, 2, 2);
			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
		}

		@Test
		@DisplayName("멈춘 지 15초가 되기 전에는 거절하고, 적힌 시각이 없으면 부른 때부터 센다")
		void rejectsUntilInFlightIssuesAreSettled() {
			openCampaign(COUPON, 5);
			REDIS.clear();

			assertRejected(Reason.IN_FLIGHT_ISSUES_POSSIBLE);

			assertThat(REDIS.stops()).containsOnlyKeys("RECORDS_LOST");
			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.NOT_READY);
			REDIS.changeStopStart("RECORDS_LOST", REDIS.time().minusSeconds(14));
			assertRejected(Reason.IN_FLIGHT_ISSUES_POSSIBLE);
			REDIS.changeStopStart("RECORDS_LOST", REDIS.time().minusSeconds(15));
			rebuildService.rebuild();
			issueMembers(COUPON, 1, 1);
		}

		@Test
		@DisplayName("되살린 기록을 곧바로 다시 잃으면 15초를 새로 센다")
		void countsAgainAfterRebuild() {
			openCampaign(COUPON, 5);
			loseEveryRecord();
			markStopsAlerted();
			rebuildService.rebuild();
			REDIS.deleteReady();

			assertRejected(Reason.IN_FLIGHT_ISSUES_POSSIBLE);

			REDIS.markReady();
			loseCampaign(COUPON);
			markStopsAlerted();
			rebuildService.rebuild();
			REDIS.deleteCampaign(COUPON);

			assertRejected(Reason.IN_FLIGHT_ISSUES_POSSIBLE);
		}

		@Test
		@DisplayName("발행된 발급이 저장되기 전이면 거절하고, 저장된 뒤 다시 부르면 되살린다")
		void rejectsUntilPublishedIssuesAreSaved() throws Exception {
			openCampaign(COUPON, 1);
			CouponIssueId issueId = issueMembers(COUPON, 1, 1).getFirst();
			publisher.publish(issueId).get(10, TimeUnit.SECONDS);
			loseEveryRecord();

			assertRejected(Reason.UNSAVED_ISSUES_REMAIN);
			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.NOT_READY);

			// 재건하지 않아도 저장됨
			startListener();
			Awaitility.await().atMost(Duration.ofSeconds(30))
				.untilAsserted(() -> assertThat(savedNumbers(COUPON)).containsExactly(1));
			rebuildService.rebuild();
			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
		}

		@Test
		@DisplayName("격리를 풀어 저장을 기다리는 발급이 있으면 거절한다")
		void rejectsWhileSavingAgain() {
			openCampaign(COUPON, 5);
			quarantine(issueMembers(COUPON, 1, 1).getFirst(), CouponIssueQuarantineStatus.RETRYING);
			loseEveryRecord();

			assertRejected(Reason.UNSAVED_ISSUES_REMAIN);
			assertThat(store.issue(COUPON, 2).result()).isEqualTo(Result.NOT_READY);
		}

		@Test
		@DisplayName("되살릴 캠페인의 저장 대기가 남아 있으면 거절하고, 다른 캠페인의 저장 대기는 막지 않는다")
		void rejectsWhilePendingRemainsInTheCampaign() {
			openCampaign(COUPON, 5);
			openCampaign(OTHER_COUPON, 5);
			CouponIssueId waiting = issueMembers(COUPON, 1, 1).getFirst();
			issueMembers(OTHER_COUPON, 1, 1);
			loseCampaign(COUPON);

			assertRejected(Reason.UNSAVED_ISSUES_REMAIN);

			savingService.save(List.of(waiting));
			rebuildService.rebuild();
			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(REDIS.waiting("pending")).hasSize(1);
		}
	}

	@Nested
	@DisplayName("한 캠페인만 되살리기")
	class SingleCampaignTest {

		@Test
		@DisplayName("발급 정보가 없는 캠페인만 되살리고, 그동안 다른 캠페인은 계속 확정한다")
		void restoresOnlyTheMissingCampaign() {
			openCampaign(COUPON, 5);
			openCampaign(OTHER_COUPON, 100);
			saveIssues(COUPON, 1, 2);
			loseCampaign(COUPON);
			List<Result> otherResults = new ArrayList<>();
			whileLoading(COUPON, () -> {
				otherResults.add(store.issue(OTHER_COUPON, 1).result());
				assertThat(store.issue(COUPON, 5).result()).isEqualTo(Result.DATABASE_REQUIRED);
			});

			rebuildService.rebuild();

			assertThat(otherResults).containsExactly(Result.CONFIRMED);
			assertThat(store.issue(OTHER_COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(issueMembers(COUPON, 3, 3)).extracting(CouponIssueId::issueNumber).containsExactly(3);
		}

		@Test
		@DisplayName("확인하는 사이 발급 정보가 생겨 발급이 시작된 캠페인은 지우지 않는다")
		void keepsCampaignOpenedMeanwhile() {
			openCampaign(COUPON, 5);
			loseCampaign(COUPON);
			willAnswer(invocation -> {
				Object pending = invocation.callRealMethod();
				REDIS.createCampaign(COUPON, 5, REDIS.time().minusSeconds(1), REDIS.time().plusSeconds(60));
				issueMembers(COUPON, 1, 1);
				return pending;
			}).given(rebuildStore).hasPending(List.of(COUPON));

			rebuildService.rebuild();

			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(issueMembers(COUPON, 2, 2)).extracting(CouponIssueId::issueNumber).containsExactly(2);
		}

		@Test
		@DisplayName("15초는 되살릴 캠페인마다 센다")
		void waitsForEveryMissingCampaign() {
			openCampaign(COUPON, 5);
			openCampaign(OTHER_COUPON, 5);
			loseCampaign(OTHER_COUPON);
			REDIS.deleteCampaign(COUPON);

			assertRejected(Reason.IN_FLIGHT_ISSUES_POSSIBLE);

			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.DATABASE_REQUIRED);
		}
	}

	@Nested
	@DisplayName("도중에 끊기거나 겹칠 때")
	class InterruptionTest {

		@Test
		@DisplayName("되살리는 동안 모든 캠페인이 멈춰 있다")
		void keepsStoppedWhileLoading() {
			openCampaign(COUPON, 5);
			openCampaign(OTHER_COUPON, 5);
			saveIssues(OTHER_COUPON, 1, 1);
			loseEveryRecord();
			List<Result> results = new ArrayList<>();
			whileLoading(OTHER_COUPON, () -> {
				// COUPON은 이미 되살린 뒤
				results.add(store.issue(COUPON, 5).result());
				results.add(store.issue(OTHER_COUPON, 5).result());
			});

			rebuildService.rebuild();

			assertThat(results).containsExactly(Result.NOT_READY, Result.NOT_READY);
		}

		@Test
		@DisplayName("Redis가 도중에 죽으면 COUPON_ISSUANCE_UNAVAILABLE로 실패하고 멈춰 있다가, 다시 부르면 처음부터 되살린다")
		void restartsAfterRedisDies() {
			openCampaign(COUPON, 2_000);
			saveIssues(COUPON, 1, 600);
			saveIssues(COUPON, 601, 1_200);
			loseEveryRecord();
			AtomicBoolean killed = new AtomicBoolean();
			willAnswer(invocation -> {
				Object result = invocation.callRealMethod();
				if (killed.compareAndSet(false, true)) {
					REDIS_CONTAINER.killRedis();
				}
				return result;
			}).given(rebuildStore).loadIssues(eq(COUPON), anyList(), eq(true));
			try {
				assertThatThrownBy(rebuildService::rebuild).isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_ISSUANCE_UNAVAILABLE));
			} finally {
				REDIS_CONTAINER.startRedis();
			}
			Awaitility.await().atMost(Duration.ofSeconds(10)).ignoreExceptions()
				.until(() -> store.issue(COUPON, 1).result() == Result.NOT_READY);
			assertThat(REDIS.memberCount(COUPON)).isEqualTo(1_000);
			assertLockIsFree();

			rebuildService.rebuild();

			assertThat(REDIS.memberCount(COUPON)).isEqualTo(1_200);
			assertThat(store.issue(COUPON, 1_200).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(issueMembers(COUPON, 1_201, 1_201)).extracting(CouponIssueId::issueNumber)
				.containsExactly(1_201);
		}

		@Test
		@DisplayName("캠페인 두 개만 되살리다 실패하면 기록을 다 올린 캠페인만 열리고, 다시 부르면 나머지도 되살린다")
		void opensOnlyFullyLoadedCampaign() {
			for (long couponId : new long[] {COUPON, OTHER_COUPON}) {
				openCampaign(couponId, 5);
				saveIssues(couponId, 1, 1);
				loseCampaign(couponId);
			}
			willThrow(new IllegalStateException("stopped")).willCallRealMethod().given(rebuildStore)
				.loadIssues(eq(OTHER_COUPON), anyList(), eq(true));

			assertThatThrownBy(rebuildService::rebuild).isInstanceOf(IllegalStateException.class);

			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
			issueMembers(COUPON, 2, 2);
			assertThat(store.issue(OTHER_COUPON, 2).result()).isEqualTo(Result.DATABASE_REQUIRED);
			rebuildService.rebuild();
			assertThat(store.issue(OTHER_COUPON, 1).result()).isEqualTo(Result.ALREADY_ISSUED);
			issueMembers(OTHER_COUPON, 2, 2);
		}

		@Test
		@DisplayName("앞선 재건이 올리다 만 기록은 지우고, 그 뒤 취소된 발급의 번호를 다시 준다")
		void clearsRecordsLeftByFailedRebuild() {
			openCampaign(COUPON, 5);
			quarantine(issueMembers(COUPON, 1, 1).getFirst(), CouponIssueQuarantineStatus.QUARANTINED);
			loseEveryRecord();
			willThrow(new IllegalStateException("stopped")).willCallRealMethod().given(rebuildStore)
				.finishLoading(any(), anyBoolean(), anyInt(), anyInt(), anyInt());
			assertThatThrownBy(rebuildService::rebuild).isInstanceOf(IllegalStateException.class);
			assertThat(REDIS.memberCount(COUPON)).isEqualTo(1);
			jdbc.update("UPDATE coupon_issue_quarantine SET status = 'CANCELED'");

			rebuildService.rebuild();

			assertThat(issueMembers(COUPON, 1, 1)).extracting(CouponIssueId::issueNumber).containsExactly(1);
		}

		@Test
		@DisplayName("확인하는 사이 비활성이 된 캠페인은 되살리지 않는다")
		void skipsCampaignHiddenMeanwhile() {
			openCampaign(COUPON, 5);
			loseEveryRecord();
			willAnswer(invocation -> {
				jdbc.update("UPDATE coupon SET is_active = 0");
				return invocation.callRealMethod();
			}).given(rebuildStore).hasPending(List.of(COUPON));

			rebuildService.rebuild();

			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.DATABASE_REQUIRED);
		}

		@Test
		@DisplayName("도중에 올린 기록이 또 사라지면 회원이 빠진 채 열지 않고 실패한다")
		void failsWhenLoadedRecordsVanish() {
			openCampaign(COUPON, 2_000);
			saveIssues(COUPON, 1, 1_200);
			loseEveryRecord();
			AtomicBoolean vanished = new AtomicBoolean();
			willAnswer(invocation -> {
				Object result = invocation.callRealMethod();
				if (vanished.compareAndSet(false, true)) {
					REDIS.clear();
				}
				return result;
			}).given(rebuildStore).loadIssues(eq(COUPON), anyList(), eq(true));

			assertThatThrownBy(rebuildService::rebuild).isInstanceOf(IllegalStateException.class);

			assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.NOT_READY);
			assertThat(REDIS.campaign(COUPON)).isEmpty();
		}

		@Test
		@DisplayName("두 번을 동시에 부르면 하나만 되살리고 다른 하나는 거절한다")
		void runsOnlyOneRebuildAtOnce() throws Exception {
			openCampaign(COUPON, 100);
			saveIssues(COUPON, 1, 70);
			loseEveryRecord();
			CountDownLatch loading = new CountDownLatch(1);
			CountDownLatch rejected = new CountDownLatch(1);
			whileLoading(COUPON, () -> {
				loading.countDown();
				await(rejected);
			});

			CompletableFuture<Void> first = CompletableFuture.runAsync(rebuildService::rebuild);
			await(loading);
			try {
				assertRejected(Reason.ALREADY_RUNNING);
			} finally {
				rejected.countDown();
			}
			first.get(10, TimeUnit.SECONDS);

			issueMembers(COUPON, 71, 100);
			assertThat(store.issue(COUPON, 101).result()).isEqualTo(Result.SOLD_OUT);
			assertLockIsFree();
		}

		@Test
		@DisplayName("거절하거나 성공한 뒤에도 잠금이 남지 않아 바로 다시 부를 수 있다")
		void releasesLockAfterEveryCall() {
			openCampaign(COUPON, 5);
			assertRejected(Reason.NOTHING_TO_REBUILD);
			assertLockIsFree();
			loseEveryRecord();

			rebuildService.rebuild();

			assertLockIsFree();
			assertRejected(Reason.NOTHING_TO_REBUILD);
		}

		@Test
		@DisplayName("잠금을 쥔 DB 연결이 도중에 끊겨도 재건은 끝나고, 다음 재건을 막지 않는다")
		void finishesWhenLockConnectionDies() {
			openCampaign(COUPON, 5);
			loseEveryRecord();
			whileLoading(COUPON, () -> jdbc.execute(
				"KILL " + jdbc.queryForObject("SELECT IS_USED_LOCK('airbob:coupon-issuance-rebuild')", Long.class)));

			rebuildService.rebuild();

			issueMembers(COUPON, 1, 1);
			assertLockIsFree();
			assertRejected(Reason.NOTHING_TO_REBUILD);
		}

		@Test
		@DisplayName("이벤트를 끄는 중이면 끄기가 끝난 뒤에 되살려, 기다리는 사이 저장된 발급까지 담고 이벤트를 켤 때까지 발급하지 않는다")
		void loadsAfterPromotionIsTurnedOff() {
			openCampaign(COUPON, 5);
			CouponIssueId savedLate = issueMembers(COUPON, 1, 1).getFirst();
			loseEveryRecord();

			CompletableFuture<Void> rebuild = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.update("UPDATE promotion SET is_active = 0");
				CompletableFuture<Void> waiting = CompletableFuture.runAsync(rebuildService::rebuild);
				Awaitility.await().atMost(Duration.ofSeconds(10))
					.until(() -> waiting.isDone() || SharedContainers.hasLockWaits());
				assertThat(savingService.save(List.of(savedLate))).isEmpty();
				return waiting;
			});
			rebuild.orTimeout(20, TimeUnit.SECONDS).join();

			assertThat(store.find(COUPON, 1)).isEqualTo(CouponIssueLookup.SAVED);
			assertThat(store.issue(COUPON, 2).result()).isEqualTo(Result.ENDED);
		}

		@Test
		@DisplayName("되살리는 동안 바뀐 설정은 되살린 뒤에 저장되고, 앞서 바뀐 설정은 그 값으로 되살린다")
		void loadsLockedDatabaseValues() throws Exception {
			openCampaign(COUPON, 5);
			loseEveryRecord();
			CompletableFuture<Integer>[] change = new CompletableFuture[1];
			whileLoading(COUPON, () -> {
				change[0] = CompletableFuture.supplyAsync(
					() -> jdbc.update("UPDATE coupon SET total_quantity = 1 WHERE id = ?", COUPON));
				assertThatExceptionOfType(java.util.concurrent.TimeoutException.class)
					.isThrownBy(() -> change[0].get(500, TimeUnit.MILLISECONDS));
			});

			rebuildService.rebuild();

			assertThat(change[0].get(10, TimeUnit.SECONDS)).isEqualTo(1);
			assertThat(REDIS.campaign(COUPON)).containsEntry("total", "5");
		}
	}

	private void markStopsAlerted() {
		store.markStopsAlerted(store.observeStops());
	}

	/** 캠페인의 회원 기록을 올리기 시작할 때 한 번 끼어듦 */
	private void whileLoading(long couponId, Runnable action) {
		willAnswer(invocation -> {
			Object started = invocation.callRealMethod();
			action.run();
			return started;
		}).given(rebuildStore).startLoading(couponId);
	}

	private void assertRejected(Reason reason) {
		assertThatExceptionOfType(CoreException.class).isThrownBy(rebuildService::rebuild).satisfies(exception -> {
			assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_REBUILD_REJECTED);
			assertThat(exception.getData()).isEqualTo(new CouponRebuildRejection(reason));
		});
	}

	// 같은 연결은 잠금을 겹쳐 얻을 수 있어, 다시 부르는 것만으로는 남은 잠금이 드러나지 않음
	private void assertLockIsFree() {
		assertThat(jdbc.queryForObject("SELECT IS_FREE_LOCK('airbob:coupon-issuance-rebuild')", Integer.class))
			.isEqualTo(1);
	}

	private void openCampaign(long couponId, int total) {
		jdbc.update(
			"""
				INSERT INTO coupon (id, promotion_id, event_date, name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
				issue_end_at, usable_from, usable_until, stock_prepared_at, created_at, updated_at)
				VALUES (?, ?, '2026-01-01', '쿠폰', 'FIXED_AMOUNT', 1000, 1, ?, NOW(6), NOW(6), NOW(6), NOW(6) + INTERVAL 30 DAY, NOW(6),
				NOW(6), NOW(6))
				""",
			couponId, PromotionFixture.insert(jdbc), total);
		REDIS.createCampaign(couponId, total, REDIS.time().minus(Duration.ofHours(1)),
			REDIS.time().plus(Duration.ofHours(1)));
		changePeriod(couponId, Duration.ofHours(-1), Duration.ofHours(1));
	}

	/** 준비되지 않은 2번, 비활성인 3번, 종료된 4번 캠페인 */
	private void openUnlistedCampaigns() {
		for (long couponId = 2; couponId <= 4; couponId++) {
			openCampaign(couponId, 2);
		}
		jdbc.update("UPDATE coupon SET stock_prepared_at = NULL WHERE id = 2");
		jdbc.update("UPDATE coupon SET is_active = 0 WHERE id = 3");
		changePeriod(4, Duration.ofHours(-2), Duration.ofSeconds(-1));
	}

	private void changePeriod(long couponId, Duration untilStart, Duration untilEnd) {
		Instant now = REDIS.time();
		changePeriod(couponId, now.plus(untilStart), now.plus(untilEnd));
	}

	private void changePeriod(long couponId, Instant start, Instant end) {
		jdbc.update("UPDATE coupon SET issue_start_at = ?, issue_end_at = ? WHERE id = ?",
			LocalDateTime.ofInstant(start, ZoneOffset.UTC), LocalDateTime.ofInstant(end, ZoneOffset.UTC), couponId);
	}

	private List<CouponIssueId> issueMembers(long couponId, long firstMember, long lastMember) {
		return LongStream.rangeClosed(firstMember, lastMember)
			.mapToObj(member -> store.issue(couponId, member).issueId()
				.orElseThrow(() -> new AssertionError("not confirmed: member " + member)))
			.toList();
	}

	private List<CouponIssueId> saveIssues(long couponId, long firstMember, long lastMember) {
		List<CouponIssueId> issues = issueMembers(couponId, firstMember, lastMember);
		assertThat(savingService.save(issues)).isEmpty();
		return issues;
	}

	private CouponIssueId quarantine(CouponIssueId issueId, CouponIssueQuarantineStatus status) {
		jdbc.update("""
			INSERT INTO coupon_issue_quarantine (coupon_id, member_id, issue_number, issued_at, cause, status,
			quarantined_at) VALUES (?, ?, ?, ?, 'MEMBER_NOT_FOUND', ?, NOW(6))
			""", issueId.couponId(), issueId.memberId(), issueId.issueNumber(),
			LocalDateTime.ofInstant(issueId.issuedAt(), ZoneOffset.UTC), status.name());
		store.quarantine(issueId);
		return issueId;
	}

	/** 기록을 통째로 잃고 15초가 지난 상태 */
	private void loseEveryRecord() {
		REDIS.clear();
		store.observeStops();
		REDIS.changeStopStart("RECORDS_LOST", REDIS.time().minusSeconds(15));
	}

	/** 한 캠페인의 발급 정보만 잃고 15초가 지난 상태 */
	private void loseCampaign(long couponId) {
		REDIS.deleteCampaign(couponId);
		store.recordCampaignMissing(couponId, REDIS.time().plus(Duration.ofHours(1)));
		REDIS.changeStopStart("CAMPAIGN_RECORDS_MISSING:" + couponId, REDIS.time().minusSeconds(15));
	}

	private void startListener() {
		MessageListenerContainer container = listeners.getListenerContainer(SAVING_LISTENER);
		container.start();
		ContainerTestUtils.waitForAssignment(container, 3);
	}

	private List<Integer> savedNumbers(long couponId) {
		return jdbc.queryForList("SELECT issue_number FROM member_coupon WHERE coupon_id = ? ORDER BY issue_number",
			Integer.class, couponId);
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(exception);
		}
	}
}
