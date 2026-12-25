package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.querydsl.core.annotations.QueryProjection;

public record CouponCampaignProjection(
	Long id,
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
	Integer savedCount,
	LocalDate eventDate) {
	@QueryProjection
	public CouponCampaignProjection {
	}
}
