package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.coupon.CouponCampaignReopenService;
import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceTerms;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.testsupport.SharedContainers;

@DisplayName("이벤트 끄고 켜기 명세의 HTTP·MySQL·Redis 계약")
class PromotionSwitchApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final String TURN_ON = "{\"is_active\":true}";
	private static final String TURN_OFF = "{\"is_active\":false}";

	@MockitoSpyBean
	private CouponIssuanceStore store;
	@Autowired
	private CouponCampaignReopenService reopenService;
	@Autowired
	private PlatformTransactionManager transactionManager;
	private long promotionId;

	@BeforeEach
	void createActivePromotion() {
		promotionId = createActivePromotion(promotion());
	}

	@Nested
	@DisplayName("끄기")
	class TurnOffTest {

		@Test
		@DisplayName("발급 중에 끄면 200이고 그 이벤트는 바로 회원 목록에서 빠지고 발급은 404(CP001), 1초 뒤 상세는 404(CP020), 다른 이벤트는 그대로 나오고 발급은 201이다")
		void stopsOnlyItsOwnCoupons() {
			long couponId = createPreparedCoupon("2027-01-05", 10);
			long other = createOpen(campaign());
			assertThat(ids(viewPromotions(MEMBER), "id")).contains(promotionId);

			assertThat(updatePromotion(promotionId, TURN_OFF).outcome()).isEqualTo("200/");

			assertThat(ids(viewPromotions(MEMBER), "id")).containsExactly(promotionOf(other));
			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
			assertThat(viewPromotion(MEMBER, promotionId).outcome()).isEqualTo("404/CP020");
			assertThat(issue(MEMBER, other).outcome()).isEqualTo("201/");
		}

		@Test
		@DisplayName("끄기 직전에 조회한 상세는 1초가 지나기 전에 다시 조회하면 OPEN으로 남아 있어도 발급은 바로 404(CP001)이고, 1초부터 상세도 404(CP020)다")
		void stopsIssuingBeforeViewedDetailExpires() {
			long couponId = createPreparedCoupon("2027-01-05", 10);
			moveTo(DURING_ISSUE);
			assertThat(todayCoupon(promotionId).get("issuance_status").asString()).isEqualTo("OPEN");

			assertThat(updatePromotion(promotionId, TURN_OFF).outcome()).isEqualTo("200/");

			assertThat(viewPromotionAgain(MEMBER, promotionId).body().at("/data/coupon/issuance_status").asString())
				.isEqualTo("OPEN");
			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
			elapse(Duration.ofSeconds(1));
			assertThat(viewPromotionAgain(MEMBER, promotionId).outcome()).isEqualTo("404/CP020");
		}

		@Test
		@DisplayName("요청이 이어지는 사이에 끄면 200 뒤의 요청은 하나도 201을 받지 않고, 201을 받은 발급은 모두 한 장씩 저장된다")
		void issuesNothingAfterTurnedOffWhileRequestsContinue() {
			acknowledgeWithoutSaving();
			long couponId = createPreparedCoupon("2027-01-05", 1_000);
			moveTo(DURING_ISSUE);
			Queue<Long> members = new ConcurrentLinkedQueue<>(insertMembers(600));
			Set<Long> issued = ConcurrentHashMap.newKeySet();
			AtomicBoolean turnedOff = new AtomicBoolean();
			Queue<String> outcomesAfterTurnedOff = new ConcurrentLinkedQueue<>();
			Runnable requests = () -> {
				Long memberId;
				while (outcomesAfterTurnedOff.size() < 10 && (memberId = members.poll()) != null) {
					boolean sentAfterTurnedOff = turnedOff.get();
					Response response = issue(memberId, couponId);
					if (sentAfterTurnedOff) {
						outcomesAfterTurnedOff.add(response.outcome());
					} else if (response.status() == 201) {
						issued.add(memberId);
					}
				}
			};
			List<CompletableFuture<Void>> running = Stream.generate(() -> CompletableFuture.runAsync(requests)).limit(3)
				.toList();
			await().atMost(Duration.ofSeconds(10)).until(() -> issued.size() >= 20);

			assertThat(updatePromotion(promotionId, TURN_OFF).outcome()).isEqualTo("200/");
			turnedOff.set(true);
			running.forEach(request -> request.orTimeout(10, TimeUnit.SECONDS).join());

			assertThat(outcomesAfterTurnedOff).hasSizeGreaterThanOrEqualTo(10).containsOnly("404/CP001");
			saveWaiting();
			assertThat(
				jdbc.queryForList("SELECT member_id FROM member_coupon WHERE coupon_id = ?", Long.class, couponId))
				.containsExactlyInAnyOrderElementsOf(issued);
		}
	}

	@Nested
	@DisplayName("다시 켜기")
	class TurnOnTest {

		@Test
		@DisplayName("100장 중 70장이 나간 뒤 껐다가 켜면 받은 회원은 409(CP003), 새 회원은 30명이 201, 1명이 409(CP002)다")
		void continuesWithRemainingStock() {
			long couponId = createPreparedCoupon("2027-01-05", 100);
			moveTo(DURING_ISSUE);
			List<Long> holders = insertMembers(70);
			assertThat(holders.stream().map(memberId -> issue(memberId, couponId).outcome())).containsOnly("201/");

			changePromotion(promotionId, TURN_OFF);
			changePromotion(promotionId, TURN_ON);

			assertThat(issue(holders.getFirst(), couponId).outcome()).isEqualTo("409/CP003");
			List<String> outcomes = insertMembers(31).stream().map(memberId -> issue(memberId, couponId).outcome())
				.toList();
			assertThat(Collections.frequency(outcomes, "201/")).isEqualTo(30);
			assertThat(Collections.frequency(outcomes, "409/CP002")).isEqualTo(1);
		}

		@Test
		@DisplayName("발급 시작 전에 껐다가 시작 시각이 지난 뒤 켜면 재고를 다시 준비하지 않아도 201이다")
		void issuesWhenTurnedOnAfterStart() {
			long couponId = createPreparedCoupon("2027-01-05", 10);
			changePromotion(promotionId, TURN_OFF);
			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
			moveTo(DURING_ISSUE);

			changePromotion(promotionId, TURN_ON);

			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("201/");
		}

		@Test
		@DisplayName("꺼진 동안 발급 종료가 지난 회차는 켜도 404(CP001)다")
		void keepsEndedCouponEnded() {
			long couponId = createPreparedCoupon("2027-01-05", 10);
			moveTo(DURING_ISSUE);
			changePromotion(promotionId, TURN_OFF);
			moveTo(ISSUE_END);

			changePromotion(promotionId, TURN_ON);

			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
		}
	}

	@Nested
	@DisplayName("발급을 멈추지 않는 수정")
	class WithoutClosingTest {

		@ParameterizedTest
		@ValueSource(strings = {"{\"name\":\"새 이름\"}", "{\"name\":\"새 이름\",\"is_active\":true}"})
		@DisplayName("켜짐 여부가 바뀌지 않는 수정은 발급 저장소를 부르지 않는다")
		void keepsIssuingWhenActivenessIsUnchanged(String body) {
			createPreparedCoupon("2027-01-05", 10);
			clearInvocations(store);

			assertThat(updatePromotion(promotionId, body).outcome()).isEqualTo("200/");

			then(store).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@CsvSource(delimiter = '|', value = {"\"end_date\":\"2027-01-04\"|409/CP022", "\"usable_days\":0|400/C001",
			"\"issue_start_time\":\"23:59:59\"|400/CP013"})
		@DisplayName("함께 보낸 값 때문에 거절되는 끄기는 발급 저장소를 부르지 않고 발급이 이어진다")
		void keepsIssuingWhenRejected(String field, String outcome) {
			long couponId = createPreparedCoupon("2027-01-05", 10);
			clearInvocations(store);
			moveTo(DURING_ISSUE);

			assertThat(updatePromotion(promotionId, "{\"is_active\":false," + field + "}").outcome())
				.isEqualTo(outcome);

			then(store).should(never()).close(any());
			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("201/");
		}
	}

	@Nested
	@DisplayName("도중에 실패할 때")
	class FailureTest {

		/** 오늘과 내일의 회차를 준비한 이벤트에서 실패하는 자리 */
		enum FailurePoint {
			/** 첫 회차를 닫았지만 응답을 잃음 */
			FIRST_CLOSE,
			/** 첫 회차를 닫은 뒤 둘째 회차를 닫지 못함 */
			SECOND_CLOSE,
			/** 두 회차를 닫은 뒤 이벤트를 저장하지 못함 */
			COMMIT,
			/** 이벤트를 저장한 뒤 다시 맞추지 못함 */
			REOPEN
		}

		@ParameterizedTest(name = "켜는 수정 {0}, 실패하는 자리 {1}")
		@CsvSource({"false, FIRST_CLOSE, 503/CP012", "false, SECOND_CLOSE, 503/CP012", "false, COMMIT, 500/C003",
			"false, REOPEN, 200/", "true, FIRST_CLOSE, 503/CP012", "true, SECOND_CLOSE, 503/CP012",
			"true, COMMIT, 500/C003", "true, REOPEN, 200/"})
		@DisplayName("저장하기 전이면 이전 상태, 저장한 뒤면 새 상태이고, 닫힌 회차는 발급하지 않다가 주기 작업 뒤 저장된 상태를 따른다")
		void followsSavedStateAfterRecovery(boolean turningOn, FailurePoint point, String outcome) {
			long today = createPreparedCoupon("2027-01-05", 10);
			long tomorrow = createPreparedCoupon("2027-01-06", 10);
			if (turningOn) {
				changePromotion(promotionId, TURN_OFF);
			}
			moveTo(DURING_ISSUE);
			failAt(point, today, tomorrow);

			assertThat(updatePromotion(promotionId, turningOn ? TURN_ON : TURN_OFF).outcome()).isEqualTo(outcome);

			boolean active = turningOn == (point == FailurePoint.REOPEN);
			assertThat(getPromotion(promotionId).data().get("is_active").asBoolean()).isEqualTo(active);
			assertThat(redis().campaign(today)).containsKey("closed");
			assertThat(issue(MEMBER, today).status()).isNotEqualTo(201);

			willCallRealMethod().given(store).close(any());
			willCallRealMethod().given(store).open(any(), anyBoolean());
			reopenService.reopenClosed();

			String expected = active ? "201/" : "404/CP001";
			assertThat(issue(MEMBER, today).outcome()).isEqualTo(expected);
			moveTo(DURING_ISSUE.plus(Duration.ofDays(1)));
			assertThat(issue(MEMBER, tomorrow).outcome()).isEqualTo(expected);
		}

		private void failAt(FailurePoint point, long today, long tomorrow) {
			switch (point) {
				case FIRST_CLOSE -> willAnswer(call -> {
					call.callRealMethod();
					throw new CouponRedisOutcomeUnknownException(null);
				}).given(store).close(termsOf(today));
				case SECOND_CLOSE -> willThrow(new CouponRedisRejectedException("no connection", null)).given(store)
					.close(termsOf(tomorrow));
				case COMMIT -> willAnswer(call -> {
					TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
						@Override
						public void beforeCommit(boolean readOnly) {
							throw new IllegalStateException("not saved");
						}
					});
					return call.callRealMethod();
				}).given(store).close(termsOf(tomorrow));
				case REOPEN -> willThrow(new CouponRedisRejectedException("no connection", null)).given(store)
					.open(any(), anyBoolean());
			}
		}

		private CouponIssuanceTerms termsOf(long couponId) {
			return argThat(terms -> terms != null && terms.couponId() == couponId);
		}
	}

	@Nested
	@DisplayName("끄기와 겹치는 회차 관리")
	class OverlapTest {

		@Test
		@DisplayName("이벤트를 끄는 중이면 재고 준비는 끄기가 끝날 때까지 기다렸다가 409(CP010)이고 발급 정보를 만들지 않는다")
		void rejectsPreparationWhilePromotionIsTurnedOff() {
			long couponId = createCoupon(promotionId, campaign());

			Response response = callWhileTurningOff(() -> prepare(couponId), () -> {});

			assertThat(response.outcome()).isEqualTo("409/CP010");
			assertThat(redis().campaign(couponId)).isEmpty();
		}

		@Test
		@DisplayName("이벤트를 끄는 중이면 회차 수정은 끄기가 끝날 때까지 기다렸다가 200이고 회차는 발급하지 않는다")
		void keepsCouponSuspendedWhenUpdatedWhilePromotionIsTurnedOff() {
			long couponId = createPreparedCoupon("2027-01-05", 10);
			AtomicReference<CompletableFuture<Response>> updating = new AtomicReference<>();
			// 끄기가 이벤트 행만 잠갔을 때 수정을 겹쳐, 수정이 회차 행부터 잠그면 끄기와 서로 기다리게 함
			willAnswer(call -> {
				updating.set(CompletableFuture.supplyAsync(() -> update(couponId, "{\"discount_value\":2000}")));
				await().atMost(Duration.ofSeconds(10)).until(SharedContainers::hasLockWaits);
				assertThat(redis().campaign(couponId)).doesNotContainKey("closed");
				return call.callRealMethod();
			}).given(couponReader).readUnendedIds(promotionId);

			assertThat(updatePromotion(promotionId, TURN_OFF).outcome()).isEqualTo("200/");

			assertThat(updating.get().orTimeout(20, TimeUnit.SECONDS).join().outcome()).isEqualTo("200/");
			moveTo(DURING_ISSUE);
			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
		}

		@Test
		@DisplayName("회차 삭제가 이벤트 행을 기다리는 사이 첫 발급이 저장됐으면 409(CP014)이고 회차는 남는다")
		void seesIssueSavedWhileWaitingForPromotion() {
			long couponId = createPreparedCoupon("2027-01-05", 10);

			Response response = callWhileTurningOff(() -> delete(couponId),
				() -> savingService.save(List.of(new CouponIssueId(couponId, MEMBER, 1, BEFORE_START))));

			assertThat(response.outcome()).isEqualTo("409/CP014");
			assertThat(ids(getCoupons(promotionId, "?from=2027-01-05&to=2027-01-05"), "id")).containsExactly(couponId);
		}

		/** 이벤트를 끈 트랜잭션이 끝나기 전에 보낸 요청의 응답, 요청이 이벤트 행을 기다리는 것을 본 뒤 whileWaiting까지 함께 커밋 */
		private Response callWhileTurningOff(Supplier<Response> request, Runnable whileWaiting) {
			CompletableFuture<Response> response = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.update("UPDATE promotion SET is_active = 0 WHERE id = ?", promotionId);
				CompletableFuture<Response> waiting = CompletableFuture.supplyAsync(request);
				await().atMost(Duration.ofSeconds(10)).until(() -> waiting.isDone() || SharedContainers.hasLockWaits());
				whileWaiting.run();
				return waiting;
			});
			return response.orTimeout(20, TimeUnit.SECONDS).join();
		}
	}

	/** 켜진 이벤트의 그날 회차를 재고까지 준비 */
	private long createPreparedCoupon(String eventDate, int totalQuantity) {
		long couponId = createCoupon(promotionId,
			campaign().put("event_date", eventDate).put("total_quantity", totalQuantity));
		assertThat(prepare(couponId).status()).isEqualTo(200);
		return couponId;
	}
}
