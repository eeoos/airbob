package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.core.domain.coupon.CouponIssuanceRebuildService;
import kr.kro.airbob.core.domain.coupon.CouponIssueCancelService;
import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineService;
import kr.kro.airbob.core.domain.coupon.CouponIssueRepublishService;
import kr.kro.airbob.core.domain.coupon.CouponIssueSaver;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueLookup;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockS3;
import kr.kro.airbob.testsupport.PromotionFixture;
import tools.jackson.databind.JsonNode;

/**
 * 격리 목록, 다시 저장, 발급 취소 명세의 HTTP 계약
 * 저장 소비자까지 이어지는 결과를 보므로 실제 MySQL, 쿠폰 전용 Redis, Kafka에서 확인
 * Redis를 죽이는 테스트가 있어 자기 Redis 컨테이너 사용
 */
@DisplayName("쿠폰 격리 발급 처리 명세의 HTTP·MySQL·Redis·Kafka 계약")
@EmbeddedKafka(partitions = 3, topics = {CouponIssueConfirmedV1.TOPIC,
	"COUPON_ISSUANCE.events.DLT"}, bootstrapServersProperty = "spring.kafka.bootstrap-servers", brokerProperties = "auto.create.topics.enable=false")
@MockS3
class CouponIssueQuarantineApiIntegrationTest extends CouponApiScenarioSupport {

	private static final String QUARANTINES = "/api/v1/admin/coupon-issuance/quarantines";
	private static final String REBUILD = "/api/v1/admin/coupon-issuance/rebuild";
	private static final long COUPON = 1L;
	private static final long MISSING_MEMBER = 999_999L;
	private static final CouponRedisContainer REDIS_CONTAINER = new CouponRedisContainer();
	private static final CouponRedisFixture REDIS;

	static {
		REDIS_CONTAINER.start();
		REDIS = new CouponRedisFixture(REDIS_CONTAINER);
	}

	@Autowired
	private CouponIssueQuarantineService quarantineService;
	@Autowired
	private CouponIssueRepublishService republishService;
	@Autowired
	private CouponIssueCancelService cancelService;
	@Autowired
	private CouponIssuanceRebuildService rebuildService;
	@MockitoSpyBean
	private CouponIssuanceStore store;
	@MockitoSpyBean
	private CouponIssueSaver saver;
	@Autowired
	private KafkaListenerEndpointRegistry listeners;

	@DynamicPropertySource
	static void couponRedis(DynamicPropertyRegistry registry) {
		registerCouponRedis(registry, REDIS_CONTAINER);
	}

	@Override
	CouponRedisFixture redis() {
		return REDIS;
	}

	@AfterAll
	static void stopRedis() {
		REDIS.close();
		REDIS_CONTAINER.stop();
	}

	@BeforeEach
	void useKafkaAndRealTime() {
		jdbc.update("DELETE FROM outbox");
		willCallRealMethod().given(publisher).publish(any());
		// 고정한 시각도 지워져 Redis의 실제 시각 사용
		REDIS.clear();
		REDIS.markReady();
	}

	@AfterEach
	void stopListeners() {
		listeners.getListenerContainers().forEach(MessageListenerContainer::stop);
	}

	@Nested
	@DisplayName("격리 목록")
	class GetQuarantinesTest {

		@Test
		@DisplayName("지금 격리된 것만 걸러 최근에 격리된 것부터 원인과 함께 보여 준다")
		void filtersUnprocessedQuarantines() {
			openCampaign(100);
			CouponIssueId canceled = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			changeStatus(canceled, "CANCELED");
			CouponIssueId missingMember = quarantine(confirm(MISSING_MEMBER + 1),
				CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			CouponIssueId conflicted = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.NUMBER_CONFLICT);

			Response response = getQuarantines("?status=QUARANTINED");

			assertThat(response.status()).isEqualTo(200);
			assertThat(ids(response, "member_id")).containsExactly(conflicted.memberId(), missingMember.memberId());
			assertThat(texts(response, "cause")).containsExactly("NUMBER_CONFLICT", "MEMBER_NOT_FOUND");
			JsonNode first = response.data().at("/infos/0");
			assertThat(first.get("id").asLong()).isEqualTo(quarantineId(conflicted));
			assertThat(first.get("coupon_id").asLong()).isEqualTo(COUPON);
			assertThat(first.get("issue_number").asInt()).isEqualTo(conflicted.issueNumber());
			assertThat(first.get("status").asString()).isEqualTo("QUARANTINED");
			assertThat(first.get("cancel_reason").isNull()).isTrue();
			assertThat(Instant.parse(first.get("quarantined_at").asString())).isEqualTo(
				jdbc.queryForObject("SELECT quarantined_at FROM coupon_issue_quarantine WHERE id = ?",
					LocalDateTime.class, quarantineId(conflicted)).toInstant(ZoneOffset.UTC));
		}

