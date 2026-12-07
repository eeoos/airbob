package kr.kro.airbob.core.api.controller.v1.coupon.request;

import java.time.Instant;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import kr.kro.airbob.core.domain.coupon.CouponPatch;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.NewCoupon;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class CouponRequestDto {

	public record Quantity(
		@NotNull @Positive Integer totalQuantity) {
	}

	public record Create(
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
		Integer totalQuantity) {
		public NewCoupon toNewCoupon() {
			return new NewCoupon(name, description, discountType, discountValue, minPaymentPrice, maxDiscountAmount,
				issueStartAt, issueEndAt, usableFrom, usableUntil, isActive, totalQuantity);
		}
	}

	public record Update(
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
		Integer totalQuantity) {
		public CouponPatch toPatch() {
			return new CouponPatch(name, description, discountType, discountValue, minPaymentPrice, maxDiscountAmount,
				issueStartAt, issueEndAt, usableFrom, usableUntil, isActive, totalQuantity);
		}
	}
}
