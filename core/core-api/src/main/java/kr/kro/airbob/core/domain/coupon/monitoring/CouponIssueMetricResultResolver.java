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
			// 없는 캠페인과 목록에 없는 캠페인(CP001)도 발급 불가로 셈, 서버 실패(error)와 구분
			case COUPON_NOT_ISSUABLE, COUPON_NOT_FOUND -> CouponIssueMetricRecorder.IssueResult.NOT_ISSUABLE;
			case COUPON_STOCK_NOT_PREPARED -> CouponIssueMetricRecorder.IssueResult.UNPREPARED;
			default -> CouponIssueMetricRecorder.IssueResult.ERROR;
		};
	}

	public static CouponIssueMetricRecorder.DatabaseResult databaseResult(RuntimeException exception) {
		if (!(exception instanceof CoreException coreException)) {
			return CouponIssueMetricRecorder.DatabaseResult.ERROR;
		}
		return switch (coreException.getErrorType()) {
			case COUPON_SOLD_OUT, COUPON_ALREADY_ISSUED, COUPON_NOT_ISSUABLE, COUPON_NOT_FOUND ->
				CouponIssueMetricRecorder.DatabaseResult.REJECTED;
			default -> CouponIssueMetricRecorder.DatabaseResult.ERROR;
		};
	}
}
