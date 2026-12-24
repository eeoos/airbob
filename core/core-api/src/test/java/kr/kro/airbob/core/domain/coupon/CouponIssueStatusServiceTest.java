package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueLookup;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/**
 * 실제 컨테이너로 종류별로 만들기 어려운 Redis·DB 실패만 다룸
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("쿠폰 발급 결과 확인의 장애 응답")
class CouponIssueStatusServiceTest {

	private static final long COUPON = 1L;
	private static final long MEMBER = 10L;

	@Mock
	private CouponIssuanceStore store;
	@Mock
	private CouponReader couponReader;
	@InjectMocks
	private CouponIssueStatusService service;

	@ParameterizedTest
	@MethodSource("redisFailures")
	@DisplayName("Redis가 끊겼거나 답하지 않으면 DB를 보지 않고 결과를 모른다고 답한다")
	void answersUnknownWhenRedisFails(RuntimeException failure) {
		given(store.find(COUPON, MEMBER)).willThrow(failure);

		assertUnknown();

		then(couponReader).shouldHaveNoInteractions();
	}

	static Stream<RuntimeException> redisFailures() {
		return Stream.of(new CouponRedisRejectedException("no connection", null),
			new CouponRedisOutcomeUnknownException(null));
	}

	@ParameterizedTest
	@MethodSource("databaseFailures")
	@DisplayName("발급 정보가 없어 DB로 판정해야 하는데 DB가 멈췄으면 결과를 모른다고 답한다")
	void answersUnknownWhenDatabaseIsDown(RuntimeException failure) {
		given(store.find(COUPON, MEMBER)).willReturn(CouponIssueLookup.DATABASE_REQUIRED);
		given(couponReader.findIssueStatus(COUPON, MEMBER)).willThrow(failure);

		assertUnknown();
	}

	@ParameterizedTest
	@MethodSource("databaseFailures")
	@DisplayName("닫힌 캠페인이 숨긴 캠페인인지 볼 DB가 멈췄으면 발급 안 됨이 아니라 결과를 모른다고 답한다")
	void answersUnknownWhenClosedCampaignCannotBeRead(RuntimeException failure) {
		given(store.find(COUPON, MEMBER)).willReturn(CouponIssueLookup.NOT_ISSUED_WHILE_CLOSED);
		given(couponReader.readPrepared(COUPON)).willThrow(failure);

		assertUnknown();
	}

	static Stream<RuntimeException> databaseFailures() {
		return Stream.of(new DataAccessResourceFailureException("no connection"),
			new CannotCreateTransactionException("no connection"));
	}

	private void assertUnknown() {
		assertThatThrownBy(() -> service.getIssueStatus(COUPON, MEMBER)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN));
	}
}
