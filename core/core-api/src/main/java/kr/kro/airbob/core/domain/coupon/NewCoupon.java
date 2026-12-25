package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;
import java.time.LocalDate;

/**
 * 새 쿠폰 캠페인
 * 시각은 API가 받은 Instant이고 엔티티가 UTC로 바꿔 저장
 * 이벤트 날짜는 매일 여는 이벤트의 한국 날짜, 이벤트가 아닌 일반 캠페인이면 null
 */
public record NewCoupon(
	String name,
	String description,
	DiscountType discountType,
	Integer discountValue,
	Integer minPaymentPrice,
	Integer maxDiscountAmount,
	Instant issueStartAt,
	Instant issueEndAt,
	Instant usableFrom,
	Instant usableUntil,
	Boolean isActive,
	Integer totalQuantity,
	LocalDate eventDate) {
}
