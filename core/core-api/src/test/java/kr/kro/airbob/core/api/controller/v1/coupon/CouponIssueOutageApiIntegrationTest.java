package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willReturn;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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

import kr.kro.airbob.core.domain.coupon.CouponCampaignReopenService;
import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueRepublishService;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockS3;
import tools.jackson.databind.JsonNode;

/**
 * Redis나 Kafka가 멈춘 동안의 발급과 그 뒤의 회복
 * Redis를 죽이고 멈추므로 자기 컨테이너를 쓰고, 저장 소비자까지 실제로 이어 봄
 */
@DisplayName("장애 중 쿠폰 발급 명세의 HTTP·MySQL·Redis·Kafka 계약")
@EmbeddedKafka(partitions = 3, topics = {CouponIssueConfirmedV1.TOPIC,
	"COUPON_ISSUANCE.events.DLT"}, bootstrapServersProperty = "spring.kafka.bootstrap-servers", brokerProperties = "auto.create.topics.enable=false")
@MockS3
class CouponIssueOutageApiIntegrationTest extends CouponApiScenarioSupport {

	private static final CouponRedisContainer REDIS_CONTAINER = new CouponRedisContainer();
	private static final CouponRedisFixture REDIS;

	static {
		REDIS_CONTAINER.start();
		REDIS = new CouponRedisFixture(REDIS_CONTAINER);
	}

	@MockitoSpyBean
	private CouponIssuanceStore store;
	@Autowired
	private CouponIssueRepublishService republishService;
	@Autowired
	private CouponCampaignReopenService reopenService;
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
	void stubPublishing() {
		// 소비자를 켜지 않는 테스트의 메시지가 남으면 소비자를 켜는 다른 테스트가 읽음
		acknowledgeWithoutSaving();
	}

	@AfterEach
	void restore() {
		listeners.getListenerContainers().forEach(MessageListenerContainer::stop);
		// 다시 띄운 Redis가 답하기 전에 끝나면 다음 테스트의 기록 정리가 실패함
		awaitConnected();
	}

