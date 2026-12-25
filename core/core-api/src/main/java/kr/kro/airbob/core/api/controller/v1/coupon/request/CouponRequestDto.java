package kr.kro.airbob.core.api.controller.v1.coupon.request;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantine;
import kr.kro.airbob.core.domain.coupon.CouponPatch;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.NewCoupon;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class CouponRequestDto {

	public record Quantity(
		@NotNull @Positive Integer totalQuantity) {
	}

	public record CancelIssue(
		@NotBlank @NotBlankWhenPresent @Size(max = CouponIssueQuarantine.CANCEL_REASON_MAX_LENGTH) String reason) {
	}

	// 필드 하나만 보고 판정하는 규칙은 여기서 400(C001)
	// 필드 사이 조건(정률 할인 값 100 이하, 기간 순서, 발급 시작이 미래, 시각 범위, 이벤트 날짜와 발급 시작)은 도메인이 400(CP013)
	// 길이는 UTF-16 코드 단위
	public record Create(
		@NotBlank @NotBlankWhenPresent @Size(max = Coupon.TEXT_MAX_LENGTH) String name,
		@Size(max = Coupon.TEXT_MAX_LENGTH) String description,
		@NotNull DiscountType discountType,
		@NotNull @Positive Integer discountValue,
		@PositiveOrZero Integer minPaymentPrice,
		@Positive Integer maxDiscountAmount,
		@NotNull Instant issueStartAt,
		@NotNull Instant issueEndAt,
		@NotNull Instant usableFrom,
		@NotNull Instant usableUntil,
		@NotNull Boolean isActive,
		@NotNull @Positive Integer totalQuantity,
		LocalDate eventDate) {
		public NewCoupon toNewCoupon() {
			return new NewCoupon(name, description, discountType, discountValue, minPaymentPrice, maxDiscountAmount,
				issueStartAt, issueEndAt, usableFrom, usableUntil, isActive, totalQuantity, eventDate);
		}
	}

	// 보낸 값에만 필드 단위 규칙을 적용(생략·null은 유지라 통과)
	// 기존 값과 병합한 설정의 필드 사이 조건은 도메인이 400(CP013)
	public record Update(
		@NotBlankWhenPresent @Size(max = Coupon.TEXT_MAX_LENGTH) String name,
		@Size(max = Coupon.TEXT_MAX_LENGTH) String description,
		DiscountType discountType,
		@Positive Integer discountValue,
		@PositiveOrZero Integer minPaymentPrice,
		@Positive Integer maxDiscountAmount,
		Instant issueStartAt,
		Instant issueEndAt,
		Instant usableFrom,
		Instant usableUntil,
		Boolean isActive,
		@Positive Integer totalQuantity) {
		public CouponPatch toPatch() {
			return new CouponPatch(name, description, discountType, discountValue, minPaymentPrice, maxDiscountAmount,
				issueStartAt, issueEndAt, usableFrom, usableUntil, isActive, totalQuantity);
		}
	}
}