		@Test
		@DisplayName("거르지 않으면 모든 처리 상태가 나온다")
		void showsEveryStatusWithoutFilter() {
			openCampaign(100);
			List<String> statuses = List.of("QUARANTINED", "RETRYING", "SAVED", "CANCELING", "CANCELED");
			for (int index = 0; index < statuses.size(); index++) {
				CouponIssueId issueId = quarantine(confirm(MISSING_MEMBER + index),
					CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
				changeStatus(issueId, statuses.get(index));
			}

			assertThat(texts(getQuarantines(""), "status")).containsExactlyElementsOf(statuses.reversed());
			for (String status : statuses) {
				assertThat(texts(getQuarantines("?status=" + status), "status")).containsExactly(status);
			}
		}

		@Test
		@DisplayName("같은 시각에 격리된 것이 있어도 커서로 빠짐없이 한 번씩 이어진다")
		void continuesWithCursor() {
			openCampaign(100);
			for (int index = 0; index < 5; index++) {
				quarantine(confirm(MISSING_MEMBER + index), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			}
			// 앞의 세 건은 같은 시각, 뒤의 두 건은 그보다 이른 시각
			jdbc.update("UPDATE coupon_issue_quarantine SET quarantined_at = '2026-12-01 00:00:00.123456'");
			jdbc.update("""
				UPDATE coupon_issue_quarantine SET quarantined_at = '2026-11-30' WHERE member_id >= ?
				""", MISSING_MEMBER + 3);

			Response first = getQuarantines("?size=2&status=QUARANTINED");
			Response second = getQuarantines("?size=2&status=QUARANTINED&cursor=" + nextCursor(first));
			Response last = getQuarantines("?size=2&status=QUARANTINED&cursor=" + nextCursor(second));

			assertThat(ids(first, "member_id")).containsExactly(MISSING_MEMBER + 2, MISSING_MEMBER + 1);
			assertThat(ids(second, "member_id")).containsExactly(MISSING_MEMBER, MISSING_MEMBER + 4);
			assertThat(ids(last, "member_id")).containsExactly(MISSING_MEMBER + 3);
			assertThat(last.data().at("/page_info/has_next").asBoolean()).isFalse();
		}
	}

	@Nested
	@DisplayName("다시 저장")
	class RetryTest {

		@Test
		@DisplayName("원인을 고치고 다시 저장하면 그 회원의 쿠폰함에 한 장 나온다")
		void savesIssueWithFixedCause() {
			openCampaign(100);
			startListener();
			CouponIssueId issueId = quarantineByConsumer(MISSING_MEMBER);
			insertMember(MISSING_MEMBER, "MEMBER");

			assertThat(retry(quarantineId(issueId)).outcome()).isEqualTo("200/");

			awaitStatus(issueId, "SAVED");
			assertThat(ownedCount(MISSING_MEMBER)).isEqualTo(1);
			await().atMost(Duration.ofSeconds(10))
				.untilAsserted(() -> assertThat(REDIS.waiting("pending")).isEmpty());
			assertThat(store.find(COUPON, MISSING_MEMBER)).isEqualTo(CouponIssueLookup.SAVED);
		}

		@Test
		@DisplayName("100장 가운데 99건이 저장되고 한 건이 격리돼 있으면 관리자의 회차 조회에서 saved_count는 99이고, 다시 저장되면 100이다")
		void countsQuarantinedIssueAfterItIsSaved() {
			openCampaign(100);
			startListener();
			CouponIssueId issueId = quarantineByConsumer(MISSING_MEMBER);
			saveIssues(99);
			assertSavedCount(99);

			insertMember(MISSING_MEMBER, "MEMBER");
			assertThat(retry(quarantineId(issueId)).outcome()).isEqualTo("200/");
			awaitStatus(issueId, "SAVED");

			assertSavedCount(100);
		}

		/** 관리자의 회차 조회에 나오는 저장된 발급 수, 회차의 날짜는 테스트를 돌리는 날 */
		private void assertSavedCount(int expected) {
			String eventDate = jdbc.queryForObject("SELECT event_date FROM coupon WHERE id = ?", String.class, COUPON);
			Response response = getCoupons(promotionOf(COUPON), "?from=" + eventDate + "&to=" + eventDate);
			assertThat(response.status()).isEqualTo(200);
			assertThat(ids(response, "id")).containsExactly(COUPON);
			assertThat(response.data().at("/infos/0/saved_count").asInt(-1)).isEqualTo(expected);
		}

		@Test
		@DisplayName("그사이 매진되고 발급 기간이 끝났어도 다시 저장한다")
		void savesIssueAfterCampaignEnded() {
			openCampaign(1);
			startListener();
			CouponIssueId issueId = quarantineByConsumer(MISSING_MEMBER);
			assertThat(store.issue(COUPON, MEMBER).result()).isEqualTo(Result.SOLD_OUT);
			endCampaign();
			insertMember(MISSING_MEMBER, "MEMBER");

			assertThat(retry(quarantineId(issueId)).outcome()).isEqualTo("200/");

			awaitStatus(issueId, "SAVED");
			assertThat(ownedCount(MISSING_MEMBER)).isEqualTo(1);
		}

		@Test
		@DisplayName("원인이 남았으면 같은 식별자로 다시 격리하고 새로 알리며, 다른 회원의 발급은 계속 저장한다")
		void quarantinesAgainWhenCauseRemains() {
			openCampaign(100);
			startListener();
			CouponIssueId issueId = quarantineByConsumer(MISSING_MEMBER);
			long quarantineId = quarantineId(issueId);
			assertThat(alertCount()).isEqualTo(1);

			assertThat(retry(quarantineId).outcome()).isEqualTo("200/");
			publisher.publish(confirm(MEMBER));

			await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
				assertThat(alertCount()).isEqualTo(2);
				assertThat(REDIS.waiting("pending")).isEmpty();
				assertThat(ownedCount(MEMBER)).isEqualTo(1);
			});
			Response response = getQuarantines("");
			assertThat(ids(response, "id")).containsExactly(quarantineId);
			assertThat(texts(response, "status")).containsExactly("QUARANTINED");
			assertThat(store.issue(COUPON, OTHER).result()).isEqualTo(Result.CONFIRMED);
		}

