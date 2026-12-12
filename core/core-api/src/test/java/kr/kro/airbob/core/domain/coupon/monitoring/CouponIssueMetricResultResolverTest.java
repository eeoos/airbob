package kr.kro.airbob.core.domain.coupon.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder.DatabaseResult;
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

	@ParameterizedTest(name = "{0} → {1}")
	@MethodSource("databaseResults")
	@DisplayName("DB 발급 실패의 ErrorType을 DB 지표 태그로 바꾼다")
	void mapsIssueFailuresToDatabaseResults(ErrorType errorType, DatabaseResult expected) {
		assertThat(CouponIssueMetricResultResolver.databaseResult(new CoreException(errorType))).isEqualTo(expected);
	}

	@Test
	@DisplayName("CoreException이 아닌 실패는 두 지표 모두 ERROR로 기록한다")
	void mapsOtherFailuresToError() {
		IllegalStateException failure = new IllegalStateException("database down");

		assertThat(CouponIssueMetricResultResolver.issueResult(failure)).isEqualTo(IssueResult.ERROR);
		assertThat(CouponIssueMetricResultResolver.databaseResult(failure)).isEqualTo(DatabaseResult.ERROR);
	}

	static Stream<Arguments> issueResults() {
		return Stream.of(
			Arguments.of(ErrorType.COUPON_ISSUE_CONTENDED, IssueResult.CONTENDED),
			Arguments.of(ErrorType.COUPON_SOLD_OUT, IssueResult.SOLD_OUT),
			Arguments.of(ErrorType.COUPON_ALREADY_ISSUED, IssueResult.DUPLICATE),
			Arguments.of(ErrorType.COUPON_NOT_ISSUABLE, IssueResult.NOT_ISSUABLE),
			Arguments.of(ErrorType.COUPON_STOCK_NOT_PREPARED, IssueResult.UNPREPARED),
			Arguments.of(ErrorType.COUPON_NOT_FOUND, IssueResult.NOT_ISSUABLE));
	}

	static Stream<Arguments> databaseResults() {
		return Stream.of(
			Arguments.of(ErrorType.COUPON_SOLD_OUT, DatabaseResult.REJECTED),
			Arguments.of(ErrorType.COUPON_ALREADY_ISSUED, DatabaseResult.REJECTED),
			Arguments.of(ErrorType.COUPON_NOT_ISSUABLE, DatabaseResult.REJECTED),
			Arguments.of(ErrorType.COUPON_NOT_FOUND, DatabaseResult.REJECTED),
			Arguments.of(ErrorType.COUPON_ISSUE_CONTENDED, DatabaseResult.ERROR),
			Arguments.of(ErrorType.COUPON_STOCK_NOT_PREPARED, DatabaseResult.ERROR));
	}
}
