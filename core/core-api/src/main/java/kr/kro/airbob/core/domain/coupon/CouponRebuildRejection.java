package kr.kro.airbob.core.domain.coupon;

/**
 * 재건을 거절한 이유, 오류 응답의 data에 그대로 실음
 */
public record CouponRebuildRejection(Reason reason) {

	public enum Reason {
		/** 다른 재건이 돌고 있음 */
		ALREADY_RUNNING,
		/** 잃은 발급 기록이 없음 */
		NOTHING_TO_REBUILD,
		/** 멈추기 직전의 발급이 확정됐는지 아직 모를 수 있음 */
		IN_FLIGHT_ISSUES_POSSIBLE,
		/** 확정된 발급 가운데 저장도 격리도 되지 않은 것이 남음 */
		UNSAVED_ISSUES_REMAIN
	}
}
