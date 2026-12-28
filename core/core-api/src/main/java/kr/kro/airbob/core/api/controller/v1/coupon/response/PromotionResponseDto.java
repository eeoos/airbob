package kr.kro.airbob.core.api.controller.v1.coupon.response;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

import kr.kro.airbob.core.domain.coupon.CouponIssuanceStatus;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionDetail;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionItem;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotion;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotionCoupon;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotionDetail;
import kr.kro.airbob.core.domain.image.ImageUpload;
import kr.kro.airbob.core.domain.image.ImageUploads;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PromotionResponseDto {

	public record Create(
		Long id) {
	}

	/** 이미지가 한 장이라 업로드 주소 하나와 만료 시각을 함께 담음 */
	public record IssueImageUpload(
		UUID uploadId,
		String uploadUrl,
		Instant expiresAt) {
		public static IssueImageUpload from(ImageUploads issued) {
			ImageUpload upload = issued.uploads().getFirst();
			return new IssueImageUpload(upload.uploadId(), upload.uploadUrl(), issued.expiresAt());
		}
	}

	public record ConfirmImage(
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
		public static PromotionInfo from(PromotionItem promotion) {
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

	/** 목록의 한 건과 같은 칸에 적용이 시작되는 날짜를 더한 응답 */
	public record PromotionDetailInfo(
		@JsonUnwrapped PromotionInfo promotion,
		LocalDate appliesFrom) {
		public static PromotionDetailInfo from(PromotionDetail detail) {
			return new PromotionDetailInfo(PromotionInfo.from(detail.promotion()), detail.appliesFrom());
		}
	}

	public record PromotionInfos(
		List<PromotionInfo> infos) {
		public static PromotionInfos from(List<PromotionItem> promotions) {
			return new PromotionInfos(promotions.stream().map(PromotionInfo::from).toList());
		}
	}

	/** 회원과 비회원에게 보이는 이벤트 */
	public record PublicPromotionInfo(
		Long id,
		String name,
		String description,
		String imageUrl,
		LocalDate startDate,
		LocalDate endDate) {
		public static PublicPromotionInfo from(PublicPromotion promotion) {
			return new PublicPromotionInfo(
				promotion.id(),
				promotion.name(),
				promotion.description(),
				promotion.imageUrl(),
				promotion.startDate(),
				promotion.endDate());
		}
	}

	public record PublicPromotionInfos(
		List<PublicPromotionInfo> infos) {
		public static PublicPromotionInfos from(List<PublicPromotion> promotions) {
			return new PublicPromotionInfos(promotions.stream().map(PublicPromotionInfo::from).toList());
		}
	}

	/** 회원과 비회원에게 보이는 오늘 회차 */
	public record PublicCouponInfo(
		Long id,
		String name,
		DiscountType discountType,
		Integer discountValue,
		Integer minPaymentPrice,
		Integer maxDiscountAmount,
		Instant issueStartAt,
		Instant issueEndAt,
		Instant usableFrom,
		Instant usableUntil,
		Integer totalQuantity,
		LocalDate eventDate,
		CouponIssuanceStatus issuanceStatus) {
		public static PublicCouponInfo from(PublicPromotionCoupon coupon) {
			return new PublicCouponInfo(
				coupon.id(),
				coupon.name(),
				coupon.discountType(),
				coupon.discountValue(),
				coupon.minPaymentPrice(),
				coupon.maxDiscountAmount(),
				CouponTime.toInstant(coupon.issueStartAt()),
				CouponTime.toInstant(coupon.issueEndAt()),
				CouponTime.toInstant(coupon.usableFrom()),
				CouponTime.toInstant(coupon.usableUntil()),
				coupon.totalQuantity(),
				coupon.eventDate(),
				coupon.issuanceStatus());
		}
	}

	/** 목록의 한 건과 같은 칸에 오늘 회차와 다음에 열리는 시각(없으면 null), 이를 정한 서버 시각을 더한 응답 */
	public record PublicPromotionDetailInfo(
		@JsonUnwrapped PublicPromotionInfo promotion,
		PublicCouponInfo coupon,
		Instant nextIssueStartAt,
		Instant serverTime) {
		public static PublicPromotionDetailInfo from(PublicPromotionDetail detail) {
			return new PublicPromotionDetailInfo(
				PublicPromotionInfo.from(detail.promotion()),
				detail.coupon().map(PublicCouponInfo::from).orElse(null),
				detail.nextIssueStartAt().map(CouponTime::toInstant).orElse(null),
				CouponTime.toInstant(detail.serverTime()));
		}
	}
}
