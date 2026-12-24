package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;

import kr.kro.airbob.core.domain.member.Member;

/**
 * 발급을 거치지 않고 만든 보유 쿠폰
 * 운영에서는 확정된 발급을 묶음 저장이 SQL로 넣으므로 엔티티로 만드는 곳은 테스트뿐임
 */
public final class MemberCouponFixture {

	private MemberCouponFixture() {}

	/** 저장된 회원과 쿠폰이 필요, 발급 번호는 캠페인 안에서 겹치지 않도록 회원 ID를 씀 */
	public static MemberCoupon issued(Member member, Coupon coupon) {
		return MemberCoupon.builder().member(member).coupon(coupon).used(false)
			.issueNumber(Math.toIntExact(member.getId())).issuedAt(Instant.parse("2026-12-24T00:00:00Z")).build();
	}
}
