package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponTime;

/**
 * 한 번 읽어 여러 요청이 함께 쓰는 이벤트 상세의 데이터
 * 완성된 상세가 아니라 읽은 데이터여서, 읽은 뒤에 발급이 시작되거나 끝나거나 날짜가 바뀌어도 그 시각의 상세를 계산
 * @param coupons 읽은 날부터의 이 이벤트의 회차 모두
 * @param savedCounts coupons 모두의 저장된 발급 수, 회차 ID별
 * @param readAt 읽을 때의 DB 시각(UTC)
 * @param readTick readAt을 받은 바로 뒤의 단조 시계 값(나노초)
 */
record PromotionDetailSnapshot(
	Promotion promotion,
	List<Coupon> coupons,
	Map<Long, Integer> savedCounts,
	LocalDateTime readAt,
	long readTick) {

	/**
	 * 단조 시계가 tick일 때의 상세
	 * 지금 시각은 읽은 DB 시각에 그 뒤 흐른 시간을 더한 값, DB 시각처럼 마이크로초까지
	 */
	PublicPromotionDetail toDetail(long tick) {
		LocalDateTime now = readAt.plusNanos(tick - readTick).truncatedTo(ChronoUnit.MICROS);
		LocalDate today = CouponTime.toKoreanTime(now).toLocalDate();
		Optional<PublicPromotionCoupon> todayCoupon = coupons.stream()
			.filter(coupon -> coupon.getEventDate().equals(today) && coupon.needsIssuanceRecordAt(now))
			.findFirst()
			.map(coupon -> PublicPromotionCoupon.of(coupon, savedCounts.get(coupon.getId()), now));
		LocalDate nextFrom = todayCoupon.isEmpty() ? today : today.plusDays(1);
		return new PublicPromotionDetail(PublicPromotion.from(promotion), todayCoupon,
			promotion.findNextIssueStart(nextFrom, coupons, now), now);
	}
}
