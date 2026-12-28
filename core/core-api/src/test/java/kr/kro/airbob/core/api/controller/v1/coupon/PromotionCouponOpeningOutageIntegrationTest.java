package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import kr.kro.airbob.core.domain.coupon.promotion.PromotionCouponScheduler;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockS3;
import tools.jackson.databind.JsonNode;

/**
 * 쿠폰 전용 Redis가 0시부터 멈췄다 살아난 뒤의 오늘 회차
 * Redis를 죽이므로 자기 컨테이너 사용, 시각은 Redis가 살아 있을 때만 옮길 수 있음
 */
@DisplayName("발급 저장소가 멈췄던 날의 회차 준비")
@MockS3
class PromotionCouponOpeningOutageIntegrationTest extends CouponApiScenarioSupport {

	private static final CouponRedisContainer REDIS_CONTAINER = new CouponRedisContainer();
	private static final CouponRedisFixture REDIS;

	static {
		REDIS_CONTAINER.start();
		REDIS = new CouponRedisFixture(REDIS_CONTAINER);
	}

	@Autowired
	private PromotionCouponScheduler scheduler;
	@Autowired
	private CouponIssuanceStore store;
	private long promotionId;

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

	@AfterEach
	void awaitConnected() {
		// 다시 띄운 Redis가 답하기 전에 끝나면 다음 테스트의 기록 정리가 실패함
		await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(() -> store.readClosed() != null);
	}

	@Test
	@DisplayName("0시부터 멈춘 발급 저장소가 오전 6시에 살아나면 다음 확인에서 만들어 둔 오늘 회차를 준비해 공개한다")
	void preparesCouponAfterStoreRecovers() {
		long couponId = failPreparationAtMidnight();

		moveTo(Instant.parse("2026-12-27T21:00:00Z"));
		scheduler.openTodayCoupons();

		assertThat(ids(getCoupons(promotionId, "?from=2026-12-28&to=2026-12-28"), "id")).containsExactly(couponId);
		assertUpcoming(couponId);
	}

	@Test
	@DisplayName("발급 시작까지 준비하지 못한 회차는 저장소가 살아나도 열지 않고, 다음 날의 회차는 연다")
	void skipsDayNotPreparedUntilStart() {
		long couponId = failPreparationAtMidnight();

		moveTo(Instant.parse("2026-12-28T03:00:00Z"));
		scheduler.openTodayCoupons();
		assertThat(todayCoupon(promotionId).isNull()).isTrue();
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");

		moveTo(Instant.parse("2026-12-28T15:03:00Z"));
		scheduler.openTodayCoupons();
		JsonNode tomorrow = getCoupons(promotionId, "?from=2026-12-29&to=2026-12-29").data().at("/infos/0");
		assertUpcoming(tomorrow.get("id").asLong());
	}

	@Test
	@DisplayName("발급 시작이 지난 뒤 저장소가 살아나면, 관리자가 발급 시작을 그날 안에서 늦춘 회차를 다음 확인에서 준비해 새 시작 시각부터 발급한다")
	void opensCouponAtIssueStartPostponedByAdmin() {
		long couponId = failPreparationAtMidnight();
		moveToKoreanTime("2026-12-28T13:00:00");

		assertThat(update(couponId, "{\"issue_start_at\":\"2026-12-28T15:00:00+09:00\"}").outcome())
			.isEqualTo("200/");
		scheduler.openTodayCoupons();

		assertUpcoming(couponId);
		moveToKoreanTime("2026-12-28T15:00:00");
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("201/");
	}

	private void assertUpcoming(long couponId) {
		assertThat(todayCoupon(promotionId).at("/id").asLong()).isEqualTo(couponId);
		assertThat(todayCoupon(promotionId).at("/issuance_status").asString()).isEqualTo("UPCOMING");
	}

	/** 이벤트를 켠 뒤 Redis가 멈춘 채 한국 시간 12월 28일 0시의 확인을 마치고 Redis를 되살림, 준비하지 못한 회차의 ID */
	private long failPreparationAtMidnight() {
		moveTo(Instant.parse("2026-12-27T15:03:00Z"));
		promotionId = createActivePromotion(promotion());
		REDIS_CONTAINER.killRedis();
		try {
			scheduler.openTodayCoupons();
		} finally {
			REDIS_CONTAINER.startRedis();
		}
		awaitConnected();
		JsonNode coupon = getCoupons(promotionId, "?from=2026-12-28&to=2026-12-28").data().at("/infos/0");
		assertThat(coupon.get("stock_prepared").asBoolean()).isFalse();
		return coupon.get("id").asLong();
	}
}
