package kr.kro.airbob.core.domain.coupon;

/**
 * 격리한 발급의 처리 상태
 */
public enum CouponIssueQuarantineStatus {
	/** 격리됨, 다시 저장하거나 취소할 수 있음 */
	QUARANTINED,
	/** 격리가 풀려 저장을 기다림 */
	RETRYING,
	SAVED,
	/** 취소하기로 했고 재고를 돌려주는 중 */
	CANCELING,
	CANCELED
}
