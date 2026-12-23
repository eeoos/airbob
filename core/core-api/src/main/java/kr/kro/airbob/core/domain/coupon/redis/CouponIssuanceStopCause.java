package kr.kro.airbob.core.domain.coupon.redis;

/**
 * 쿠폰 전용 Redis에 적는 발급이 멈춘 원인
 * Redis 연결 장애는 여기에 적을 수 없어 MySQL(coupon_issue_outage)에 기록
 */
public enum CouponIssuanceStopCause {
	/** 가장 오래된 저장 대기가 30초를 넘어 모든 캠페인이 멈춤 */
	SAVE_DELAYED,
	/** 발급 기록을 통째로 잃어 모든 캠페인이 멈춤, 재건해야 풀림 */
	RECORDS_LOST,
	/** 발급할 캠페인인데 발급 정보가 없어 그 캠페인만 멈춤, 재건해야 풀림 */
	CAMPAIGN_RECORDS_MISSING
}
