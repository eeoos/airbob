package kr.kro.airbob.core.domain.coupon.redis;

/**
 * 쿠폰 전용 Redis의 키
 * campaign:{id}는 total·start·end·last·unsaved·closed·suspended를 담은 hash, 이 키가 있으면 발급 정보가 있는 캠페인
 * closed는 설정을 바꾸는 중에만 있고 값은 닫을 때마다 다름, suspended는 이벤트가 꺼진 캠페인에만 있음
 * members는 회원 ID마다 "번호:확정 시각:U(저장 안 됨) 또는 S(저장됨)", returned는 다시 줄 수 있는 번호
 * 시각은 모두 UTC 마이크로초
 */
final class CouponRedisKeys {

	/** 적재 완료 표시, 없으면 모든 발급을 멈춤 */
	static final String READY = "ready";
	/** 저장 대기, 값은 발급 식별자이고 점수는 대기를 시작한 시각 */
	static final String PENDING = "pending";
	/** 다시 발행할 시각, 값은 발급 식별자 */
	static final String PUBLISH_DUE = "publish-due";
	/** 닫힌 캠페인 ID */
	static final String CLOSED = "closed";
	/** 발급 종료, 값은 캠페인 ID */
	static final String ENDS = "ends";
	/** 발급이 멈춘 원인 */
	static final String STOPS = "stops";

	private CouponRedisKeys() {}

	static String toCampaignKey(long couponId) {
		return "campaign:" + couponId;
	}

	static String toMembersKey(long couponId) {
		return toCampaignKey(couponId) + ":members";
	}

	static String toReturnedKey(long couponId) {
		return toCampaignKey(couponId) + ":returned";
	}
}
