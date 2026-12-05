package kr.kro.airbob.core.domain.coupon.monitoring;

import kr.kro.airbob.core.support.error.CoreException;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CouponIssueMetricResultResolver {

	public static CouponIssueMetricRecorder.IssueResult issueResult(RuntimeException exception) {
		if (!(exception instanceof CoreException coreException)) {
			return CouponIssueMetricRecorder.IssueResult.ERROR;
		}
		return switch (coreException.getErrorType()) {
			case COUPON_ISSUE_CONTENDED -> CouponIssueMetricRecorder.IssueResult.CONTENDED;
			case COUPON_SOLD_OUT -> CouponIssueMetricRecorder.IssueResult.SOLD_OUT;
			case COUPON_ALREADY_ISSUED -> CouponIssueMetricRecorder.IssueResult.DUPLICATE;
			case COUPON_NOT_ISSUABLE -> CouponIssueMetricRecorder.IssueResult.NOT_ISSUABLE;
			case COUPON_STOCK_NOT_PREPARED -> CouponIssueMetricRecorder.IssueResult.UNPREPARED;
			default -> CouponIssueMetricRecorder.IssueResult.ERROR;
		};
	}

	public static CouponIssueMetricRecorder.DatabaseResult databaseResult(RuntimeException exception) {
		if (!(exception instanceof CoreException coreException)) {
			return CouponIssueMetricRecorder.DatabaseResult.ERROR;
		}
		return switch (coreException.getErrorType()) {
			case COUPON_SOLD_OUT, COUPON_ALREADY_ISSUED, COUPON_NOT_ISSUABLE ->
				CouponIssueMetricRecorder.DatabaseResult.REJECTED;
			default -> CouponIssueMetricRecorder.DatabaseResult.ERROR;
		};
	}
}
