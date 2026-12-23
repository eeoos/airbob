package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Instant;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponTime;

/**
 * 쿠폰 전용 Redis가 발급을 판정하는 데 쓰는 캠페인 설정, 기준은 DB의 값
 */
public record CouponIssuanceTerms(long couponId, int totalQuantity, Instant issueStartAt, Instant issueEndAt) {

	public static CouponIssuanceTerms from(Coupon coupon) {
		return new CouponIssuanceTerms(coupon.getId(), coupon.getTotalQuantity(),
			CouponTime.toInstant(coupon.getIssueStartAt()), CouponTime.toInstant(coupon.getIssueEndAt()));
	}
}
