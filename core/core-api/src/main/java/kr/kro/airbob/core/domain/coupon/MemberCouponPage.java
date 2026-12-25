package kr.kro.airbob.core.domain.coupon;

import java.util.List;

import kr.kro.airbob.core.support.cursor.dto.CursorResponse;

/** 회원이 보유한 쿠폰 목록 한 페이지 */
public record MemberCouponPage(
	List<MemberCouponProjection> coupons,
	CursorResponse.PageInfo pageInfo) {
}
