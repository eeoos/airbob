package kr.kro.airbob.core.domain.coupon.promotion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceStatus;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.DiscountType;

@DisplayName("한 번 읽은 데이터로 계산하는 이벤트 상세")
class PromotionDetailSnapshotTest {

	private static final long PROMOTION_ID = 1L;
	private static final LocalDate TODAY = LocalDate.of(2026, 12, 28);
	private static final LocalDate TOMORROW = TODAY.plusDays(1);
	// 단조 시계의 값은 시작점이 정해져 있지 않아 음수일 수 있음
	private static final long READ_TICK = -300L;

	@Test
	@DisplayName("발급 시작 전에 읽은 데이터로도 시작 1마이크로초 전까지 UPCOMING이고 정각부터 OPEN이다")
	void opensAtIssueStart() {
		PromotionDetailSnapshot snapshot = snapshotReadAt(TODAY.atTime(11, 59, 59, 500_000_000),
			List.of(coupon(10L, TODAY)), Map.of(10L, 0));

		PublicPromotionDetail before = detailAfter(snapshot, Duration.ofMillis(500).minusNanos(1_000));
		PublicPromotionDetail started = detailAfter(snapshot, Duration.ofMillis(500));

		assertThat(before.coupon().orElseThrow().issuanceStatus()).isEqualTo(CouponIssuanceStatus.UPCOMING);
		assertThat(before.serverTime()).isEqualTo(utc(TODAY.atTime(11, 59, 59, 999_999_000)));
		assertThat(started.coupon().orElseThrow().issuanceStatus()).isEqualTo(CouponIssuanceStatus.OPEN);
		assertThat(started.serverTime()).isEqualTo(utc(TODAY.atTime(12, 0)));
		assertThat(List.of(before, started)).extracting(PublicPromotionDetail::nextIssueStartAt)
			.allSatisfy(next -> assertThat(next).contains(utc(TOMORROW.atTime(12, 0))));
	}

	@Test
	@DisplayName("발급 종료 전에 읽은 데이터로도 종료 1마이크로초 전까지 회차가 나오고 정각부터 나오지 않는다")
	void hidesCouponAtIssueEnd() {
		PromotionDetailSnapshot snapshot = snapshotReadAt(TODAY.atTime(17, 59, 59, 500_000_000),
			List.of(coupon(10L, TODAY)), Map.of(10L, 0));

		PublicPromotionDetail before = detailAfter(snapshot, Duration.ofMillis(500).minusNanos(1_000));
		PublicPromotionDetail ended = detailAfter(snapshot, Duration.ofMillis(500));

		assertThat(before.coupon()).map(PublicPromotionCoupon::id).contains(10L);
		assertThat(ended.coupon()).isEmpty();
		assertThat(ended.nextIssueStartAt()).contains(utc(TOMORROW.atTime(12, 0)));
	}

	@Test
	@DisplayName("한국 날짜가 바뀌기 전에 읽은 데이터로도 자정부터 새 오늘의 회차와 그 회차의 저장된 발급 수를 쓴다")
	void showsCouponOfNewDate() {
		PromotionDetailSnapshot snapshot = snapshotReadAt(TODAY.atTime(23, 59, 59, 500_000_000),
			List.of(coupon(10L, TODAY), coupon(11L, TOMORROW)), Map.of(10L, 0, 11L, 100));

		PublicPromotionDetail before = detailAfter(snapshot, Duration.ofMillis(500).minusNanos(1_000));
		PublicPromotionDetail nextDay = detailAfter(snapshot, Duration.ofMillis(500));
		PublicPromotionDetail nextDayStarted = detailAfter(snapshot, Duration.ofMillis(500).plusHours(12));

		assertThat(before.coupon()).isEmpty();
		assertThat(before.nextIssueStartAt()).contains(utc(TOMORROW.atTime(12, 0)));
		assertThat(nextDay.coupon().orElseThrow().eventDate()).isEqualTo(TOMORROW);
		assertThat(nextDay.coupon().orElseThrow().issuanceStatus()).isEqualTo(CouponIssuanceStatus.UPCOMING);
		assertThat(nextDay.nextIssueStartAt()).contains(utc(TOMORROW.plusDays(1).atTime(12, 0)));
		assertThat(nextDayStarted.coupon().orElseThrow().issuanceStatus()).isEqualTo(CouponIssuanceStatus.SOLD_OUT);
	}

	@Test
	@DisplayName("흐른 시간의 마이크로초보다 작은 부분은 버려, 발급 시작에 1나노초 모자라면 UPCOMING이다")
	void truncatesElapsedTimeToMicros() {
		PromotionDetailSnapshot snapshot = snapshotReadAt(TODAY.atTime(11, 59, 59),
			List.of(coupon(10L, TODAY)), Map.of(10L, 0));

		PublicPromotionDetail detail = detailAfter(snapshot, Duration.ofSeconds(1).minusNanos(1));

		assertThat(detail.serverTime()).isEqualTo(utc(TODAY.atTime(11, 59, 59, 999_999_000)));
		assertThat(detail.coupon().orElseThrow().issuanceStatus()).isEqualTo(CouponIssuanceStatus.UPCOMING);
	}

	/** 한국 시각 koreanTime에 읽은 상시 이벤트 */
	private static PromotionDetailSnapshot snapshotReadAt(LocalDateTime koreanTime, List<Coupon> coupons,
		Map<Long, Integer> savedCounts) {
		Promotion promotion = Promotion.builder().id(PROMOTION_ID).name("매일 정오 쿠폰").couponName("고객 감사 쿠폰")
			.startDate(TODAY.minusDays(3)).endDate(Promotion.PERPETUAL_END_DATE).isActive(true).displayOrder(1)
			.discountType(DiscountType.PERCENTAGE).discountValue(10).totalQuantity(100)
			.issueStartTime(LocalTime.of(12, 0)).issueEndTime(LocalTime.of(18, 0)).usableDays(1).build();
		return new PromotionDetailSnapshot(promotion, coupons, savedCounts, utc(koreanTime), READ_TICK);
	}

	/** 그날 12시부터 18시까지 100장을 발급하는, 재고까지 준비한 회차 */
	private static Coupon coupon(long id, LocalDate eventDate) {
		return Coupon.builder().id(id).promotionId(PROMOTION_ID).eventDate(eventDate).name("고객 감사 쿠폰")
			.discountType(DiscountType.PERCENTAGE).discountValue(10)
			.issueStartAt(utc(eventDate.atTime(12, 0))).issueEndAt(utc(eventDate.atTime(18, 0)))
			.usableFrom(utc(eventDate.atTime(12, 0))).usableUntil(utc(eventDate.atTime(23, 59, 59)))
			.isActive(true).totalQuantity(100).stockPreparedAt(utc(eventDate.atStartOfDay())).build();
	}

	private static PublicPromotionDetail detailAfter(PromotionDetailSnapshot snapshot, Duration elapsed) {
		return snapshot.toDetail(READ_TICK + elapsed.toNanos());
	}

	private static LocalDateTime utc(LocalDateTime koreanTime) {
		return CouponTime.toUtc(CouponTime.fromKoreanTime(koreanTime));
	}
}
