package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.KafkaException;

import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssuePublisher;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.CouponRedisContainer;

/**
 * 다시 발행할 발급을 고르고 미루는 규칙
 * 다음 발행 시각은 Redis가 정하므로 실제 Redis를 쓰고, 브로커의 성공과 실패만 흉내
 */
@Tag("context")
@ExtendWith(MockitoExtension.class)
class CouponIssueRepublishServiceTest {

	private static final long COUPON = 7;

	private final CouponRedisFixture redis = new CouponRedisFixture(CouponRedisContainer.shared());
	@Mock
	private CouponIssuePublisher publisher;
	@Mock
	private CouponIssueQuarantineProcessor quarantineProcessor;
	private CouponIssuanceStore store;
	private CouponIssueRepublishService service;

	@BeforeEach
	void setUp() {
		redis.clear();
		redis.markReady();
		redis.createCampaign(COUPON, 5_000, redis.time().minus(Duration.ofHours(1)),
			redis.time().plus(Duration.ofHours(1)));
		store = redis.openStore();
		service = new CouponIssueRepublishService(store, publisher, quarantineProcessor, Clock.systemUTC());
	}

	@AfterEach
	void tearDown() {
		redis.close();
	}

	@Test
	@DisplayName("발행 시각이 지난 발급만 발행하고, 브로커가 받으면 5분 동안 다시 발행하지 않는다")
	void republishesOnlyDueIssuesAndPostponesThem() {
		CouponIssueId due = confirmDue(1);
		CouponIssueId notDue = store.issue(COUPON, 2).issueId().orElseThrow();
		given(publisher.publish(any())).willReturn(CompletableFuture.completedFuture(null));

		service.republishDue();
		service.republishDue();

		then(publisher).should().publish(due);
		then(publisher).should(never()).publish(notDue);
		assertThat(Duration.between(redis.time(), redis.publishDue(due.toValue())))
			.isBetween(Duration.ofSeconds(290), Duration.ofSeconds(300));
	}

	@Test
	@DisplayName("브로커가 받지 못한 발급은 미루지 않아 다음 실행에서 다시 발행하고, 함께 보낸 다른 발급은 미룬다")
	void republishesFailedIssueOnNextRun() {
		CouponIssueId failed = confirmDue(1);
		CouponIssueId acknowledged = confirmDue(2);
		// ack를 기다리는 동안 실패하는 발행
		Executor afterMoment = CompletableFuture.delayedExecutor(100, TimeUnit.MILLISECONDS);
		given(publisher.publish(failed)).willReturn(CompletableFuture.runAsync(() -> {
			throw new KafkaException("delivery timeout");
		}, afterMoment)).willReturn(CompletableFuture.completedFuture(null));
		given(publisher.publish(acknowledged)).willReturn(CompletableFuture.completedFuture(null));

		service.republishDue();
		service.republishDue();

		then(publisher).should(times(2)).publish(failed);
		then(publisher).should().publish(acknowledged);
	}

	@Test
	@DisplayName("브로커에 붙지 못하면 첫 발급에서 멈추고 아무것도 미루지 않는다")
	void stopsAtFirstIssueWhenBrokerIsUnreachable() {
		CouponIssueId first = confirmDue(1);
		Instant dueAt = redis.publishDue(first.toValue());
		confirmDue(2);
		given(publisher.publish(any())).willReturn(CompletableFuture.failedFuture(new KafkaException("no metadata")));

		service.republishDue();

		then(publisher).should().publish(any());
		assertThat(redis.publishDue(first.toValue())).isEqualTo(dueAt);
	}

	@Test
	@DisplayName("여러 건을 보내다 브로커에서 떨어지면 앞서 받은 발급만 미루고 뒤는 다음 실행에 맡긴다")
	void postponesOnlyIssuesAcknowledgedBeforeFailure() {
		CouponIssueId acknowledged = confirmDue(1);
		CouponIssueId failed = confirmDue(2);
		CouponIssueId notTried = confirmDue(3);
		given(publisher.publish(acknowledged)).willReturn(CompletableFuture.completedFuture(null));
		given(publisher.publish(failed)).willReturn(CompletableFuture.failedFuture(new KafkaException("no metadata")));

		service.republishDue();

		then(publisher).should(never()).publish(notTried);
		assertThat(store.readPublishDue(10)).containsExactlyInAnyOrder(failed, notTried);
	}

	@Test
	@DisplayName("밀린 발급이 한 번에 읽는 수보다 많아도 한 실행에서 모두 한 번씩 발행한다")
	void republishesAllDueIssuesInOneRun() {
		for (long member = 1; member <= 2_001; member++) {
			confirmDue(member);
		}
		given(publisher.publish(any())).willReturn(CompletableFuture.completedFuture(null));

		service.republishDue();

		then(publisher).should(times(2_001)).publish(any());
		assertThat(store.readPublishDue(1)).isEmpty();
	}

	private CouponIssueId confirmDue(long memberId) {
		CouponIssueId issueId = store.issue(COUPON, memberId).issueId().orElseThrow();
		redis.changePublishDue(issueId.toValue(), redis.time().minusSeconds(1));
		return issueId;
	}
}
