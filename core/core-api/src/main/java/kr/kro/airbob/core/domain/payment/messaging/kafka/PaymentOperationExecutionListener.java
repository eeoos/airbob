package kr.kro.airbob.core.domain.payment.messaging.kafka;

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

import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.domain.payment.PaymentOperationDltIncidentService;
import kr.kro.airbob.core.domain.payment.PaymentOperationExecutionService;
import kr.kro.airbob.core.domain.payment.messaging.event.PaymentOperationExecutionRequestedV1;
import kr.kro.airbob.core.support.messaging.event.EventEnvelope;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.kafka.DltIncidentAcknowledger;
import kr.kro.airbob.core.support.messaging.kafka.KafkaRetryHeaders;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class PaymentOperationExecutionListener {

	private final IntegrationEventCodec codec;
	private final PaymentOperationExecutionService executionService;
	private final PaymentOperationDltIncidentService dltIncidentService;
	private final DltIncidentAcknowledger dltIncidentAcknowledger;

	@RetryableTopic(attempts = "${payment.operation.kafka.attempts:4}", backOff = @BackOff(delayString = "${payment.operation.kafka.backoff-ms:30000}"), kafkaTemplate = "paymentOperationRetryKafkaTemplate", listenerContainerFactory = PaymentOperationKafkaConsumerConfiguration.CONTAINER_FACTORY, retryTopicSuffix = ".RETRY", dltTopicSuffix = ".DLT", sameIntervalTopicReuseStrategy = SameIntervalTopicReuseStrategy.SINGLE_TOPIC, dltStrategy = DltStrategy.FAIL_ON_ERROR, autoCreateTopics = "false")
	@KafkaListener(topics = PaymentOperationExecutionRequestedV1.TOPIC, groupId = "${payment.operation.kafka.group:payment-operation-execution-group}", containerFactory = PaymentOperationKafkaConsumerConfiguration.CONTAINER_FACTORY)
	public void handle(
		@Payload
		String message, Acknowledgment ack) {
		PaymentOperationExecutionRequestedV1 event = decode(message).payload();
		executionService.execute(event.operationUid(), event.dispatchGeneration());
		ack.acknowledge();
	}

	@DltHandler
	public void handleDlt(ConsumerRecord<String, String> record, Acknowledgment ack) {
		OperatorAlertSourcePosition sourcePosition = sourcePosition(record);
		dltIncidentAcknowledger.acknowledgeAfterRecording(
			record, ack, () -> dltIncidentService.record(record.value(), sourcePosition));
	}

	private EventEnvelope<PaymentOperationExecutionRequestedV1> decode(String message) {
		return codec.decode(
			message,
			PaymentOperationExecutionRequestedV1.DESCRIPTOR,
			PaymentOperationExecutionRequestedV1.class);
	}

	private OperatorAlertSourcePosition sourcePosition(ConsumerRecord<String, String> record) {
		KafkaRetryHeaders.RecordCoordinates coordinates = KafkaRetryHeaders.canonicalSourceCoordinates(
			record, PaymentOperationExecutionRequestedV1.DESCRIPTOR.destination());
		return OperatorAlertSourcePosition.from(
			PaymentOperationExecutionRequestedV1.DESCRIPTOR,
			coordinates.topic(),
			coordinates.partition(),
			coordinates.offset());
	}
}
