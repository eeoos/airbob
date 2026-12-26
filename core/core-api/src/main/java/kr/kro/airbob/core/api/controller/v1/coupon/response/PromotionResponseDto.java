package kr.kro.airbob.core.api.controller.v1.coupon.response;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionDetail;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PromotionResponseDto {

	public record Create(
		Long id) {
	}

	public record UploadImage(
		String imageUrl) {
	}

	/** 발급 시각은 초가 0이어도 HH:mm:ss로 응답 */
	public record PromotionInfo(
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
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm:ss") LocalTime issueStartTime,
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm:ss") LocalTime issueEndTime,
		Integer usableDays) {
		public static PromotionInfo from(PromotionDetail promotion) {
			return new PromotionInfo(
				promotion.id(),
				promotion.name(),
				promotion.couponName(),
				promotion.description(),
				promotion.imageUrl(),
				promotion.startDate(),
				promotion.endDate(),
				promotion.isActive(),
				promotion.displayOrder(),
				promotion.discountType(),
				promotion.discountValue(),
				promotion.maxDiscountAmount(),
				promotion.minPaymentPrice(),
				promotion.totalQuantity(),
				promotion.issueStartTime(),
				promotion.issueEndTime(),
				promotion.usableDays());
		}
	}

	public record PromotionInfos(
		List<PromotionInfo> infos) {
		public static PromotionInfos from(List<PromotionDetail> promotions) {
			return new PromotionInfos(promotions.stream().map(PromotionInfo::from).toList());
		}
	}
}
