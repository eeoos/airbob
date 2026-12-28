package kr.kro.airbob.core.api.controller.v1.coupon.request;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.NewPromotion;
import kr.kro.airbob.core.domain.coupon.promotion.Promotion;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionPatch;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PromotionRequestDto {

	// 필드 하나만 보고 판정하는 규칙은 여기서 400(C001)
	// 필드 사이 조건(정률 100 이하, 발급 시작이 종료보다 앞, 종료일이 시작일 이후)과 발급 시작 01시 이후는 도메인이 400(CP013)
	// 길이는 UTF-16 코드 단위
	public record Create(
		@NotBlank @NotBlankWhenPresent @Size(max = Coupon.TEXT_MAX_LENGTH) String name,
		@NotBlank @NotBlankWhenPresent @Size(max = Coupon.TEXT_MAX_LENGTH) String couponName,
		@Size(max = Promotion.DESCRIPTION_MAX_LENGTH) String description,
		@NotNull LocalDate startDate,
		LocalDate endDate,
		@PositiveOrZero Integer displayOrder,
		@NotNull DiscountType discountType,
		@NotNull @Positive Integer discountValue,
		@Positive Integer maxDiscountAmount,
		@PositiveOrZero Integer minPaymentPrice,
		@NotNull @Positive Integer totalQuantity,
		@NotNull @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm[:ss]") LocalTime issueStartTime,
		@NotNull @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm[:ss]") LocalTime issueEndTime,
		@NotNull @Min(1) @Max(Promotion.MAX_USABLE_DAYS) Integer usableDays) {
		public NewPromotion toNewPromotion() {
			return new NewPromotion(name, couponName, description, startDate, endDate, displayOrder, discountType,
				discountValue, maxDiscountAmount, minPaymentPrice, totalQuantity, issueStartTime, issueEndTime,
				usableDays);
		}
	}

	// 보낸 값에만 만들기와 같은 필드 단위 규칙을 적용(생략·null은 유지라 통과)
	// 기존 값과 합친 이벤트의 조건은 도메인이 400(CP013)
	public record Update(
		@NotBlankWhenPresent @Size(max = Coupon.TEXT_MAX_LENGTH) String name,
		@NotBlankWhenPresent @Size(max = Coupon.TEXT_MAX_LENGTH) String couponName,
		@Size(max = Promotion.DESCRIPTION_MAX_LENGTH) String description,
		LocalDate startDate,
		LocalDate endDate,
		Boolean isActive,
		@PositiveOrZero Integer displayOrder,
		DiscountType discountType,
		@Positive Integer discountValue,
		@Positive Integer maxDiscountAmount,
		@PositiveOrZero Integer minPaymentPrice,
		@Positive Integer totalQuantity,
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm[:ss]") LocalTime issueStartTime,
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm[:ss]") LocalTime issueEndTime,
		@Min(1) @Max(Promotion.MAX_USABLE_DAYS) Integer usableDays) {
		public PromotionPatch toPatch() {
			return new PromotionPatch(name, couponName, description, startDate, endDate, isActive, displayOrder,
				discountType, discountValue, maxDiscountAmount, minPaymentPrice, totalQuantity, issueStartTime,
				issueEndTime, usableDays);
		}
	}

	// 받을 수 있는 형식과 크기는 ImageFileValidator가 판정
	public record IssueImageUpload(
		@NotNull String contentType,
		@NotNull Long size) {
		public NewImageUpload toNewImageUpload() {
			return new NewImageUpload(contentType, size);
		}
	}

	public record ConfirmImage(
		@NotNull UUID uploadId) {
	}
}
