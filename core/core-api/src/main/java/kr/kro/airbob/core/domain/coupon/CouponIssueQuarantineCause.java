package kr.kro.airbob.core.domain.coupon;

/**
 * 다시 해도 저장할 수 없는 발급의 원인
 * 여기에 없는 실패는 모두 일시 장애로 보고 저장될 때까지 다시 시도
 */
public enum CouponIssueQuarantineCause {
	UNREADABLE_MESSAGE,
	MEMBER_NOT_FOUND,
	COUPON_NOT_FOUND,
	NUMBER_CONFLICT,
	OVER_TOTAL_QUANTITY
}
