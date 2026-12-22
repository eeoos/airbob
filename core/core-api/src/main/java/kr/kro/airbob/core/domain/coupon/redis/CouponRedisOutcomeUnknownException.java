package kr.kro.airbob.core.domain.coupon.redis;

/**
 * 쿠폰 전용 Redis가 명령을 실행했는지 모르는 실패
 * 보낸 뒤의 끊김과 제한 시간 초과처럼 실행되지 않았다고 단정할 수 없는 모든 경우
 */
public class CouponRedisOutcomeUnknownException extends RuntimeException {

	public CouponRedisOutcomeUnknownException(Throwable cause) {
		super("The outcome of the coupon Redis command is unknown.", cause);
	}
}
