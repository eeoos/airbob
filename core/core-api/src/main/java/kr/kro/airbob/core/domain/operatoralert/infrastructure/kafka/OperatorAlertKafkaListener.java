package kr.kro.airbob.core.domain.operatoralert.infrastructure.kafka;

import java.util.Optional;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.kafka.retrytopic.SameIntervalTopicReuseStrategy;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.operatoralert.OperatorAlertGateway;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertRequestedV1;
import kr.kro.airbob.core.domain.operatoralert.monitoring.OperatorAlertMetrics;
import kr.kro.airbob.core.support.messaging.event.EventEnvelope;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.event.InvalidIntegrationEventException;
import kr.kro.airbob.core.support.messaging.kafka.KafkaRetryHeaders;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class OperatorAlertKafkaListener {

	private final IntegrationEventCodec codec;
	private final OperatorAlertGateway gateway;
	private final OperatorAlertMetrics metrics;

	public OperatorAlertKafkaListener(
		IntegrationEventCodec codec,
		OperatorAlertGateway gateway,
		OperatorAlertMetrics metrics) {
		this.codec = codec;
		this.gateway = gateway;
		this.metrics = metrics;
	}

	/**
	 * 알림 하나를 Slack으로 전송
	 * 계약에 맞지 않는 값은 전송 실패가 아니라 재시도 없이 바로 DLT(실패 지표도 올리지 않음)
	 */
	@RetryableTopic(attempts = "${operator-alert.kafka.attempts:4}", backOff = @BackOff(delayString = "${operator-alert.kafka.backoff-ms:30000}"), kafkaTemplate = "operatorAlertRetryKafkaTemplate", listenerContainerFactory = OperatorAlertKafkaConsumerConfiguration.CONTAINER_FACTORY, retryTopicSuffix = ".RETRY", dltTopicSuffix = ".DLT", sameIntervalTopicReuseStrategy = SameIntervalTopicReuseStrategy.SINGLE_TOPIC, dltStrategy = DltStrategy.FAIL_ON_ERROR, autoCreateTopics = "false", exclude = InvalidIntegrationEventException.class)
	@KafkaListener(topics = OperatorAlertRequestedV1.TOPIC, groupId = "${operator-alert.kafka.group:operator-alert-delivery-group}", containerFactory = OperatorAlertKafkaConsumerConfiguration.CONTAINER_FACTORY, autoStartup = "${operator-alert.kafka.auto-startup:true}")
	public void handle(
		@Payload
		String message, Acknowledgment acknowledgment) {
		OperatorAlertRequestedV1 alert = decode(message).payload();
		try {
			gateway.deliver(alert);
		} catch (RuntimeException failure) {
			metrics.failed();
			throw failure;
		}
		metrics.delivered();
		acknowledgment.acknowledge();
	}

	/**
	 * 전송을 포기한 알림을 로그와 지표로만 남김
	 * 새 알림을 만들지 않음(알림 장애가 알림을 부르는 순환 방지)
	 * 원본 좌표는 알림 토픽의 것으로 확인된 때만, 아니면 DLT 레코드 자신의 좌표
	 */
	@DltHandler
	public void handleDlt(
		ConsumerRecord<String, String> record,
		Acknowledgment acknowledgment) {
		KafkaRetryHeaders.RecordCoordinates source = KafkaRetryHeaders.canonicalSourceCoordinates(
			record, OperatorAlertRequestedV1.TOPIC);
		UUID alertUid = tryReadAlertUid(record.value()).orElse(null);
		metrics.dlt();
		log.error(
			"operator alert retained in DLT. alertUid={}, topic={}, partition={}, offset={}",
			alertUid,
			source.topic(),
			source.partition(),
			source.offset());
		acknowledgment.acknowledge();
	}

	private EventEnvelope<OperatorAlertRequestedV1> decode(String message) {
		return codec.decode(
			message,
			OperatorAlertRequestedV1.DESCRIPTOR,
			OperatorAlertRequestedV1.class);
	}

	private Optional<UUID> tryReadAlertUid(String message) {
		try {
			return Optional.of(decode(message).payload().alertUid());
		} catch (RuntimeException invalidEvent) {
			return Optional.empty();
		}
	}

}
