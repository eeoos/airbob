package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.util.backoff.BackOffExecution;

import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;

@ExtendWith(MockitoExtension.class)
class CouponIssueBatchErrorHandlerTest {

	private static final TopicPartition FIRST = new TopicPartition("coupon", 0);
	private static final TopicPartition SECOND = new TopicPartition("coupon", 1);
	private static final ConsumerRecords<String, String> BATCH = new ConsumerRecords<>(Map.of(
		FIRST, List.of(record(FIRST, 10), record(FIRST, 11)), SECOND, List.of(record(SECOND, 5))), Map.of());
	private static final Duration COMMIT_TIMEOUT = Duration.ofSeconds(5);
	private static final Duration FIRST_INTERVAL_MIN = Duration.ofMillis(900);
	private static final Duration FIRST_INTERVAL_MAX = Duration.ofMillis(1_800);

	@Mock
	private ConsumerRecordRecoverer quarantineRecoverer;
	@Mock
	private Consumer<String, String> consumer;
	@Mock
	private MessageListenerContainer container;
	@Mock
	private Runnable listener;
	private CouponIssueBatchErrorHandler errorHandler;

	@BeforeEach
	void setUp() {
		errorHandler = new CouponIssueBatchErrorHandler(quarantineRecoverer);
	}

	@Test
	@DisplayName("일시 장애는 읽던 위치를 파티션마다 묶음의 처음으로 되돌리고, 들고 있던 묶음을 직접 다시 처리하지 않는다")
	void readsBatchAgainFromBeginning() {
		assertThatThrownBy(this::failTransiently).isInstanceOf(KafkaException.class);

		then(consumer).should().seek(FIRST, 10L);
		then(consumer).should().seek(SECOND, 5L);
		// 쉬는 동안 poll하면 그 실패나 재할당 때문에 되돌린 위치를 잃을 수 있음
		then(consumer).should(never()).poll(any(Duration.class));
		then(listener).shouldHaveNoInteractions();
		then(quarantineRecoverer).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("재시도 간격은 1초, 2초, 4초, 이후 5초이고 끝나지 않는다")
	void retriesEndlessly() {
		BackOffExecution intervals = CouponIssueBatchErrorHandler.createEndlessBackOff().start();

		assertThat(List.of(intervals.nextBackOff(), intervals.nextBackOff(), intervals.nextBackOff()))
			.containsExactly(1_000L, 2_000L, 4_000L);
		// 5초씩 약 6일
		assertThat(LongStream.range(0, 100_000).map(ignored -> intervals.nextBackOff()).distinct().boxed())
			.containsExactly(5_000L);
	}

	@Test
	@DisplayName("다시 성공한 뒤의 실패는 1초부터 다시 쉰다")
	void startsFromFirstIntervalAfterSuccess() {
		given(container.isRunning()).willReturn(true);
		assertThatThrownBy(this::failTransiently).isInstanceOf(KafkaException.class);

		errorHandler.clearThreadState();

		assertThat(measure(this::failTransiently)).isBetween(Duration.ofMillis(900), Duration.ofMillis(1_800));
	}

	@Test
	@DisplayName("격리하지 못하면 1초, 2초로 늘려 쉰 뒤 같은 레코드부터 다시 읽는다")
	void waitsWhenRecordIsNotQuarantined() {
		given(container.isRunning()).willReturn(true);
		willThrow(new IllegalStateException("broker name is unknown")).given(quarantineRecoverer).accept(any(), any());

		assertThat(measure(this::failToQuarantine)).isBetween(Duration.ofMillis(900), Duration.ofMillis(1_800));
		assertThat(measure(this::failToQuarantine)).isBetween(Duration.ofMillis(1_900), Duration.ofMillis(2_800));

		then(consumer).should(times(2)).seek(FIRST, 10L);
		then(consumer).should(never()).commitSync(anyMap(), any(Duration.class));
	}

	@ParameterizedTest
	@ValueSource(ints = {1, 2})
	@DisplayName("앞 발급은 커밋하고 격리하지 못한 발급부터 다시 읽으며, 격리한 뒤에야 그 발급을 커밋하고 다음 실패는 1초부터 다시 쉰다")
	void commitsRecordOnlyAfterQuarantine(int failedIndex) {
		long failedOffset = 10L + failedIndex;
		ContainerProperties properties = new ContainerProperties(FIRST.topic());
		properties.setSyncCommitTimeout(COMMIT_TIMEOUT);
		given(container.getContainerProperties()).willReturn(properties);
		given(container.isRunning()).willReturn(true);
		RuntimeException dltFailure = new IllegalStateException("DLT is not available");
		willThrow(dltFailure).willDoNothing().willThrow(dltFailure).given(quarantineRecoverer).accept(any(), any());

		assertThat(measure(() -> quarantine(failedIndex))).isBetween(FIRST_INTERVAL_MIN, FIRST_INTERVAL_MAX);
		then(consumer).should().commitSync(Map.of(FIRST, new OffsetAndMetadata(failedOffset)), COMMIT_TIMEOUT);
		then(consumer).should().seek(FIRST, failedOffset);
		then(consumer).should(never()).commitSync(Map.of(FIRST, new OffsetAndMetadata(failedOffset + 1)),
			COMMIT_TIMEOUT);

		Throwable afterQuarantine = catchThrowable(() -> quarantine(failedIndex));
		if (failedIndex == 2) {
			assertThat(afterQuarantine).isNull();
		} else {
			// 정상으로 끝나면 컨테이너가 묶음 전체를 커밋해 뒤 발급을 건너뜀
			assertThat(afterQuarantine).isInstanceOf(KafkaException.class);
			then(consumer).should().seek(FIRST, failedOffset + 1);
		}
		then(consumer).should().commitSync(Map.of(FIRST, new OffsetAndMetadata(failedOffset + 1)), COMMIT_TIMEOUT);

		assertThat(measure(() -> quarantine(failedIndex))).isBetween(FIRST_INTERVAL_MIN, FIRST_INTERVAL_MAX);
	}

	private void quarantine(int failedIndex) {
		ConsumerRecords<String, String> batch = new ConsumerRecords<>(
			Map.of(FIRST, List.of(record(FIRST, 10), record(FIRST, 11), record(FIRST, 12))), Map.of());
		errorHandler.handleBatch(new BatchListenerFailedException("Coupon issue cannot be saved",
			new UnsavableCouponIssueException(CouponIssueQuarantineCause.MEMBER_NOT_FOUND),
			batch.records(FIRST).get(failedIndex)), batch, consumer, container, listener);
	}

	private void failToQuarantine() {
		ConsumerRecords<String, String> batch = new ConsumerRecords<>(Map.of(FIRST, BATCH.records(FIRST)), Map.of());
		errorHandler.handleBatch(new BatchListenerFailedException("Coupon issue cannot be saved",
			new UnsavableCouponIssueException(CouponIssueQuarantineCause.MEMBER_NOT_FOUND),
			batch.records(FIRST).getFirst()), batch, consumer, container, listener);
	}

	private Duration measure(Runnable failing) {
		long startedAt = System.nanoTime();
		assertThatThrownBy(failing::run).isInstanceOf(RuntimeException.class);
		return Duration.ofNanos(System.nanoTime() - startedAt);
	}

	private void failTransiently() {
		errorHandler.handleBatch(new DataAccessResourceFailureException("MySQL is down"), BATCH, consumer, container,
			listener);
	}

	private static ConsumerRecord<String, String> record(TopicPartition partition, long offset) {
		return new ConsumerRecord<>(partition.topic(), partition.partition(), offset, "key", "value");
	}
}
