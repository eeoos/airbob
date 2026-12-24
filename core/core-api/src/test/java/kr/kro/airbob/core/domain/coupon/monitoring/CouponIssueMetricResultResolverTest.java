package kr.kro.airbob.core.domain.coupon.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder.IssueResult;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

class CouponIssueMetricResultResolverTest {

	@ParameterizedTest(name = "{0} → {1}")
	@MethodSource("issueResults")
	@DisplayName("발급 실패의 ErrorType을 발급 지표 태그로 바꾼다")
	void mapsIssueFailuresToIssueResults(ErrorType errorType, IssueResult expected) {
		assertThat(CouponIssueMetricResultResolver.issueResult(new CoreException(errorType))).isEqualTo(expected);
	}

	@Test
	@DisplayName("CoreException이 아닌 실패는 ERROR로 기록한다")
	void mapsOtherFailuresToError() {
		IllegalStateException failure = new IllegalStateException("database down");

		assertThat(CouponIssueMetricResultResolver.issueResult(failure)).isEqualTo(IssueResult.ERROR);
	}

	static Stream<Arguments> issueResults() {
		return Stream.of(
			Arguments.of(ErrorType.COUPON_ISSUANCE_UNAVAILABLE, IssueResult.UNAVAILABLE),
			Arguments.of(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN, IssueResult.UNKNOWN),
			Arguments.of(ErrorType.COUPON_SOLD_OUT, IssueResult.SOLD_OUT),
			Arguments.of(ErrorType.COUPON_ALREADY_ISSUED, IssueResult.DUPLICATE),
			Arguments.of(ErrorType.COUPON_NOT_ISSUABLE, IssueResult.NOT_ISSUABLE),
			Arguments.of(ErrorType.COUPON_NOT_FOUND, IssueResult.NOT_ISSUABLE));
	}
}
