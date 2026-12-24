package kr.kro.airbob.core.domain.coupon.monitoring;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

@Component
public class MicrometerCouponIssueMetricRecorder implements CouponIssueMetricRecorder {
	public static final String ISSUE_DURATION = "coupon.issue.duration";
	public static final String SAVE_DELAY = "coupon.issue.save.delay";
	public static final String DUPLICATE_DELIVERIES = "coupon.issue.duplicate.deliveries";
	private static final Duration[] ISSUE_SLOS = {Duration.ofMillis(10), Duration.ofMillis(50), Duration.ofMillis(100),
		Duration.ofMillis(250), Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofMillis(2500),
		Duration.ofSeconds(5)};
	// DB가 멈췄다 살아난 뒤의 긴 지연까지 구간으로 나눔
	private static final Duration MAX_SAVE_DELAY = Duration.ofMinutes(10);
	private final MeterRegistry meterRegistry;
	private final Counter duplicateDeliveries;

	public MicrometerCouponIssueMetricRecorder(MeterRegistry meterRegistry) {
		this.meterRegistry = meterRegistry;
		// 첫 중복 때 등록하면 그 중복이 증가율에 잡히지 않음
		duplicateDeliveries = Counter.builder(DUPLICATE_DELIVERIES)
			.description("Delivered coupon issues skipped because already saved").register(meterRegistry);
	}

	@Override
	public void recordIssue(IssueResult result, long durationNanos) {
		Timer.builder(ISSUE_DURATION).tag("result", result.tagValue())
			.publishPercentileHistogram().serviceLevelObjectives(ISSUE_SLOS).register(meterRegistry)
			.record(durationNanos, TimeUnit.NANOSECONDS);
	}

	@Override
	public void recordSaveDelay(Duration delay) {
		Timer.builder(SAVE_DELAY).description("Time from issue confirmation to the insert into MySQL")
			.publishPercentileHistogram().maximumExpectedValue(MAX_SAVE_DELAY).register(meterRegistry)
			.record(delay);
	}

	@Override
	public void recordDuplicateDeliveries(int count) {
		duplicateDeliveries.increment(count);
	}
}
