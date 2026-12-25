package kr.kro.airbob.core.api.controller.v1.coupon.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.daily.DailyCoupon;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class DailyCouponResponseDto {

	public record DailyCouponInfo(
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
		Boolean isActive,
		boolean stockPrepared) {
		public static DailyCouponInfo from(DailyCoupon coupon) {
			return new DailyCouponInfo(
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
				coupon.isActive(),
				coupon.stockPrepared());
		}
	}

	public record DailyCouponInfos(
		List<DailyCouponInfo> infos) {
		public static DailyCouponInfos from(List<DailyCoupon> coupons) {
			return new DailyCouponInfos(coupons.stream().map(DailyCouponInfo::from).toList());
		}
	}
}
