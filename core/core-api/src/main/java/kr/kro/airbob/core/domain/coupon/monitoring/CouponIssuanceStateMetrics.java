package kr.kro.airbob.core.domain.coupon.monitoring;

import java.time.Duration;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponPendingIssues;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;
import lombok.extern.slf4j.Slf4j;

/**
 * 저장을 기다리는 발급과 격리된 발급의 상태 지표
 * 마지막으로 읽은 값이며, 읽지 못하면 옛 값 대신 NaN으로 비움
 */
@Slf4j
@Component
public class CouponIssuanceStateMetrics {

	public static final String PENDING_COUNT = "coupon.issue.pending.count";
	public static final String PENDING_OLDEST_AGE = "coupon.issue.pending.oldest.age";
	public static final String QUARANTINED_COUNT = "coupon.issue.quarantined.count";
	private static final double MILLIS_PER_SECOND = 1_000.0;

	private final CouponIssuanceStore store;
	private final CouponIssueQuarantineRepository quarantineRepository;
	private volatile double pendingCount = Double.NaN;
	private volatile double pendingOldestAgeSeconds = Double.NaN;
	private volatile double quarantinedCount = Double.NaN;

	public CouponIssuanceStateMetrics(MeterRegistry meterRegistry, CouponIssuanceStore store,
		CouponIssueQuarantineRepository quarantineRepository) {
		this.store = store;
		this.quarantineRepository = quarantineRepository;
		Gauge.builder(PENDING_COUNT, () -> pendingCount)
			.description("Confirmed coupon issues not saved in MySQL yet").register(meterRegistry);
		Gauge.builder(PENDING_OLDEST_AGE, () -> pendingOldestAgeSeconds).baseUnit("seconds")
			.description("Waiting time of the oldest confirmed coupon issue not saved yet").register(meterRegistry);
		Gauge.builder(QUARANTINED_COUNT, () -> quarantinedCount)
			.description("Coupon issues waiting for an operator to retry or cancel").register(meterRegistry);
	}

	public void refresh() {
		refreshPending();
		refreshQuarantined();
	}

	private void refreshPending() {
		try {
			CouponPendingIssues pending = store.readPending();
			pendingCount = pending.count();
			pendingOldestAgeSeconds = toSeconds(pending.oldestWait());
		} catch (RuntimeException failure) {
			pendingCount = Double.NaN;
			pendingOldestAgeSeconds = Double.NaN;
			log.warn("Pending coupon issues were not read. failure={}", failure.getClass().getName());
		}
	}

	private void refreshQuarantined() {
		try {
			quarantinedCount = quarantineRepository.countByStatus(CouponIssueQuarantineStatus.QUARANTINED);
		} catch (RuntimeException failure) {
			quarantinedCount = Double.NaN;
			log.warn("Quarantined coupon issues were not counted. failure={}", failure.getClass().getName());
		}
	}

	private static double toSeconds(Duration duration) {
		return duration.toMillis() / MILLIS_PER_SECOND;
	}
}
