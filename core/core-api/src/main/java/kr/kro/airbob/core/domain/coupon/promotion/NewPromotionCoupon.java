package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalTime;

import kr.kro.airbob.core.domain.coupon.DiscountType;

/** 이벤트의 새 회차, 날짜와 발급 시각은 한국 값, null이면 이벤트 값을 쓰고 활성 여부는 활성 */
public record NewPromotionCoupon(
	LocalDate eventDate,
	String name,
	DiscountType discountType,
	Integer discountValue,
	Integer maxDiscountAmount,
	Integer minPaymentPrice,
	Integer totalQuantity,
	LocalTime issueStartTime,
	LocalTime issueEndTime,
	Integer usableDays,
	Boolean isActive) {
	/** 모두 이벤트 값인 그날의 회차 */
	public static NewPromotionCoupon from(LocalDate eventDate) {
		return new NewPromotionCoupon(eventDate, null, null, null, null, null, null, null, null, null, null);
	}
}
