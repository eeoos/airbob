package kr.kro.airbob.core.domain.coupon.daily;

import java.time.LocalDate;
import java.time.LocalDateTime;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.DiscountType;

/** 이벤트 날짜를 정한 캠페인의 설정과 재고 준비 여부, 시각은 UTC */
public record DailyCoupon(
	Long id,
	LocalDate eventDate,
	String name,
	String description,
	DiscountType discountType,
	Integer discountValue,
	Integer minPaymentPrice,
	Integer maxDiscountAmount,
	LocalDateTime issueStartAt,
	LocalDateTime issueEndAt,
	LocalDateTime usableFrom,
	LocalDateTime usableUntil,
	Integer totalQuantity,
	Boolean isActive,
	boolean stockPrepared) {
	public static DailyCoupon from(Coupon coupon) {
		return new DailyCoupon(
			coupon.getId(),
			coupon.getEventDate(),
			coupon.getName(),
			coupon.getDescription(),
			coupon.getDiscountType(),
			coupon.getDiscountValue(),
			coupon.getMinPaymentPrice(),
			coupon.getMaxDiscountAmount(),
			coupon.getIssueStartAt(),
			coupon.getIssueEndAt(),
			coupon.getUsableFrom(),
			coupon.getUsableUntil(),
			coupon.getTotalQuantity(),
			coupon.getIsActive(),
			coupon.isStockPrepared());
	}
}