		@Test
		@DisplayName("오래전에 확정된 발급을 다시 저장해도 저장이 밀린 것으로 보지 않아 발급이 멈추지 않는다")
		void doesNotStopIssuing() {
			openCampaign(100);
			acknowledgeWithoutSaving();
			CouponIssueId issueId = quarantineOldIssue(MISSING_MEMBER);

			assertThat(retry(quarantineId(issueId)).outcome()).isEqualTo("200/");

			assertThat(REDIS.waiting("pending")).containsExactly(issueId.toValue());
			assertThat(store.issue(COUPON, MEMBER).result()).isEqualTo(Result.CONFIRMED);
		}

		@Test
		@DisplayName("브로커가 받으면 5분 동안 다시 발행하지 않고, 5분이 지나도 저장되지 않았으면 다시 발행한다")
		void postponesNextPublicationAfterAcknowledgement() {
			openCampaign(100);
			acknowledgeWithoutSaving();
			CouponIssueId issueId = quarantineOldIssue(MISSING_MEMBER);

			retry(quarantineId(issueId));
			republishService.republishRetrying();

			then(publisher).should().publish(issueId);
			assertThat(Duration.between(Instant.now(), nextPublishAt(issueId)))
				.isBetween(Duration.ofSeconds(280), Duration.ofSeconds(300));
			changeNextPublishAt(issueId, Instant.now().minusSeconds(1));
			republishService.republishRetrying();
			then(publisher).should(times(2)).publish(issueId);
		}

		@Test
		@DisplayName("브로커가 받지 못해도 200이고, 다음 주기에 다시 발행하며 처음 기다리기 시작한 시각을 유지한다")
		void republishesOnNextRunWhenBrokerRejects() {
			openCampaign(100);
			acknowledgeWithoutSaving();
			CouponIssueId issueId = quarantineOldIssue(MISSING_MEMBER);
			willReturn(CompletableFuture.failedFuture(new KafkaException("no metadata")))
				.willReturn(CompletableFuture.completedFuture(null)).given(publisher).publish(issueId);

			assertThat(retry(quarantineId(issueId)).outcome()).isEqualTo("200/");

			assertThat(status(issueId)).isEqualTo("RETRYING");
			Instant waitingSince = REDIS.time().minusSeconds(20);
			REDIS.addPending(issueId.toValue(), waitingSince);
			republishService.republishRetrying();
			then(publisher).should(times(2)).publish(issueId);
			assertThat(REDIS.waitingSince(issueId.toValue())).isEqualTo(waitingSince);
			assertThat(nextPublishAt(issueId)).isAfter(Instant.now().plusSeconds(280));
		}

		@Test
		@DisplayName("쿠폰 Redis가 멈춰 있어도 200이고, 살아난 뒤 다음 주기에 발행한다")
		void republishesAfterRedisRecovers() {
			openCampaign(100);
			acknowledgeWithoutSaving();
			CouponIssueId issueId = quarantineOldIssue(MISSING_MEMBER);
			REDIS_CONTAINER.killRedis();
			try {
				assertThat(retry(quarantineId(issueId)).outcome()).isEqualTo("200/");
				assertThat(status(issueId)).isEqualTo("RETRYING");
			} finally {
				restartRedis();
			}

			republishService.republishRetrying();

			assertThat(REDIS.waiting("pending")).containsExactly(issueId.toValue());
			then(publisher).should().publish(issueId);
		}

		@Test
		@DisplayName("발행을 기다리는 사이 다시 격리됐다가 또 다시 저장을 요청한 발급은 미루지 않는다")
		void doesNotPostponeNewerRetry() {
			openCampaign(100);
			acknowledgeWithoutSaving();
			CouponIssueId issueId = quarantineOldIssue(MISSING_MEMBER);
			Instant requestedAgainAt = Instant.now().plusSeconds(30).truncatedTo(ChronoUnit.MICROS);
			willAnswer(invocation -> {
				changeNextPublishAt(issueId, requestedAgainAt);
				return CompletableFuture.completedFuture(null);
			}).given(publisher).publish(issueId);

			retry(quarantineId(issueId));

			assertThat(nextPublishAt(issueId)).isEqualTo(requestedAgainAt);
		}

		@Test
		@DisplayName("앞서 보낸 메시지로 저장되는 순간과 겹쳐도 저장 대기에 남지 않는다")
		void doesNotLeaveSavedIssueWaiting() throws Exception {
			openCampaign(100);
			acknowledgeWithoutSaving();
			insertMember(MISSING_MEMBER, "MEMBER");
			CouponIssueId issueId = quarantineOldIssue(MISSING_MEMBER);
			retry(quarantineId(issueId));
			changeNextPublishAt(issueId, Instant.now().minusSeconds(1));
			AtomicReference<CompletableFuture<Void>> saving = new AtomicReference<>();
			willAnswer(invocation -> {
				saving.set(CompletableFuture.runAsync(() -> savingService.save(List.of(issueId))));
				// 저장이 먼저 끝나면 이미 저장된 발급을 저장 대기에 넣게 됨
				assertThatExceptionOfType(TimeoutException.class)
					.isThrownBy(() -> saving.get().get(500, TimeUnit.MILLISECONDS));
				return invocation.callRealMethod();
			}).given(store).waitForSave(List.of(issueId));

			republishService.republishRetrying();

			saving.get().get(10, TimeUnit.SECONDS);
			assertThat(status(issueId)).isEqualTo("SAVED");
			assertThat(REDIS.waiting("pending")).isEmpty();
		}

