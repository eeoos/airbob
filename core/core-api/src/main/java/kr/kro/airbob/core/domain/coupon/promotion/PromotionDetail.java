package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalTime;

import kr.kro.airbob.core.domain.coupon.DiscountType;

/** 관리자가 보는 이벤트의 모든 값, 날짜와 발급 시각은 한국 값 */
public record PromotionDetail(
	Long id,
	String name,
	String couponName,
	String description,
	String imageUrl,
	LocalDate startDate,
	LocalDate endDate,
	boolean isActive,
	Integer displayOrder,
	DiscountType discountType,
	Integer discountValue,
	Integer maxDiscountAmount,
	Integer minPaymentPrice,
	Integer totalQuantity,
	LocalTime issueStartTime,
	LocalTime issueEndTime,
	Integer usableDays) {
	public static PromotionDetail from(Promotion promotion) {
		return new PromotionDetail(
			promotion.getId(),
			promotion.getName(),
			promotion.getCouponName(),
			promotion.getDescription(),
			promotion.getImageUrl(),
			promotion.getStartDate(),
			promotion.getEndDate(),
			promotion.isActive(),
			promotion.getDisplayOrder(),
			promotion.getDiscountType(),
			promotion.getDiscountValue(),
			promotion.getMaxDiscountAmount(),
			promotion.getMinPaymentPrice(),
			promotion.getTotalQuantity(),
			promotion.getIssueStartTime(),
			promotion.getIssueEndTime(),
			promotion.getUsableDays());
	}
}
