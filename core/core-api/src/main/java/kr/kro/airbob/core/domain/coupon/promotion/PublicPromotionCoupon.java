package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalDateTime;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceStatus;
import kr.kro.airbob.core.domain.coupon.DiscountType;

/** 회원과 비회원에게 보이는 오늘 회차, 시각은 UTC이고 발급 상태는 MySQL에 저장된 발급 수로 계산 */
public record PublicPromotionCoupon(
	Long id,
	String name,
	DiscountType discountType,
	Integer discountValue,
	Integer minPaymentPrice,
	Integer maxDiscountAmount,
	LocalDateTime issueStartAt,
	LocalDateTime issueEndAt,
	LocalDateTime usableFrom,
	LocalDateTime usableUntil,
	Integer totalQuantity,
	LocalDate eventDate,
	CouponIssuanceStatus issuanceStatus) {
	public static PublicPromotionCoupon of(Coupon coupon, int savedCount, LocalDateTime now) {
		return new PublicPromotionCoupon(
			coupon.getId(),
			coupon.getName(),
			coupon.getDiscountType(),
			coupon.getDiscountValue(),
			coupon.getMinPaymentPrice(),
			coupon.getMaxDiscountAmount(),
			coupon.getIssueStartAt(),
			coupon.getIssueEndAt(),
			coupon.getUsableFrom(),
			coupon.getUsableUntil(),
			coupon.getTotalQuantity(),
			coupon.getEventDate(),
			CouponIssuanceStatus.resolve(coupon.getIssueStartAt(), coupon.getTotalQuantity(), savedCount, now));
	}
}