		@ParameterizedTest
		@ValueSource(strings = {"RETRYING", "SAVED"})
		@DisplayName("격리된 발급의 사본을 건너뛰는 사이 다시 저장을 요청했거나 저장까지 됐으면 저장 대기에서 지우지 않는다")
		void keepsWaitingWhenRetriedBeforeCleanup(String status) {
			openCampaign(100);
			acknowledgeWithoutSaving();
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			willAnswer(invocation -> {
				Object skipped = invocation.callRealMethod();
				// 같은 스레드에서 부르면 소비자의 트랜잭션에 합쳐짐
				CompletableFuture.runAsync(() -> {
					republishService.retry(quarantineId(issueId));
					changeStatus(issueId, status);
				}).join();
				return skipped;
			}).given(saver).save(List.of(issueId));

			savingService.save(List.of(issueId));

			assertThat(status(issueId)).isEqualTo(status);
			assertThat(REDIS.waiting("pending")).containsExactly(issueId.toValue());
		}

		@Test
		@DisplayName("격리하며 저장 대기에서 지우는 순간과 다시 저장이 겹쳐도 저장 대기에 남는다")
		void keepsWaitingWhenRetriedDuringCleanup() throws Exception {
			openCampaign(100);
			acknowledgeWithoutSaving();
			AtomicReference<CompletableFuture<Void>> retrying = new AtomicReference<>();
			willAnswer(invocation -> {
				CouponIssueId issueId = invocation.getArgument(0);
				retrying.set(CompletableFuture.runAsync(() -> republishService.retry(quarantineId(issueId))));
				// 다시 저장이 먼저 끝나면 새로 넣은 저장 대기를 지우게 됨
				assertThatExceptionOfType(TimeoutException.class)
					.isThrownBy(() -> retrying.get().get(500, TimeUnit.MILLISECONDS));
				return invocation.callRealMethod();
			}).given(store).quarantine(any());

			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);

