package kr.kro.airbob.core.domain.coupon.redis;

/**
 * 회원 한 명의 발급 여부를 쿠폰 전용 Redis에서 확인한 결과
 */
public enum CouponIssueLookup {
	/** DB에 저장된 발급 */
	SAVED,
	/** 확정됐고 저장을 기다리는 발급, 격리된 발급 포함 */
	SAVING,
	NOT_ISSUED,
	/** 발급되지 않았지만 닫혀 있어, 숨긴 캠페인인지는 DB로 확인 */
	NOT_ISSUED_WHILE_CLOSED,
	/** 적재 완료 표시가 없어 기록을 믿을 수 없음 */
	NOT_READY,
	/** 발급 정보가 없는 캠페인이라 DB로 판정 */
	DATABASE_REQUIRED
}