	@Test
	@DisplayName("Redis가 멈추면 받은 회원과 매진된 캠페인도 503(CP012)이고, 살아나면 거절됐던 회원이 201을 받는다")
	void rejectsWhileRedisIsDown() {
		long open = createPrepared(campaign());
		long soldOut = createOpen(campaign().put("total_quantity", 1));
		assertThat(issue(MEMBER, open).status()).isEqualTo(201);
		assertThat(issue(OTHER, soldOut).status()).isEqualTo(201);
		REDIS_CONTAINER.killRedis();
		try {
			awaitDisconnected();

			List<Response> responses = List.of(issue(MEMBER, open), issue(MEMBER, soldOut), issue(OTHER, open));

			assertThat(responses).extracting(Response::outcome).containsOnly("503/CP012");
			assertThat(responses.getFirst().body().at("/error/message").asString())
				.isEqualTo("지금은 쿠폰 요청을 처리할 수 없습니다. 잠시 후 다시 시도해 주세요.");
		} finally {
			REDIS_CONTAINER.startRedis();
		}
		awaitConnected();

		assertThat(issue(MEMBER, open).outcome()).isEqualTo("409/CP003");
		assertThat(issue(OTHER, open).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("Redis가 멈추면 확인 API는 503(CP015)이고, 살아나면 받은 회원은 SAVING, 503(CP012)을 받았던 회원은 NOT_ISSUED다")
	void answersUnknownStatusWhileRedisIsDown() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		REDIS_CONTAINER.killRedis();
		try {
			awaitDisconnected();
			assertThat(issue(OTHER, couponId).outcome()).isEqualTo("503/CP012");

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("503/CP015");
			assertThat(issueStatus(OTHER, couponId)).isEqualTo("503/CP015");
		} finally {
			REDIS_CONTAINER.startRedis();
		}
		awaitConnected();

		assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVING");
		assertThat(issueStatus(OTHER, couponId)).isEqualTo("NOT_ISSUED");
	}

	@Test
	@DisplayName("Redis의 답이 늦으면 2초쯤에 503(CP015)이고, 늦게 확정된 발급은 409(CP003)와 쿠폰 한 장으로 이어진다")
	void answersUnknownWhenRedisIsSlow() throws Exception {
		saveThroughKafka();
		long couponId = createOpen(campaign());
		REDIS_CONTAINER.freezeRedis();
		try {
			long startedAt = System.nanoTime();
			// 결과를 모르는 채로 곧바로 한 번 더 요청
			List<Response> responses = requestTwice(couponId);

			assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(3));
			assertThat(responses).extracting(Response::outcome).containsOnly("503/CP015");
			assertThat(responses.getFirst().body().at("/error/message").asString())
				.isEqualTo("발급 결과를 확인하고 있습니다. 쿠폰함에서 확인해 주세요.");
		} finally {
			REDIS_CONTAINER.resumeRedis();
		}

		await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(REDIS.waiting("pending")).hasSize(1));
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP003");
		republishDue();
		awaitOwned(MEMBER, couponId);
		assertThat(quarantineCount()).isZero();
	}

	@Test
	@DisplayName("요청을 보낸 뒤 Redis가 죽으면 503(CP012)이 아니라 503(CP015)이고, 확정되지 않았으면 확인 API는 NOT_ISSUED이고 다시 요청해 201을 받는다")
	void answersUnknownWhenRedisDiesBeforeReply() throws Exception {
		long couponId = createOpen(campaign());
		AtomicReference<Thread> judging = new AtomicReference<>();
		willAnswer(call -> {
			judging.set(Thread.currentThread());
			return call.callRealMethod();
		}).given(store).issue(couponId, MEMBER);
		REDIS_CONTAINER.freezeRedis();
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Response> request = executor.submit(() -> issue(MEMBER, couponId));
			try {
				awaitReplyPending(judging);
			} finally {
				// 기다리다 실패해도 답하지 않는 Redis를 남기지 않음
				REDIS_CONTAINER.killRedis();
			}

			// 2초 제한이 아니라 끊긴 연결 때문에 답함
			assertThat(request.get(1, TimeUnit.SECONDS).outcome()).isEqualTo("503/CP015");
		} finally {
			REDIS_CONTAINER.startRedis();
		}
		awaitConnected();

		assertThat(issueStatus(MEMBER, couponId)).isEqualTo("NOT_ISSUED");
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("Kafka가 받지 못하면 503(CP015)이지만 다시 요청하면 409(CP003)이고, Kafka가 살아나면 저절로 쿠폰함에 한 장 나온다")
	void savesConfirmedIssueAfterKafkaRecovers() {
		saveThroughKafka();
		long couponId = createOpen(campaign());
		willReturn(CompletableFuture.failedFuture(new KafkaException("no broker"))).given(publisher).publish(any());

		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("503/CP015");
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP003");
		republishDue();
		assertThat(getMyCoupons(MEMBER, "").data().get("infos")).isEmpty();

		willCallRealMethod().given(publisher).publish(any());
		republishDue();

		awaitOwned(MEMBER, couponId);
	}

	@Test
	@DisplayName("장애가 없으면 201을 받은 쿠폰이 발행과 소비를 거쳐 쿠폰함에 한 장 나온다")
	void savesIssueThroughKafka() {
		saveThroughKafka();
		long couponId = createOpen(campaign());

		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		awaitOwned(MEMBER, couponId);
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(REDIS.waiting("pending")).isEmpty());
	}

	@Test
	@DisplayName("Redis가 멈춘 동안의 재고 준비는 503(CP012)이고 준비되지 않은 채로 남으며, 살아난 뒤 다시 준비하면 총수량만큼 발급한다")
	void preparesAgainAfterRedisRecovers() {
		long couponId = create(campaign().put("total_quantity", 1));
		REDIS_CONTAINER.killRedis();
		try {
			awaitDisconnected();

			assertThat(prepare(couponId).outcome()).isEqualTo("503/CP012");
			assertThat(managedCoupon(couponId).get("stock_prepared").asBoolean()).isFalse();
		} finally {
			REDIS_CONTAINER.startRedis();
		}
		awaitConnected();

		assertThat(prepare(couponId).outcome()).isEqualTo("200/");
		assertThat(managedCoupon(couponId).get("stock_prepared").asBoolean()).isTrue();
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		assertThat(issue(OTHER, couponId).outcome()).isEqualTo("409/CP002");
	}

	@Test
	@DisplayName("Redis가 멈춘 동안 발급을 닫아야 하는 수정은 503(CP012)이고 아무것도 바꾸지 않으며, 시작된 캠페인의 이름과 준비 전 캠페인은 고칠 수 있다")
	void changesOnlyCampaignsNotNeedingRedis() {
		long upcoming = createPrepared(campaign().put("issue_start_time", "23:59:58"));
		long unprepared = create(campaign().put("issue_start_time", "23:59:58"));
		long started = createOpen(campaign());
		String earlierEnd = "{\"issue_end_at\":\"" + DURING_ISSUE.plusSeconds(1) + "\"}";
		REDIS_CONTAINER.killRedis();
		try {
			awaitDisconnected();

			assertThat(List.of(update(upcoming, "{\"name\":\"새 이름\"}"),
				changeQuantity(upcoming, "{\"total_quantity\":5}"), delete(upcoming), update(started, earlierEnd)))
				.extracting(Response::outcome).containsOnly("503/CP012");
			assertThat(List.of(update(started, "{\"name\":\"새 이름\"}"),
				changeQuantity(unprepared, "{\"total_quantity\":5}"), delete(unprepared)))
				.extracting(Response::outcome).containsOnly("200/");
		} finally {
			REDIS_CONTAINER.startRedis();
		}

		JsonNode shownUpcoming = todayCoupon(promotionOf(upcoming));
		assertThat(shownUpcoming.get("name").asString()).isEqualTo("겨울 여행 할인");
		assertThat(shownUpcoming.get("total_quantity").asInt()).isEqualTo(10);
		assertThat(shownUpcoming.get("issuance_status").asString()).isEqualTo("UPCOMING");
		JsonNode shownStarted = todayCoupon(promotionOf(started));
		assertThat(shownStarted.get("issue_end_at").asString()).isEqualTo(ISSUE_END.toString());
		assertThat(shownStarted.get("name").asString()).isEqualTo("새 이름");
	}

	@Test
	@DisplayName("Redis가 멈춘 동안 이벤트를 끄면 503(CP012)이고 켜진 채이며, 살아난 뒤 다시 끄면 200이고 발급은 404(CP001)다. 회차가 없는 이벤트는 멈춘 동안에도 끄고 지울 수 있다")
	void turnsOffPromotionAfterRedisRecovers() {
		long couponId = createOpen(campaign());
		long promotionId = promotionOf(couponId);
		long withoutPrepared = createActivePromotion(promotion());
		REDIS_CONTAINER.killRedis();
		try {
			awaitDisconnected();

			assertThat(updatePromotion(promotionId, "{\"is_active\":false}").outcome()).isEqualTo("503/CP012");
			assertThat(getPromotion(promotionId).data().get("is_active").asBoolean()).isTrue();
			// 준비된 회차가 없으면 멈출 발급도 없음
			assertThat(updatePromotion(withoutPrepared, "{\"is_active\":false}").outcome()).isEqualTo("200/");
			assertThat(deletePromotion(withoutPrepared).outcome()).isEqualTo("200/");
			assertThat(getPromotion(withoutPrepared).outcome()).isEqualTo("404/CP020");
		} finally {
			REDIS_CONTAINER.startRedis();
		}
		awaitConnected();

		assertThat(updatePromotion(promotionId, "{\"is_active\":false}").outcome()).isEqualTo("200/");
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
	}

	@Test
	@DisplayName("켜는 수정이 저장된 직후 Redis가 멈추면 200이고 켜져 있으며, 살아난 뒤 주기 작업이 발급을 다시 연다")
	void reopensPromotionTurnedOnJustBeforeOutage() {
		long couponId = createOpen(campaign());
		long promotionId = promotionOf(couponId);
		changePromotion(promotionId, "{\"is_active\":false}");
		willAnswer(call -> {
			REDIS_CONTAINER.killRedis();
			return call.callRealMethod();
		}).given(store).open(any(), anyBoolean());
		try {
			assertThat(updatePromotion(promotionId, "{\"is_active\":true}").outcome()).isEqualTo("200/");
			assertThat(getPromotion(promotionId).data().get("is_active").asBoolean()).isTrue();
		} finally {
			REDIS_CONTAINER.startRedis();
		}
		awaitConnected();
		willCallRealMethod().given(store).open(any(), anyBoolean());

		assertThat(issue(MEMBER, couponId).status()).isNotEqualTo(201);
		reopenService.reopenClosed();
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("201/");
	}

	@Test
	@DisplayName("Redis가 멈춰 있어도 이벤트 목록과 상세, 쿠폰함, 관리자의 회차 조회는 200이고, 저장된 쿠폰과 남은 회차, 저장된 발급 수가 그대로 나온다")
	void showsListsWhileRedisIsDown() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		saveWaiting();
		REDIS_CONTAINER.killRedis();
		try {
			awaitDisconnected();

			assertThat(ids(viewPromotions(MEMBER), "id")).containsExactly(promotionOf(couponId));
			assertThat(todayCoupon(promotionOf(couponId)).at("/issuance_status").asString()).isEqualTo("OPEN");
			assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("AVAILABLE");
			Response coupons = getCoupons(promotionOf(couponId), "");
			assertThat(coupons.status()).isEqualTo(200);
			assertThat(ids(coupons, "id")).containsExactly(couponId);
			assertThat(coupons.data().at("/infos/0/saved_count").asInt(-1)).isEqualTo(1);
		} finally {
			REDIS_CONTAINER.startRedis();
		}
	}

	@Test
	@DisplayName("빈 Redis로 뜨면 발급은 503(CP012)이고 저절로 열리지 않으며, 15초가 지나 재건하면 저장된 회원은 409(CP003), 남은 재고만큼 201을 받는다")
	void issuesAfterRebuildingEmptyRedis() {
		// 재건은 고정한 시각이 아니라 실제 DB와 Redis의 시각을 읽으므로, 이벤트 날짜는 먼 미래로 두고 멈춘 시각을 옮김
		Instant duringIssue = Instant.parse("2099-01-05T03:00:00Z");
		long couponId = createPrepared(campaign().put("event_date", "2099-01-05").put("total_quantity", 2));
		moveTo(duringIssue);
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		saveWaiting();
		REDIS.clear();

		assertThat(issue(OTHER, couponId).outcome()).isEqualTo("503/CP012");
		Response early = rebuild();
		assertThat(early.outcome()).isEqualTo("409/CP016");
		assertThat(early.body().at("/error/data/reason").asString()).isEqualTo("IN_FLIGHT_ISSUES_POSSIBLE");
		assertThat(issue(OTHER, couponId).outcome()).isEqualTo("503/CP012");

		REDIS.changeStopStart("RECORDS_LOST", REDIS.time().minusSeconds(15));
		// 새 브로커에서 처음 읽는 커밋 위치는 재건의 확인 제한 3초를 넘길 수 있음
		await().atMost(Duration.ofSeconds(30)).until(() -> rebuild().status() == 200);

		// 기록을 비울 때 고정한 시각도 지워짐
		moveTo(duringIssue);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP003");
		assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
		assertThat(issue(ADMIN, couponId).outcome()).isEqualTo("409/CP002");
		assertThat(rebuild().body().at("/error/data/reason").asString()).isEqualTo("NOTHING_TO_REBUILD");
	}

	@Test
	@DisplayName("이벤트를 끈 채 기록을 잃었으면 재건한 뒤에도 404(CP001)이고, 켜면 저장된 70명을 세어 남은 30장만 발급한다")
	void keepsCampaignSuspendedAfterRebuilding() {
		Instant duringIssue = Instant.parse("2099-01-05T03:00:00Z");
		long couponId = createPrepared(campaign().put("event_date", "2099-01-05").put("total_quantity", 100));
		moveTo(duringIssue);
		List<Long> holders = insertMembers(70);
		assertThat(holders.stream().map(memberId -> issue(memberId, couponId).outcome())).containsOnly("201/");
		saveWaiting();
		turnOffPromotionOf(couponId);
		REDIS.clear();
		assertThat(issue(OTHER, couponId).outcome()).isEqualTo("503/CP012");
		REDIS.changeStopStart("RECORDS_LOST", REDIS.time().minusSeconds(15));
		// 새 브로커에서 처음 읽는 커밋 위치는 재건의 확인 제한 3초를 넘길 수 있음
		await().atMost(Duration.ofSeconds(30)).until(() -> rebuild().status() == 200);
		moveTo(duringIssue);

		assertThat(issue(OTHER, couponId).outcome()).isEqualTo("404/CP001");
		changePromotion(promotionOf(couponId), "{\"is_active\":true}");

		assertThat(issue(holders.getFirst(), couponId).outcome()).isEqualTo("409/CP003");
		List<String> outcomes = insertMembers(31).stream().map(memberId -> issue(memberId, couponId).outcome())
			.toList();
		assertThat(Collections.frequency(outcomes, "201/")).isEqualTo(30);
		assertThat(Collections.frequency(outcomes, "409/CP002")).isEqualTo(1);
	}

	/** 판정하는 스레드가 명령을 보내고 답을 기다릴 때까지 */
	private static void awaitReplyPending(AtomicReference<Thread> judging) {
		await().atMost(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(10))
			.until(() -> judging.get() != null && judging.get().getState() == Thread.State.TIMED_WAITING);
	}

	private Response rebuild() {
		return call(ADMIN, MockMvcRequestBuilders.post("/api/v1/admin/coupon-issuance/rebuild"));
	}

	private List<Response> requestTwice(long couponId) throws Exception {
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<Response> first = executor.submit(() -> issue(MEMBER, couponId));
			Future<Response> second = executor.submit(() -> issue(MEMBER, couponId));
			return List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
		}
	}

	/** 다시 발행할 시각이 되어 주기 작업이 돈 것과 같음 */
	private void republishDue() {
		REDIS.waiting("publish-due").stream().map(CouponIssueId::from).forEach(
			issueId -> REDIS.changePublishDue(issueId.toValue(), DURING_ISSUE.minusSeconds(1)));
		republishService.republishDue();
	}

	private void awaitOwned(long memberId, long couponId) {
		await().atMost(Duration.ofSeconds(30)).untilAsserted(
			() -> assertThat(ids(getMyCoupons(memberId, ""), "coupon_id")).containsExactly(couponId));
	}

	private int quarantineCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM coupon_issue_quarantine", Integer.class);
	}

	private void awaitConnected() {
		await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(() -> store.readClosed() != null);
	}

	private void awaitDisconnected() {
		await().atMost(Duration.ofSeconds(5)).until(() -> {
			try {
				store.requireResponse();
				return false;
			} catch (RuntimeException disconnected) {
				return true;
			}
		});
	}

	/** 확정된 발급을 실제로 발행하고 소비자가 저장 */
	private void saveThroughKafka() {
		willCallRealMethod().given(publisher).publish(any());
		MessageListenerContainer container = listeners.getListenerContainer("coupon-issue-saving");
		container.start();
		ContainerTestUtils.waitForAssignment(container, 3);
	}
}
