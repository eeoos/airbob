package kr.kro.airbob.core.support.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.inOrder;

import java.time.Duration;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.Acknowledgment;

@ExtendWith(MockitoExtension.class)
@DisplayName("DLT 사건 기록 뒤 ack")
class DltIncidentAcknowledgerTest {

	private static final Duration RETRY_INTERVAL = Duration.ofSeconds(30);
	private static final ConsumerRecord<String, String> RECORD = new ConsumerRecord<>(
		"ACCOMMODATION_INDEX.events.DLT", 2, 7L, "key", "value");

	@Mock
	private Acknowledgment acknowledgment;
	@Mock
	private Runnable recording;

	@Test
	@DisplayName("기록이 끝난 뒤에만 ack한다")
	void acknowledgesAfterRecording() {
		DltIncidentAcknowledger acknowledger = new DltIncidentAcknowledger(RETRY_INTERVAL);

		acknowledger.acknowledgeAfterRecording(RECORD, acknowledgment, recording);

		InOrder order = inOrder(recording, acknowledgment);
		then(recording).should(order).run();
		then(acknowledgment).should(order).acknowledge();
		then(acknowledgment).shouldHaveNoMoreInteractions();
	}

	@Test
	@DisplayName("기록이 실패하면 ack하지 않고 예외도 던지지 않으며 간격을 두고 같은 레코드를 다시 받는다")
	void redeliversAfterIntervalWhenRecordingFails() {
		DltIncidentAcknowledger acknowledger = new DltIncidentAcknowledger(RETRY_INTERVAL);

		assertThatCode(() -> acknowledger.acknowledgeAfterRecording(RECORD, acknowledgment, () -> {
			throw new IllegalStateException("database unavailable");
		})).doesNotThrowAnyException();

		then(acknowledgment).should().nack(RETRY_INTERVAL);
		then(acknowledgment).shouldHaveNoMoreInteractions();
	}

	@Test
	@DisplayName("다시 받는 간격은 양수만 받는다")
	void rejectsNonPositiveInterval() {
		assertThatThrownBy(() -> new DltIncidentAcknowledger(Duration.ZERO))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new DltIncidentAcknowledger(Duration.ofMillis(-1)))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
