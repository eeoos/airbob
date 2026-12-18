package kr.kro.airbob.core.support.messaging.kafka;

import java.time.Duration;
import java.util.Objects;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.support.Acknowledgment;

import lombok.extern.slf4j.Slf4j;

/**
 * DLT 레코드의 사건 기록(운영자 알림 저장 등)이 커밋된 뒤에만 ack
 * 기록이 실패하면 ack하지 않고 간격을 둔 뒤 같은 레코드를 다시 받음(저장될 때까지)
 * 다시 받기 전까지 그 DLT 리스너의 다른 파티션도 멈춤
 * 기록 실패를 예외로 던지면 DLT 실패 전략(FAIL_ON_ERROR)이 레코드를 건너뛰어 사건이 알림 없이 사라지므로 던지지 않음
 */
@Slf4j
public class DltIncidentAcknowledger {

	private final Duration retryInterval;

	public DltIncidentAcknowledger(Duration retryInterval) {
		this.retryInterval = Objects.requireNonNull(retryInterval, "retryInterval must not be null");
		if (retryInterval.isNegative() || retryInterval.isZero()) {
			throw new IllegalArgumentException("retryInterval must be positive");
		}
	}

	public void acknowledgeAfterRecording(
		ConsumerRecord<?, ?> record,
		Acknowledgment acknowledgment,
		Runnable recording) {
		try {
			recording.run();
		} catch (RuntimeException failure) {
			log.warn(
				"DLT incident was not recorded; redelivering. topic={}, partition={}, offset={}, failure={}, retryInterval={}",
				record.topic(),
				record.partition(),
				record.offset(),
				failure.getClass().getName(),
				retryInterval);
			acknowledgment.nack(retryInterval);
			return;
		}
		acknowledgment.acknowledge();
	}
}
