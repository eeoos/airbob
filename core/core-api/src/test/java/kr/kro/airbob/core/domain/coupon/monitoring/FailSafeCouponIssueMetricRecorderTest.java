package kr.kro.airbob.core.domain.coupon.monitoring;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder.IssueResult;

class FailSafeCouponIssueMetricRecorderTest {

	@Test
	@DisplayName("지표를 기록하지 못해도 발급과 저장에 예외를 전하지 않는다")
	void swallowsEveryMetricFailure() {
		var delegate = mock(MicrometerCouponIssueMetricRecorder.class);
		var recorder = new FailSafeCouponIssueMetricRecorder(delegate);
		willThrow(new IllegalStateException()).given(delegate).recordIssue(any(), anyLong());
		willThrow(new IllegalStateException()).given(delegate).recordSaveDelay(any());
		willThrow(new IllegalStateException()).given(delegate).recordDuplicateDeliveries(anyInt());

		assertThatCode(() -> {
			recorder.recordIssue(IssueResult.SUCCESS, 1);
			recorder.recordSaveDelay(Duration.ofSeconds(1));
			recorder.recordDuplicateDeliveries(1);
		}).doesNotThrowAnyException();

		then(delegate).should().recordIssue(IssueResult.SUCCESS, 1);
		then(delegate).should().recordSaveDelay(Duration.ofSeconds(1));
		then(delegate).should().recordDuplicateDeliveries(1);
	}
}
