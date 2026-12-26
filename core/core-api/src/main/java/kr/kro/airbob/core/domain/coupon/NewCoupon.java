package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;
import java.time.LocalDate;

/**
 * 새 회차, 이벤트 날짜는 한국 날짜
 * 시각은 이벤트 날짜와 한국 시각으로 계산한 Instant이고 엔티티가 UTC로 바꿔 저장
 */
public record NewCoupon(
	Long promotionId,
	LocalDate eventDate,
	String name,
	DiscountType discountType,
	Integer discountValue,
	Integer minPaymentPrice,
	Integer maxDiscountAmount,
	Instant issueStartAt,
	Instant issueEndAt,
	Instant usableFrom,
	Instant usableUntil,
	Boolean isActive,
	Integer totalQuantity) {
}
