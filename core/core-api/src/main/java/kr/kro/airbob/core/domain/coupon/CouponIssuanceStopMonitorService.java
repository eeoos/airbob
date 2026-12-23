package kr.kro.airbob.core.domain.coupon;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStop;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 발급이 멈춘 원인을 찾아 운영자에게 알림
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponIssuanceStopMonitorService {

	private static final int FAILURES_OF_OUTAGE = 3;
	private static final int OVERDUE_LIMIT = 1_000;

	private final CouponIssuanceStore store;
	private final CouponIssueSaver saver;
	private final CouponIssuanceStopRecorder recorder;
	private final Clock clock;

	// 이어진 Redis 실패, 주기 작업 하나만 부르고 앱이 다시 뜨면 처음부터 셈
	private int consecutiveFailures;
	private Instant firstFailedAt;

	/**
	 * 한 번의 감시, DB가 멈춰 알림을 남기지 못하면 예외로 끝나고 다음 감시에서 다시 시도
	 * 그사이 원인이 풀려도 알림은 남음
	 */
	public void monitor() {
		List<CouponIssuanceStop> stops;
		try {
			markSavedIssues();
			stops = store.observeStops();
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException failure) {
			recordFailure();
			return;
		}
		recordResponse();
		if (!stops.isEmpty()) {
			stops.forEach(recorder::record);
			store.markStopsAlerted(stops);
		}
	}

	/**
	 * 저장은 끝났는데 저장됨 표시만 실패한 발급의 정리
	 * 남아 있으면 저장이 밀린 것으로 보여 모든 캠페인의 새 발급이 멈춤
	 */
	private void markSavedIssues() {
		List<CouponIssueId> overdue = store.readOverduePending(OVERDUE_LIMIT);
		if (overdue.isEmpty()) {
			return;
		}
		try {
			List<CouponIssueId> saved = saver.findSaved(overdue);
			if (!saved.isEmpty()) {
				store.markSaved(saved);
			}
		} catch (DataAccessException | TransactionException failure) {
			log.warn("Overdue coupon issues were not compared with the database. overdue={}, failure={}",
				overdue.size(), failure.getClass().getName());
		}
	}

	// 재시작처럼 짧은 끊김은 알리지 않도록 세 번 이어서 실패해야 장애로 봄
	private void recordFailure() {
		if (consecutiveFailures++ == 0) {
			firstFailedAt = clock.instant();
		}
		recordOutage();
	}

	private void recordResponse() {
		// DB도 멈춰 있어 남기지 못한 장애, 이미 남겼으면 아무것도 바뀌지 않음
		recordOutage();
		// 장애 기록을 지우지 못해도 다음 감시에서 다시 지우므로 먼저 셈을 되돌림
		consecutiveFailures = 0;
		recorder.clearOutage();
	}

	private void recordOutage() {
		if (consecutiveFailures >= FAILURES_OF_OUTAGE) {
			recorder.recordOutage(firstFailedAt);
		}
	}
}
