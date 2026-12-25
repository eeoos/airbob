package kr.kro.airbob.core.domain.coupon.daily;

import java.time.LocalDate;
import java.time.LocalTime;

import kr.kro.airbob.core.domain.coupon.DiscountType;

/**
 * 이벤트의 켜짐 여부와 기본값, 발급 시각은 한국 시각
 * 적용 시작 날짜는 지금의 기본값으로 캠페인을 만들 수 있는 첫 한국 날짜
 */
public record DailyCouponPolicyDetail(
	boolean enabled,
	String name,
	DiscountType discountType,
	Integer discountValue,
	Integer maxDiscountAmount,
	Integer minPaymentPrice,
	Integer totalQuantity,
	LocalTime issueStartTime,
	LocalTime issueEndTime,
	LocalDate appliesFrom) {
	public static DailyCouponPolicyDetail of(DailyCouponPolicy policy, LocalDate appliesFrom) {
		return new DailyCouponPolicyDetail(
			policy.isEnabled(),
			policy.getName(),
			policy.getDiscountType(),
			policy.getDiscountValue(),
			policy.getMaxDiscountAmount(),
			policy.getMinPaymentPrice(),
			policy.getTotalQuantity(),
			policy.getIssueStartTime(),
			policy.getIssueEndTime(),
			appliesFrom);
	}
}
