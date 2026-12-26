package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalTime;

import kr.kro.airbob.core.domain.coupon.DiscountType;

/** 새 이벤트, 날짜와 발급 시각은 한국 값, 종료일과 노출 순서가 null이면 이벤트가 기본값을 정함 */
public record NewPromotion(
	String name,
	String couponName,
	String description,
	LocalDate startDate,
	LocalDate endDate,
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
