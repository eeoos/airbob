package kr.kro.airbob.core.domain.coupon.repository.projection;

/**
 * 어느 회원이 어느 캠페인의 쿠폰을 갖고 있는지
 */
public interface CouponHolderProjection {

	Long getMemberId();

	Long getCouponId();
}
