package kr.kro.airbob.core.domain.coupon.monitoring;

import java.time.Duration;
import java.util.Locale;

public interface CouponIssueMetricRecorder {
	void recordIssue(IssueResult result, long durationNanos);

	/** 확정부터 저장까지 걸린 시간 */
	default void recordSaveDelay(Duration delay) {}

	/** 이미 저장된 발급이 다시 와서 건너뛴 수 */
	default void recordDuplicateDeliveries(int count) {}

	interface TaggedValue {
		default String tagValue() {
			return ((Enum<?>)this).name().toLowerCase(Locale.ROOT);
		}
	}
	enum IssueResult implements TaggedValue {
		SUCCESS, SOLD_OUT, DUPLICATE, NOT_ISSUABLE, UNAVAILABLE, UNKNOWN, ERROR
	}
}
