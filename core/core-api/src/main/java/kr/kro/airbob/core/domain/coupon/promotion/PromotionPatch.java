package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalTime;

import kr.kro.airbob.core.domain.coupon.DiscountType;

/** 이벤트의 부분 수정, null 필드는 유지, 날짜와 발급 시각은 한국 값 */
public record PromotionPatch(
	String name,
	String couponName,
	String description,
	LocalDate startDate,
	LocalDate endDate,
	Boolean isActive,
	Integer displayOrder,
	DiscountType discountType,
	Integer discountValue,
	Integer maxDiscountAmount,
	Integer minPaymentPrice,
	Integer totalQuantity,
	LocalTime issueStartTime,
	LocalTime issueEndTime,
	Integer usableDays) {
}
