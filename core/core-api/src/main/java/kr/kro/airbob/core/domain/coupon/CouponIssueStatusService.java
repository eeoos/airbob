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
 * 쿠폰 발급 결과 확인
 * 쿠폰 전용 Redis의 기록으로 답하고, 그 기록만으로 알 수 없는 캠페인만 DB로 판정
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponIssueStatusService {

	private final CouponIssuanceStore store;
	private final CouponReader couponReader;

	/**
	 * @throws CoreException 숨긴 캠페인이면 COUPON_NOT_FOUND, 발급됐는지 알 수 없으면 COUPON_ISSUE_RESULT_UNKNOWN
	 */
	public CouponIssueStatus getIssueStatus(Long couponId, Long memberId) {
		try {
			return switch (store.find(couponId, memberId)) {
				case SAVED -> CouponIssueStatus.SAVED;
				case SAVING -> CouponIssueStatus.SAVING;
				case NOT_ISSUED -> CouponIssueStatus.NOT_ISSUED;
				case NOT_ISSUED_WHILE_CLOSED -> {
					couponReader.readPrepared(couponId);
					yield CouponIssueStatus.NOT_ISSUED;
				}
				case NOT_READY -> throw new CoreException(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN);
				case DATABASE_REQUIRED -> couponReader.findIssueStatus(couponId, memberId)
					.orElseThrow(() -> new CoreException(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN));
			};
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException | DataAccessException
			| TransactionException failure) {
			// 장애 중에는 요청마다 실패하므로 스택 트레이스 없이 종류만 남김
			log.warn("The status of a coupon issue was not read. couponId={}, failure={}", couponId,
				failure.getClass().getName());
			throw new CoreException(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN);
		}
	}
}
