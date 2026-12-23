package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.util.backoff.BackOffExecution;

@ExtendWith(MockitoExtension.class)
class CouponIssueBatchErrorHandlerTest {

	private static final TopicPartition FIRST = new TopicPartition("coupon", 0);
	private static final TopicPartition SECOND = new TopicPartition("coupon", 1);
	private static final ConsumerRecords<String, String> BATCH = new ConsumerRecords<>(Map.of(
		FIRST, List.of(record(FIRST, 10), record(FIRST, 11)), SECOND, List.of(record(SECOND, 5))), Map.of());

	@Mock
	private ConsumerRecordRecoverer deadLetterRecoverer;
	@Mock
	private Consumer<String, String> consumer;
	@Mock
	private MessageListenerContainer container;
	@Mock
	private Runnable listener;
	private CouponIssueBatchErrorHandler errorHandler;

	@BeforeEach
	void setUp() {
		errorHandler = new CouponIssueBatchErrorHandler(deadLetterRecoverer);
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
		then(deadLetterRecoverer).shouldHaveNoInteractions();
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
		long startedAt = System.nanoTime();
		assertThatThrownBy(this::failTransiently).isInstanceOf(KafkaException.class);

		assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
			.isBetween(Duration.ofMillis(900), Duration.ofMillis(1_800));
	}

	private void failTransiently() {
		errorHandler.handleBatch(new DataAccessResourceFailureException("MySQL is down"), BATCH, consumer, container,
			listener);
	}

	private static ConsumerRecord<String, String> record(TopicPartition partition, long offset) {
		return new ConsumerRecord<>(partition.topic(), partition.partition(), offset, "key", "value");
	}
}
