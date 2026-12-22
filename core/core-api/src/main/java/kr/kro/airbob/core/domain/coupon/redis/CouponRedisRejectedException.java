package kr.kro.airbob.core.domain.coupon.redis;

/**
 * 쿠폰 전용 Redis가 명령을 실행하지 않은 것이 분명한 실패
 * 보내기 전에 연결이 없었거나 Redis가 오류로 답한 경우
 */
public class CouponRedisRejectedException extends RuntimeException {

	public CouponRedisRejectedException(String message, Throwable cause) {
		super(message, cause);
	}
}