			retrying.get().get(10, TimeUnit.SECONDS);
			assertThat(status(issueId)).isEqualTo("RETRYING");
			assertThat(REDIS.waiting("pending")).containsExactly(issueId.toValue());
		}
	}

	@Nested
	@DisplayName("발급 취소")
	class CancelTest {

		@Test
		@DisplayName("매진된 캠페인의 격리 발급을 취소하면 한 명만 더 받고, 사유와 함께 취소됨으로 나온다")
		void returnsStockOfCanceledIssue() {
			openCampaign(100);
			saveIssues(99);
			CouponIssueId issueId = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			acknowledgeWithoutSaving();
			assertThat(issue(MEMBER, COUPON).outcome()).isEqualTo("409/CP002");

			assertThat(cancel(quarantineId(issueId), "없는 회원").outcome()).isEqualTo("200/");

			assertThat(issue(MEMBER, COUPON).status()).isEqualTo(201);
			assertThat(issue(OTHER, COUPON).outcome()).isEqualTo("409/CP002");
			JsonNode canceled = getQuarantines("").data().at("/infos/0");
			assertThat(canceled.get("status").asString()).isEqualTo("CANCELED");
			assertThat(canceled.get("cancel_reason").asString()).isEqualTo("없는 회원");
		}

		@Test
		@DisplayName("가운데 번호가 격리됐거나 취소돼 비어 있으면 나머지 99건이 저장됐어도 회원 상세에 OPEN으로 나오고, 채워지면 SOLD_OUT이다")
		void showsCampaignAsOpenUntilEveryNumberIsSaved() {
			moveTo(REDIS.time());
			openCampaign(100);
			saveIssues(49);
			CouponIssueId issueId = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			saveIssues(50);
			assertShownStatus("OPEN");

			assertThat(cancel(quarantineId(issueId), "없는 회원").outcome()).isEqualTo("200/");
			assertShownStatus("OPEN");

			saveIssues(1);
			assertShownStatus("SOLD_OUT");
		}

		private void assertShownStatus(String status) {
			assertThat(todayCoupon(promotionOf(COUPON)).at("/issuance_status").asString()).isEqualTo(status);
		}

		@Test
		@DisplayName("저장된 발급과 번호가 겹친 발급을 취소하면 재고가 늘지 않는다")
		void doesNotReturnNumberOfSavedIssue() {
			openCampaign(100);
			saveIssues(100);
			CouponIssueId issueId = quarantineWithNumber(MEMBER, 1, CouponIssueQuarantineCause.NUMBER_CONFLICT);

			assertThat(cancel(quarantineId(issueId), "번호 겹침").outcome()).isEqualTo("200/");

			assertThat(issue(OTHER, COUPON).outcome()).isEqualTo("409/CP002");
			assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.NOT_ISSUED);
		}

		@Test
		@DisplayName("Redis의 총수량이 DB보다 커서 총수량을 넘은 번호를 취소하면 재고가 늘지 않는다")
		void doesNotReturnNumberOverTotal() {
			openCampaign(1);
			saveIssues(1);
			REDIS.changeTotal(COUPON, 2);
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.OVER_TOTAL_QUANTITY);
			assertThat(issueId.issueNumber()).isEqualTo(2);

			assertThat(cancel(quarantineId(issueId), "총수량 초과").outcome()).isEqualTo("200/");

			assertThat(status(issueId)).isEqualTo("CANCELED");
			assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.NOT_ISSUED);
			assertThat(store.issue(COUPON, OTHER).result()).isEqualTo(Result.SOLD_OUT);
		}

		@Test
		@DisplayName("번호가 겹친 격리 발급 둘을 차례로 취소하면 번호는 마지막에 한 번만 돌아온다")
		void returnsSharedNumberAfterLastCancellation() {
			openCampaign(1);
			CouponIssueId first = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			CouponIssueId second = quarantineWithNumber(MISSING_MEMBER + 1, 1,
				CouponIssueQuarantineCause.MEMBER_NOT_FOUND);

			cancel(quarantineId(first), "없는 회원");
			assertThat(store.issue(COUPON, MEMBER).result()).isEqualTo(Result.SOLD_OUT);
			cancel(quarantineId(second), "없는 회원");

			assertThat(confirm(MEMBER).issueNumber()).isEqualTo(1);
			assertThat(store.issue(COUPON, OTHER).result()).isEqualTo(Result.SOLD_OUT);
		}

		@Test
		@DisplayName("번호가 겹친 격리 발급 둘의 취소가 모두 도중에 멈췄다가 이어져도 번호는 한 번만 돌아온다")
		void returnsSharedNumberOnceWhenBothWereInterrupted() {
			openCampaign(1);
			CouponIssueId first = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			CouponIssueId second = quarantineWithNumber(MISSING_MEMBER + 1, 1,
				CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			// 첫 발급은 Redis까지 바뀐 뒤, 둘째 발급은 Redis가 바뀌기 전에 멈춤
			interruptAfterRedis();
			cancel(quarantineId(first), "없는 회원");
			interruptBeforeRedis();
			cancel(quarantineId(second), "없는 회원");
			assertThat(List.of(status(first), status(second))).containsOnly("CANCELING");
			resume();

			cancelService.finishCanceling();

			assertThat(List.of(status(first), status(second))).containsOnly("CANCELED");
			assertThat(confirm(MEMBER).issueNumber()).isEqualTo(1);
			assertThat(store.issue(COUPON, OTHER).result()).isEqualTo(Result.SOLD_OUT);
		}

		@Test
		@DisplayName("번호가 겹친 발급 둘을 함께 끝내는 사이 돌아온 번호가 다시 나가도 번호를 또 돌려주지 않는다")
		void returnsSharedNumberOnceWhileItIsIssuedAgain() {
			openCampaign(1);
			CouponIssueId first = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			CouponIssueId second = quarantineWithNumber(MISSING_MEMBER + 1, 1,
				CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			interruptBeforeRedis();
			cancel(quarantineId(first), "없는 회원");
			cancel(quarantineId(second), "없는 회원");
			willAnswer(invocation -> {
				Object canceled = invocation.callRealMethod();
				store.issue(COUPON, MEMBER);
				return canceled;
			}).given(store).cancel(anyList(), anyBoolean());

			cancelService.finishCanceling();

			assertThat(store.issue(COUPON, MEMBER).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(store.issue(COUPON, OTHER).result()).isEqualTo(Result.SOLD_OUT);
		}

		@Test
		@DisplayName("취소된 회원은 확인 API에서 NOT_ISSUED이고 다시 받을 수 있다")
		void letsCanceledMemberIssueAgain() {
			openCampaign(100);
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.NUMBER_CONFLICT);
			acknowledgeWithoutSaving();
			assertThat(issue(MEMBER, COUPON).outcome()).isEqualTo("409/CP003");

			cancel(quarantineId(issueId), "번호 겹침");

			assertThat(issueStatus(MEMBER, COUPON)).isEqualTo("NOT_ISSUED");
			assertThat(issue(MEMBER, COUPON).status()).isEqualTo(201);
		}

		@ParameterizedTest
		@ValueSource(strings = {"{}", "{\"reason\":null}", "{\"reason\":\"\"}", "{\"reason\":\" \u3000\"}"})
		@DisplayName("사유가 없거나 공백뿐이면 400(C001)과 reason 항목으로 거절하고 격리된 채 둔다")
		void rejectsMissingReason(String body) {
			openCampaign(100);
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.NUMBER_CONFLICT);

			Response response = requestCancel(ADMIN, quarantineId(issueId), body);

			assertThat(response.outcome()).isEqualTo("400/C001");
			assertThat(response.errorFields()).containsOnly("reason");
			assertThat(status(issueId)).isEqualTo("QUARANTINED");
			assertThat(issue(MEMBER, COUPON).outcome()).isEqualTo("409/CP003");
		}

		@Test
		@DisplayName("사유는 200자까지 받는다")
		void limitsReasonLength() {
			openCampaign(100);
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.NUMBER_CONFLICT);

			assertThat(cancel(quarantineId(issueId), "가".repeat(201)).outcome()).isEqualTo("400/C001");
			assertThat(status(issueId)).isEqualTo("QUARANTINED");
			assertThat(cancel(quarantineId(issueId), "가".repeat(200)).outcome()).isEqualTo("200/");
			assertThat(status(issueId)).isEqualTo("CANCELED");
		}

		@Test
		@DisplayName("쿠폰 Redis가 응답하지 않으면 503(CP012)이고 격리된 채 남으며, 살아난 뒤 다시 부르면 끝난다")
		void rejectsWhileRedisIsDown() {
			openCampaign(1);
			CouponIssueId issueId = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			REDIS_CONTAINER.killRedis();
			try {
				assertThat(cancel(quarantineId(issueId), "없는 회원").outcome()).isEqualTo("503/CP012");
				assertThat(status(issueId)).isEqualTo("QUARANTINED");
			} finally {
				restartRedis();
			}

			assertThat(cancel(quarantineId(issueId), "없는 회원").outcome()).isEqualTo("200/");
			assertThat(status(issueId)).isEqualTo("CANCELED");
		}

		@Test
		@DisplayName("Redis를 바꾸기 전에 멈춰도 200이고, 주기 작업이 취소를 끝내 번호가 돌아온다")
		void finishesCancellationInterruptedBeforeRedis() {
			openCampaign(1);
			CouponIssueId issueId = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			interruptBeforeRedis();

			assertThat(cancel(quarantineId(issueId), "없는 회원").outcome()).isEqualTo("200/");

			assertThat(status(issueId)).isEqualTo("CANCELING");
			assertThat(store.issue(COUPON, MEMBER).result()).isEqualTo(Result.SOLD_OUT);
			resume();
			cancelService.finishCanceling();
			assertThat(status(issueId)).isEqualTo("CANCELED");
			confirm(MEMBER);
		}

		@Test
		@DisplayName("Redis를 바꾼 뒤 멈췄으면 주기 작업이 끝내도 번호를 또 돌려주지 않는다")
		void returnsNumberOnceWhenInterruptedAfterRedis() {
			openCampaign(1);
			CouponIssueId issueId = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			interruptAfterRedis();

			assertThat(cancel(quarantineId(issueId), "없는 회원").outcome()).isEqualTo("200/");

			assertThat(status(issueId)).isEqualTo("CANCELING");
			confirm(MEMBER);
			resume();
			cancelService.finishCanceling();
			assertThat(status(issueId)).isEqualTo("CANCELED");
			assertThat(store.issue(COUPON, OTHER).result()).isEqualTo(Result.SOLD_OUT);
		}

		@Test
		@DisplayName("모든 캠페인을 재건하는 중에 이미 올린 캠페인의 발급을 취소해도 회원과 번호가 풀린다")
		void releasesStockWhileRebuildingEveryCampaign() {
			openCampaign(1);
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.NUMBER_CONFLICT);
			// 이 캠페인을 올린 뒤 다른 캠페인을 올리는 동안의 상태
			REDIS.deleteReady();

			assertThat(cancel(quarantineId(issueId), "번호 겹침").outcome()).isEqualTo("200/");

			REDIS.markReady();
			assertThat(store.issue(COUPON, MEMBER).result()).isEqualTo(Result.CONFIRMED);
		}

		private void interruptBeforeRedis() {
			willThrow(new CouponRedisRejectedException("stopped", null)).given(store).cancel(anyList(), anyBoolean());
		}

		private void interruptAfterRedis() {
			willAnswer(invocation -> {
				invocation.callRealMethod();
				throw new CouponRedisOutcomeUnknownException(new IllegalStateException("stopped"));
			}).given(store).cancel(anyList(), anyBoolean());
		}

		private void resume() {
			willCallRealMethod().given(store).cancel(anyList(), anyBoolean());
		}
	}

	@Nested
	@DisplayName("지금 격리된 발급만 처리")
	class OnlyQuarantinedTest {

		@Test
		@DisplayName("다시 저장한 발급은 저장되기 전에도 뒤에도 409(CP018)이고 쿠폰은 한 장이다")
		void rejectsRetriedIssue() {
			openCampaign(100);
			startListener();
			CouponIssueId issueId = quarantineByConsumer(MISSING_MEMBER);
			insertMember(MISSING_MEMBER, "MEMBER");
			willReturn(CompletableFuture.failedFuture(new KafkaException("no metadata"))).willCallRealMethod()
				.given(publisher).publish(issueId);
			assertThat(retry(quarantineId(issueId)).outcome()).isEqualTo("200/");

			assertBothRejected(quarantineId(issueId), "409/CP018");
			assertThat(status(issueId)).isEqualTo("RETRYING");
			republishService.republishRetrying();
			awaitStatus(issueId, "SAVED");

			assertBothRejected(quarantineId(issueId), "409/CP018");
			assertThat(status(issueId)).isEqualTo("SAVED");
			assertThat(ownedCount(MISSING_MEMBER)).isEqualTo(1);
		}

		@Test
		@DisplayName("취소한 발급을 다시 취소하거나 저장하면 409(CP018)이고 재고는 한 번만 돌아온다")
		void rejectsCanceledIssue() {
			openCampaign(100);
			saveIssues(99);
			insertMember(MISSING_MEMBER, "MEMBER");
			CouponIssueId issueId = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			assertThat(cancel(quarantineId(issueId), "없는 회원").outcome()).isEqualTo("200/");

			assertBothRejected(quarantineId(issueId), "409/CP018");

			acknowledgeWithoutSaving();
			assertThat(issue(MEMBER, COUPON).status()).isEqualTo(201);
			assertThat(issue(OTHER, COUPON).outcome()).isEqualTo("409/CP002");
			assertThat(ownedCount(MISSING_MEMBER)).isZero();
			assertThat(jdbc.queryForObject("SELECT cancel_reason FROM coupon_issue_quarantine", String.class))
				.isEqualTo("없는 회원");
		}

		@Test
		@DisplayName("취소가 도중에 끊긴 발급은 409(CP018)이고, 주기 작업이 취소를 끝내면 한 명만 더 받는다")
		void rejectsCancelingIssue() {
			openCampaign(100);
			saveIssues(99);
			CouponIssueId issueId = quarantine(confirm(MISSING_MEMBER), CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
			changeStatus(issueId, "CANCELING");

			assertBothRejected(quarantineId(issueId), "409/CP018");

			cancelService.finishCanceling();
			assertThat(status(issueId)).isEqualTo("CANCELED");
			confirm(MEMBER);
			assertThat(store.issue(COUPON, OTHER).result()).isEqualTo(Result.SOLD_OUT);
		}

		@Test
		@DisplayName("격리 목록에 없는 식별자는 404(CP017)로 거절한다")
		void rejectsUnknownId() {
			assertBothRejected(999_999, "404/CP017");
		}

		@Test
		@DisplayName("다시 저장과 취소를 동시에 요청하면 하나만 받아들이고, 결과는 받아들인 쪽을 따른다")
		void acceptsOnlyOneOfRetryAndCancel() throws Exception {
			openCampaign(100);
			startListener();
			for (long member = MISSING_MEMBER; member < MISSING_MEMBER + 5; member++) {
				CouponIssueId issueId = quarantineByConsumer(member);
				long quarantineId = quarantineId(issueId);
				insertMember(member, "MEMBER");
				CompletableFuture<Response> canceling = CompletableFuture
					.supplyAsync(() -> cancel(quarantineId, "동시 요청"));
				Response retried = retry(quarantineId);
				Response canceled = canceling.get(20, TimeUnit.SECONDS);

				assertThat(List.of(retried.outcome(), canceled.outcome()))
					.containsExactlyInAnyOrder("200/", "409/CP018");
				awaitStatus(issueId, retried.status() == 200 ? "SAVED" : "CANCELED");
				assertThat(ownedCount(member)).isEqualTo(retried.status() == 200 ? 1 : 0);
			}
		}

		private void assertBothRejected(long quarantineId, String outcome) {
			assertThat(retry(quarantineId).outcome()).isEqualTo(outcome);
			assertThat(cancel(quarantineId, "다른 사유").outcome()).isEqualTo(outcome);
		}
	}

	@Nested
	@DisplayName("발급 기록을 잃은 동안")
	class LostRecordsTest {

		@Test
		@DisplayName("취소하고 재건하면 취소된 회원이 다시 받는다")
		void cancelsBeforeRebuild() {
			openCampaign(2);
			saveIssues(1);
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.NUMBER_CONFLICT);
			loseEveryRecord();

			assertThat(cancel(quarantineId(issueId), "번호 겹침").outcome()).isEqualTo("200/");
			rebuildService.rebuild();

			assertThat(status(issueId)).isEqualTo("CANCELED");
			assertThat(confirm(MEMBER).issueNumber()).isEqualTo(2);
			assertThat(store.issue(COUPON, OTHER).result()).isEqualTo(Result.SOLD_OUT);
		}

		@Test
		@DisplayName("다시 저장하고 재건하면 그 회원은 이미 받은 회원이고 쿠폰은 한 장이다")
		void retriesBeforeRebuild() {
			openCampaign(100);
			startListener();
			CouponIssueId issueId = quarantineByConsumer(MISSING_MEMBER);
			insertMember(MISSING_MEMBER, "MEMBER");
			loseEveryRecord();

			assertThat(retry(quarantineId(issueId)).outcome()).isEqualTo("200/");
			awaitStatus(issueId, "SAVED");
			await().atMost(Duration.ofSeconds(20)).ignoreExceptions().untilAsserted(rebuildService::rebuild);

			assertThat(store.issue(COUPON, MISSING_MEMBER).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(ownedCount(MISSING_MEMBER)).isEqualTo(1);
		}

		/** 기록을 통째로 잃고 15초가 지난 상태 */
		private void loseEveryRecord() {
			REDIS.clear();
			store.observeStops();
			REDIS.changeStopStart("RECORDS_LOST", REDIS.time().minusSeconds(15));
		}
	}

	@Nested
	@DisplayName("권한")
	class AuthorizationTest {

		@Test
		@DisplayName("로그인하지 않으면 격리 목록, 다시 저장, 취소, 재건 모두 401(M004)로 거절한다")
		void rejectsAnonymous() {
			assertThat(outcomes(null, 1L)).containsOnly("401/M004");
		}

		@Test
		@DisplayName("일반 회원은 자기 발급에도 403(M006)이고 발급은 격리된 채 남는다")
		void rejectsMember() {
			openCampaign(100);
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.NUMBER_CONFLICT);

			assertThat(outcomes(MEMBER, quarantineId(issueId))).containsOnly("403/M006");

			assertThat(status(issueId)).isEqualTo("QUARANTINED");
		}

		@ParameterizedTest
		@CsvSource({"DORMANT, ADMIN, 401/M004", "DELETED, ADMIN, 401/M004", "ACTIVE, MEMBER, 403/M006"})
		@DisplayName("로그인한 뒤 자격을 잃은 관리자는 이전 세션으로 처리할 수 없다")
		void rejectsFormerAdmin(String memberStatus, String role, String outcome) {
			openCampaign(100);
			CouponIssueId issueId = quarantine(confirm(MEMBER), CouponIssueQuarantineCause.NUMBER_CONFLICT);
			assertThat(getQuarantines("").status()).isEqualTo(200);
			jdbc.update("UPDATE member SET status = ?, role = ? WHERE id = ?", memberStatus, role, ADMIN);

			assertThat(outcomes(ADMIN, quarantineId(issueId))).containsOnly(outcome);

			assertThat(status(issueId)).isEqualTo("QUARANTINED");
		}

		private List<String> outcomes(Long memberId, long quarantineId) {
			return List.of(call(memberId, MockMvcRequestBuilders.get(QUARANTINES)).outcome(),
				call(memberId, MockMvcRequestBuilders.post(QUARANTINES + "/{id}/retry", quarantineId)).outcome(),
				requestCancel(memberId, quarantineId, "{\"reason\":\"사유\"}").outcome(),
				call(memberId, MockMvcRequestBuilders.post(REBUILD)).outcome());
		}
	}

	private Response getQuarantines(String query) {
		return call(ADMIN, MockMvcRequestBuilders.get(QUARANTINES + query));
	}

	private Response retry(long quarantineId) {
		return call(ADMIN, MockMvcRequestBuilders.post(QUARANTINES + "/{id}/retry", quarantineId));
	}

	private Response cancel(long quarantineId, String reason) {
		return requestCancel(ADMIN, quarantineId, mapper.createObjectNode().put("reason", reason).toString());
	}

	private Response requestCancel(Long memberId, long quarantineId, String body) {
		return call(memberId, json(MockMvcRequestBuilders.post(QUARANTINES + "/{id}/cancel", quarantineId), body));
	}

	private long ownedCount(long memberId) {
		return ids(getMyCoupons(memberId, "?size=50"), "coupon_id").stream().filter(id -> id == COUPON).count();
	}

	private static String nextCursor(Response response) {
		return response.data().at("/page_info/next_cursor").asString();
	}

	private static List<String> texts(Response response, String field) {
		return StreamSupport.stream(response.data().get("infos").spliterator(), false)
			.map(item -> item.get(field).asString()).toList();
	}

	/** 지금 발급 기간 안이고 재고가 준비된 캠페인 */
	private void openCampaign(int total) {
		Instant now = REDIS.time();
		Instant start = now.minus(Duration.ofHours(1));
		Instant end = now.plus(Duration.ofHours(1));
		jdbc.update(
			"""
				INSERT INTO coupon (id, promotion_id, event_date, name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
				issue_end_at, usable_from, usable_until, stock_prepared_at, created_at, updated_at)
				VALUES (?, ?, ?, '쿠폰', 'FIXED_AMOUNT', 1000, 1, ?, ?, ?, ?, ? + INTERVAL 30 DAY, ?, NOW(6), NOW(6))
				""",
			COUPON, PromotionFixture.insert(jdbc), CouponTime.toKoreanTime(toUtc(now)).toLocalDate(), total,
			toUtc(start), toUtc(end), toUtc(start), toUtc(end),
			toUtc(start));
		REDIS.createCampaign(COUPON, total, start, end);
	}

	/** 발급 기간이 방금 끝난 캠페인으로 바꿈 */
	private void endCampaign() {
		Instant end = REDIS.time().minusSeconds(1);
		jdbc.update("UPDATE coupon SET issue_end_at = ? WHERE id = ?", toUtc(end), COUPON);
		REDIS.changeEnd(COUPON, end);
	}

	private void restartRedis() {
		REDIS_CONTAINER.startRedis();
		await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(() -> store.readClosed() != null);
	}

	private void startListener() {
		MessageListenerContainer container = listeners.getListenerContainer("coupon-issue-saving");
		container.start();
		ContainerTestUtils.waitForAssignment(container, 3);
	}

	private static LocalDateTime toUtc(Instant instant) {
		return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	private CouponIssueId confirm(long memberId) {
		return store.issue(COUPON, memberId).issueId()
			.orElseThrow(() -> new AssertionError("not confirmed: member " + memberId));
	}

	/** 새 회원 count명의 발급을 확정하고 저장한 상태 */
	private void saveIssues(int count) {
		List<CouponIssueId> issueIds = insertMembers(count).stream().map(this::confirm).toList();
		assertThat(savingService.save(issueIds)).isEmpty();
	}

	/** 번호가 이미 쓰인 격리 발급, 정상 발급으로는 생기지 않아 직접 만듦 */
	private CouponIssueId quarantineWithNumber(long memberId, int issueNumber, CouponIssueQuarantineCause cause) {
		CouponIssueId issueId = new CouponIssueId(COUPON, memberId, issueNumber, REDIS.time());
		REDIS.addIssue(issueId);
		return quarantine(issueId, cause);
	}

	private CouponIssueId quarantine(CouponIssueId issueId, CouponIssueQuarantineCause cause) {
		quarantineService.quarantine(issueId, cause,
			new OperatorAlertSourcePosition(CouponIssueConfirmedV1.TOPIC, 0, issueId.memberId()));
		return issueId;
	}

	/** 없는 회원의 발급을 발행해 저장 소비자가 격리한 상태 */
	private CouponIssueId quarantineByConsumer(long memberId) {
		CouponIssueId issueId = confirm(memberId);
		publisher.publish(issueId);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
			assertThat(getQuarantines("?status=QUARANTINED").data().at("/infos/0/member_id").asLong())
				.isEqualTo(memberId);
			assertThat(REDIS.waiting("pending")).isEmpty();
		});
		clearInvocations(publisher);
		return issueId;
	}

	/** 10분 전에 확정돼 격리된 발급 */
	private CouponIssueId quarantineOldIssue(long memberId) {
		CouponIssueId confirmed = confirm(memberId);
		CouponIssueId issueId = new CouponIssueId(COUPON, memberId, confirmed.issueNumber(),
			confirmed.issuedAt().minus(Duration.ofMinutes(10)));
		REDIS.replaceIssue(confirmed, issueId);
		return quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
	}

	private void awaitStatus(CouponIssueId issueId, String expected) {
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(status(issueId)).isEqualTo(expected));
	}

	private String status(CouponIssueId issueId) {
		return jdbc.queryForObject("SELECT status FROM coupon_issue_quarantine WHERE id = ?", String.class,
			quarantineId(issueId));
	}

	private Instant nextPublishAt(CouponIssueId issueId) {
		return jdbc.queryForObject("SELECT next_publish_at FROM coupon_issue_quarantine WHERE id = ?",
			LocalDateTime.class, quarantineId(issueId)).toInstant(ZoneOffset.UTC);
	}

	private void changeNextPublishAt(CouponIssueId issueId, Instant nextPublishAt) {
		jdbc.update("UPDATE coupon_issue_quarantine SET next_publish_at = ? WHERE id = ?", toUtc(nextPublishAt),
			quarantineId(issueId));
	}

	private int alertCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE payload LIKE '%COUPON_ISSUE_QUARANTINED%'",
			Integer.class);
	}

	private long quarantineId(CouponIssueId issueId) {
		return jdbc.queryForObject("SELECT id FROM coupon_issue_quarantine WHERE member_id = ? AND issued_at = ?",
			Long.class, issueId.memberId(), toUtc(issueId.issuedAt()));
	}

	private void changeStatus(CouponIssueId issueId, String status) {
		jdbc.update("UPDATE coupon_issue_quarantine SET status = ? WHERE id = ?", status, quarantineId(issueId));
	}
}
