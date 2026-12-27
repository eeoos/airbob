package kr.kro.airbob.core.api.controller.v1.coupon.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionCoupon;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PromotionCouponResponseDto {

	public record Create(
		Long id) {
	}

	public record CouponInfo(
		Long id,
		LocalDate eventDate,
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
		Integer totalQuantity,
		int savedCount,
		Boolean isActive,
		boolean stockPrepared) {
		public static CouponInfo from(PromotionCoupon coupon) {
			return new CouponInfo(
				coupon.id(),
				coupon.eventDate(),
				coupon.name(),
				coupon.description(),
				coupon.discountType(),
				coupon.discountValue(),
				coupon.minPaymentPrice(),
				coupon.maxDiscountAmount(),
				CouponTime.toInstant(coupon.issueStartAt()),
				CouponTime.toInstant(coupon.issueEndAt()),
				CouponTime.toInstant(coupon.usableFrom()),
				CouponTime.toInstant(coupon.usableUntil()),
				coupon.totalQuantity(),
				coupon.savedCount(),
				coupon.isActive(),
				coupon.stockPrepared());
		}
	}

	public record CouponInfos(
		List<CouponInfo> infos) {
		public static CouponInfos from(List<PromotionCoupon> coupons) {
			return new CouponInfos(coupons.stream().map(CouponInfo::from).toList());
		}
	}
}
