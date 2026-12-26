package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalDateTime;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.DiscountType;

/** 관리자가 보는 회차의 설정과 재고 준비 여부, 시각은 UTC */
public record PromotionCoupon(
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
	public static PromotionCoupon from(Coupon coupon) {
		return new PromotionCoupon(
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
