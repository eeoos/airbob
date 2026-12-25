package kr.kro.airbob.core.domain.coupon.daily;

import java.time.LocalTime;

import kr.kro.airbob.core.domain.coupon.DiscountType;

/** 이벤트 기본값의 부분 수정, null 필드는 유지, 발급 시각은 한국 시각 */
public record DailyCouponPolicyPatch(
	Boolean enabled,
	String name,
	DiscountType discountType,
	Integer discountValue,
	Integer maxDiscountAmount,
	Integer minPaymentPrice,
	Integer totalQuantity,
	LocalTime issueStartTime,
	LocalTime issueEndTime) {
}
