package kr.kro.airbob.core.domain.coupon;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 격리된 발급의 취소
 * 취소하기로 정한 것을 먼저 커밋하고, 재고와 회원 기록을 되돌리는 일은 실패해도 다시 이어서 끝냄
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponIssueCancelService {

	private final CouponIssueQuarantineProcessor quarantineProcessor;
	private final CouponIssuanceStore store;

	/**
	 * 취소하고 재고를 되돌림, 되돌리지 못했으면 다음 finishCanceling이 끝냄
	 * @throws CoreException 쿠폰 Redis가 응답하지 않으면 아무것도 바꾸지 않고 COUPON_ISSUANCE_UNAVAILABLE,
	 * 없는 식별자면 COUPON_ISSUE_QUARANTINE_NOT_FOUND, 지금 격리된 발급이 아니면 COUPON_ISSUE_NOT_QUARANTINED
	 */
	public void cancel(Long quarantineId, String reason) {
		requireRedis();
		finishCanceling(quarantineProcessor.startCanceling(quarantineId, reason));
	}

	/** 도중에 멈춘 취소를 모두 이어서 끝냄 */
	public void finishCanceling() {
		quarantineProcessor.readCancelingCouponIds().forEach(this::finishCanceling);
	}

	private void finishCanceling(Long couponId) {
		try {
			quarantineProcessor.finishCanceling(couponId);
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException | DataAccessException
			| TransactionException failure) {
			log.warn("Coupon issue cancellations are not finished yet. couponId={}, failure={}", couponId,
				failure.getClass().getName());
		}
	}

	private void requireRedis() {
		try {
			store.requireResponse();
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException failure) {
			throw new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE, failure);
		}
	}
}
