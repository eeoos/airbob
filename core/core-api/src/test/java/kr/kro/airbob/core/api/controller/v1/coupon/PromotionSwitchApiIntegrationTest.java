package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.testsupport.SharedContainers;

@DisplayName("이벤트 끄고 켜기 명세의 HTTP·MySQL·Redis 계약")
class PromotionSwitchApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	@Autowired
	private PlatformTransactionManager transactionManager;
	private long promotionId;

	@BeforeEach
	void createActivePromotion() {
		promotionId = createActivePromotion(promotion());
	}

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
		long couponId = createPreparedCoupon();

		Response response = callWhileTurningOff(() -> update(couponId, "{\"discount_value\":2000}"), () -> {});

		assertThat(response.outcome()).isEqualTo("200/");
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
	}

	@Test
	@DisplayName("회차 삭제가 이벤트 행을 기다리는 사이 첫 발급이 저장됐으면 409(CP014)이고 회차는 남는다")
	void seesIssueSavedWhileWaitingForPromotion() {
		long couponId = createPreparedCoupon();

		Response response = callWhileTurningOff(() -> delete(couponId),
			() -> savingService.save(List.of(new CouponIssueId(couponId, MEMBER, 1, BEFORE_START))));

		assertThat(response.outcome()).isEqualTo("409/CP014");
		assertThat(ids(getCoupons(promotionId, "?from=2027-01-05&to=2027-01-05"), "id")).containsExactly(couponId);
	}

	private long createPreparedCoupon() {
		long couponId = createCoupon(promotionId, campaign());
		assertThat(prepare(couponId).status()).isEqualTo(200);
		return couponId;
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
