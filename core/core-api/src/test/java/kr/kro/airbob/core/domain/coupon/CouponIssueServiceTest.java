package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.timeout;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssuePublisher;
import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder;
import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder.IssueResult;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/**
 * 판정과 발행이 늦거나 실패할 때 요청이 언제 무엇으로 끝나는지 확인
 * 실제 Redis와 Kafka로는 늦는 시간을 정확히 만들 수 없는 경우만 다룸
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("쿠폰 발급의 응답 제한")
class CouponIssueServiceTest {

	private static final long COUPON = 1L;
	private static final long MEMBER = 10L;
	private static final Instant NOW = Instant.parse("2026-12-24T00:00:00Z");
	private static final CouponIssueId ISSUE_ID = new CouponIssueId(COUPON, MEMBER, 1, NOW);
	private static final CouponIssueJudgment CONFIRMED = new CouponIssueJudgment(Result.CONFIRMED, NOW,
		Optional.of(ISSUE_ID));
	private static final CouponIssueJudgment DATABASE_REQUIRED = new CouponIssueJudgment(Result.DATABASE_REQUIRED, NOW,
		Optional.empty());

	@Mock
	private CouponIssuanceStore store;
	@Mock
	private CouponIssuePublisher publisher;
	@Mock
	private CouponReader couponReader;
	@Mock
	private CouponIssueMetricRecorder metrics;
	private CouponIssueService service;

	@BeforeEach
	void createService() {
		service = new CouponIssueService(store, publisher, couponReader, metrics);
	}

	@Test
	@DisplayName("부른 스레드를 붙잡지 않고, 브로커의 ack가 온 뒤에만 성공으로 끝난다")
	void succeedsOnlyAfterAcknowledgement() {
		CompletableFuture<Void> acknowledgement = new CompletableFuture<>();
		given(store.issue(COUPON, MEMBER)).willReturn(CONFIRMED);
		given(publisher.publish(ISSUE_ID)).willReturn(acknowledgement);

		CompletableFuture<Void> issuing = service.issue(COUPON, MEMBER);

		then(publisher).should(timeout(1_000)).publish(ISSUE_ID);
		assertThat(issuing).isNotDone();
		then(metrics).shouldHaveNoInteractions();
		acknowledgement.complete(null);
		assertThat(issuing).succeedsWithin(Duration.ofSeconds(1));
		then(metrics).should().recordIssue(eq(IssueResult.SUCCESS), anyLong());
	}

	@Test
	@DisplayName("판정이 늦으면 2초에 결과를 모른다고 답하고, 그 뒤에 확정된 발급도 발행한다")
	void answersUnknownAtTwoSecondsAndPublishesLateConfirmation() {
		CountDownLatch judged = new CountDownLatch(1);
		willAnswer(call -> {
			judged.await();
			return CONFIRMED;
		}).given(store).issue(COUPON, MEMBER);
		given(publisher.publish(ISSUE_ID)).willReturn(CompletableFuture.completedFuture(null));

		assertUnknownAtTwoSeconds();

		then(publisher).shouldHaveNoInteractions();
		judged.countDown();
		then(publisher).should(timeout(1_000)).publish(ISSUE_ID);
	}

	@Test
	@DisplayName("판정에 1.5초가 걸리고 ack가 오지 않으면 ack를 새로 2초 기다리지 않고 요청 시작부터 2초에 답한다")
	void countsJudgmentAndAcknowledgementTogether() {
		willAnswer(call -> {
			Thread.sleep(1_500);
			return CONFIRMED;
		}).given(store).issue(COUPON, MEMBER);
		given(publisher.publish(ISSUE_ID)).willReturn(new CompletableFuture<>());

		assertUnknownAtTwoSeconds();
	}

	@Test
	@DisplayName("발행을 시작하는 데 묶인 시간도 2초에 들어간다")
	void countsBlockedPublishing() {
		given(store.issue(COUPON, MEMBER)).willReturn(CONFIRMED);
		willAnswer(call -> {
			new CountDownLatch(1).await();
			return null;
		}).given(publisher).publish(ISSUE_ID);

		assertUnknownAtTwoSeconds();
	}

	@Test
	@DisplayName("예상하지 못한 오류로 끝나도 확정됐을 수 있으므로 결과를 모른다고 답하고 원인을 남긴다")
	void answersUnknownForUnexpectedFailure() {
		IllegalStateException failure = new IllegalStateException("broken reply");
		given(store.issue(COUPON, MEMBER)).willThrow(failure);

		assertThat(awaitFailure()).hasCause(failure)
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN));
	}

	@Test
	@DisplayName("발급 정보가 없어 DB로 거절 이유를 찾는 시간도 2초에 들어간다")
	void countsReadingRejectionReason() {
		given(store.issue(COUPON, MEMBER)).willReturn(DATABASE_REQUIRED);
		willAnswer(call -> {
			Thread.sleep(3_000);
			return null;
		}).given(couponReader).readVisible(eq(COUPON), any());

		assertUnknownAtTwoSeconds();
	}

	@ParameterizedTest
	@MethodSource("databaseFailures")
	@DisplayName("거절 이유를 찾을 DB가 멈췄어도 발급되지 않은 것은 분명하므로 멈췄다고 답한다")
	void answersStoppedWhenDatabaseIsDown(RuntimeException failure) {
		given(store.issue(COUPON, MEMBER)).willReturn(DATABASE_REQUIRED);
		willThrow(failure).given(couponReader).readVisible(eq(COUPON), any());

		assertThat(awaitFailure()).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_ISSUANCE_UNAVAILABLE));
	}

	static Stream<RuntimeException> databaseFailures() {
		return Stream.of(new DataAccessResourceFailureException("no connection"),
			new CannotCreateTransactionException("no connection"));
	}

	@Test
	@DisplayName("발급 정보가 없는 캠페인을 기록하지 못해도 발급되지 않은 것은 분명하므로 멈췄다고 답한다")
	void answersStoppedWhenMissingCampaignIsNotRecorded() {
		LocalDateTime now = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
		given(store.issue(COUPON, MEMBER)).willReturn(DATABASE_REQUIRED);
		given(couponReader.readVisible(COUPON, now)).willReturn(
			Coupon.builder().id(COUPON).issueStartAt(now.minusHours(1)).issueEndAt(now.plusHours(1)).build());
		willThrow(new CouponRedisOutcomeUnknownException(null)).given(store)
			.recordCampaignMissing(eq(COUPON), eq(NOW.plus(Duration.ofHours(1))));

		assertThat(awaitFailure()).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_ISSUANCE_UNAVAILABLE));
	}

	/** 발급이 실패로 끝나기를 기다린 뒤의 이유 */
	private Throwable awaitFailure() {
		CompletableFuture<Void> issuing = service.issue(COUPON, MEMBER);
		catchThrowable(issuing::join);
		return issuing.exceptionNow();
	}

	private void assertUnknownAtTwoSeconds() {
		long startedAt = System.nanoTime();

		Throwable failure = awaitFailure();

		assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
			.isBetween(Duration.ofMillis(1_950), Duration.ofMillis(2_400));
		assertThat(failure).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN));
		then(metrics).should().recordIssue(eq(IssueResult.UNKNOWN), anyLong());
	}
}
