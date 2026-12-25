package kr.kro.airbob.core.domain.coupon;

import java.util.List;

import lombok.Getter;

/**
 * 내 쿠폰 목록의 필터, 필터마다 목록에 나오는 보유 상태의 묶음
 * 상태 규칙은 갖지 않고, 조회 SQL이 판정한 상태가 묶음에 드는지만 봄
 */
@Getter
public enum MemberCouponFilterType {
	AVAILABLE(MemberCouponStatus.AVAILABLE), // 예약에 쓸 쿠폰
	CURRENT(MemberCouponStatus.AVAILABLE, MemberCouponStatus.UPCOMING), // 쿠폰함의 보유 쿠폰
	HISTORY(MemberCouponStatus.USED, MemberCouponStatus.EXPIRED); // 쿠폰함의 사용 완료·만료 쿠폰

	private final List<MemberCouponStatus> statuses;

	MemberCouponFilterType(MemberCouponStatus... statuses) {
		this.statuses = List.of(statuses);
	}
}
