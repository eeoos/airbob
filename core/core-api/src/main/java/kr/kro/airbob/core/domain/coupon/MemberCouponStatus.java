package kr.kro.airbob.core.domain.coupon;

/**
 * 보유 쿠폰의 상태
 * 판정은 보유 쿠폰 조회 SQL의 CASE 식 하나(MemberCouponRepositoryImpl)에서 하고, 목록의 상태와 필터가 그 식을 함께 사용
 * 적용 순서는 USED, EXPIRED, UPCOMING, AVAILABLE
 */
public enum MemberCouponStatus {
	UPCOMING, // 사용 시작 전인 미사용 쿠폰
	AVAILABLE, // 사용 기간 안의 미사용 쿠폰
	USED, // 예약에 사용 처리된 쿠폰, 사용 기간은 보지 않음
	EXPIRED // 사용 종료 시각에 도달한 미사용 쿠폰
}
