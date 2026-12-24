package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssuePublisher;
import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder;
import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder.IssueResult;
import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricResultResolver;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 쿠폰 발급
 * 쿠폰 전용 Redis가 판정하고 확정하며, 쿠폰함 저장은 발행된 메시지의 소비자가 이어서 함
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponIssueService {

	/** 요청 시작부터 답할 때까지의 제한, 첫 연결과 스크립트 재전송, 발행 시작에 묶인 시간까지 포함 */
	private static final long RESPONSE_LIMIT_NANOS = TimeUnit.SECONDS.toNanos(2);

	private final CouponIssuanceStore store;
	private final CouponIssuePublisher publisher;
	private final CouponReader couponReader;
	private final CouponIssueMetricRecorder metrics;

	/**
	 * 확정됐고 브로커가 발행을 받았으면 정상 반환
	 * @throws CoreException 발급되지 않았으면 그 이유, 제한 시간 안에 알 수 없으면 COUPON_ISSUE_RESULT_UNKNOWN
	 */
	public void issue(Long couponId, Long memberId) {
		long startedAt = System.nanoTime();
		IssueResult result = IssueResult.ERROR;
		try {
			awaitPublished(startIssuing(couponId, memberId), startedAt);
			result = IssueResult.SUCCESS;
		} catch (RuntimeException failure) {
			result = CouponIssueMetricResultResolver.issueResult(failure);
			throw failure;
		} finally {
			metrics.recordIssue(result, System.nanoTime() - startedAt);
		}
	}

	// 요청 스레드가 묶이지 않도록 따로 실행, 답한 뒤에 확정되더라도 발행까지 이어서 함
	private Future<Void> startIssuing(long couponId, long memberId) {
		FutureTask<Void> issuing = new FutureTask<>(() -> {
			CouponIssueJudgment judgment = store.issue(couponId, memberId);
			requireConfirmed(couponId, judgment);
			judgment.issueId().ifPresent(issueId -> publisher.publish(issueId).join());
			return null;
		});
		Thread.ofVirtual().name("coupon-issue").start(issuing);
		return issuing;
	}

	private void awaitPublished(Future<Void> issuing, long startedAt) {
		try {
			issuing.get(RESPONSE_LIMIT_NANOS - (System.nanoTime() - startedAt), TimeUnit.NANOSECONDS);
		} catch (ExecutionException failure) {
			throw toCoreException(failure.getCause());
		} catch (TimeoutException slow) {
			throw new CoreException(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN);
		} catch (InterruptedException interruption) {
			Thread.currentThread().interrupt();
			throw new CoreException(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN, interruption);
		}
	}

	// 실행되지 않은 것이 분명한 실패만 발급되지 않았다고 답함
	// 장애 중에는 요청마다 실패하므로, 원인(스택 트레이스)은 예상하지 못한 실패에만 붙임
	private static CoreException toCoreException(Throwable failure) {
		if (failure instanceof CoreException rejection) {
			return rejection;
		}
		if (failure instanceof CouponRedisRejectedException) {
			return new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE);
		}
		boolean publishFailed = failure instanceof CompletionException;
		return failure instanceof CouponRedisOutcomeUnknownException || publishFailed
			? new CoreException(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN)
			: new CoreException(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN, failure);
	}

	private void requireConfirmed(long couponId, CouponIssueJudgment judgment) {
		switch (judgment.result()) {
			case CONFIRMED -> {}
			case ENDED -> throw new CoreException(ErrorType.COUPON_NOT_FOUND);
			case NOT_STARTED -> throw new CoreException(ErrorType.COUPON_NOT_ISSUABLE);
			case ALREADY_ISSUED -> throw new CoreException(ErrorType.COUPON_ALREADY_ISSUED);
			case SOLD_OUT -> throw new CoreException(ErrorType.COUPON_SOLD_OUT);
			case NOT_READY, CLOSED, SAVE_DELAYED -> throw new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE);
			case DATABASE_REQUIRED -> throw rejectByDatabase(couponId, judgment.judgedAt());
		}
	}

	/** 발급 정보가 없거나 시작 전에 닫힌 캠페인의 거절 이유, 시각은 Redis가 판정한 시각 */
	private CoreException rejectByDatabase(long couponId, Instant judgedAt) {
		LocalDateTime now = CouponTime.toUtc(judgedAt);
		Coupon coupon;
		try {
			coupon = couponReader.readListed(couponId, now);
		} catch (DataAccessException | TransactionException failure) {
			// 이유를 찾지 못해도 발급되지 않은 것은 분명함
			log.warn("The reason for a rejected issue was not read. couponId={}, failure={}", couponId,
				failure.getClass().getName());
			return new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE);
		}
		if (now.isBefore(coupon.getIssueStartAt())) {
			return new CoreException(ErrorType.COUPON_NOT_ISSUABLE);
		}
		recordCampaignMissing(coupon);
		return new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE);
	}

	/** 기록하지 못해도 발급되지 않은 것은 그대로, 다음 요청이 다시 기록 */
	private void recordCampaignMissing(Coupon coupon) {
		try {
			store.recordCampaignMissing(coupon.getId(), CouponTime.toInstant(coupon.getIssueEndAt()));
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException failure) {
			log.warn("A campaign without issuance information was not recorded. couponId={}, failure={}",
				coupon.getId(), failure.getClass().getName());
		}
	}
}
