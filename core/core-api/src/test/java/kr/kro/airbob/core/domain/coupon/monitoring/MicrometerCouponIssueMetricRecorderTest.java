package kr.kro.airbob.core.domain.coupon.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder.IssueResult;

class MicrometerCouponIssueMetricRecorderTest {

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	private final MicrometerCouponIssueMetricRecorder recorder = new MicrometerCouponIssueMetricRecorder(registry);

	@Test
	@DisplayName("발급 시간은 결과만 태그로 나눠 기록한다")
	void recordsIssueDurationByResult() {
		recorder.recordIssue(IssueResult.SUCCESS, 120_000_000);
		recorder.recordIssue(IssueResult.UNKNOWN, 2_000_000_000);

		assertThat(registry.get(MicrometerCouponIssueMetricRecorder.ISSUE_DURATION).tag("result", "success").timer()
			.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(120);
		assertThat(registry.get(MicrometerCouponIssueMetricRecorder.ISSUE_DURATION).timers()).hasSize(2)
			.allSatisfy(timer -> assertThat(timer.getId().getTags()).extracting(Tag::getKey)
				.containsExactly("result"));
	}

	@Test
	@DisplayName("저장 지연과 건너뛴 중복 수를 태그 없이 기록한다")
	void recordsSaving() {
		recorder.recordSaveDelay(Duration.ofMillis(300));
		recorder.recordSaveDelay(Duration.ofMinutes(3));
		recorder.recordDuplicateDeliveries(2);

		assertThat(registry.get(MicrometerCouponIssueMetricRecorder.SAVE_DELAY).timer().count()).isEqualTo(2);
		assertThat(registry.get(MicrometerCouponIssueMetricRecorder.SAVE_DELAY).timer().max(TimeUnit.SECONDS))
			.isEqualTo(180);
		assertThat(registry.get(MicrometerCouponIssueMetricRecorder.DUPLICATE_DELIVERIES).counter().count())
			.isEqualTo(2);
	}

	@Test
	@DisplayName("중복 전달이 한 번도 없어도 0으로 내보낸다")
	void exposesZeroDuplicateDeliveries() {
		assertThat(registry.get(MicrometerCouponIssueMetricRecorder.DUPLICATE_DELIVERIES).counter().count()).isZero();
	}
}
