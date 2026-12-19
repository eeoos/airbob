package kr.kro.airbob.core.domain.payment;

import java.time.Clock;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertRequest;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.domain.payment.messaging.event.PaymentOperationExecutionRequestedV1;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventDestination;
import kr.kro.airbob.core.support.messaging.event.InvalidIntegrationEventException;
import kr.kro.airbob.core.support.messaging.outbox.application.OutboxWriter;

@Service
public class PaymentOperationDltIncidentService {

	private final IntegrationEventCodec codec;
	private final PaymentOperationReader operationReader;
	private final OutboxWriter outboxWriter;
	private final OperatorAlertOutboxPublisher alertPublisher;
	private final Clock clock;

	public PaymentOperationDltIncidentService(
		IntegrationEventCodec codec,
		PaymentOperationReader operationReader,
		OutboxWriter outboxWriter,
		OperatorAlertOutboxPublisher alertPublisher,
		Clock clock) {
		this.codec = codec;
		this.operationReader = operationReader;
		this.outboxWriter = outboxWriter;
		this.alertPublisher = alertPublisher;
		this.clock = clock;
	}

	/**
	 * 격리된 세대의 재배차와 운영자 알림 저장을 한 트랜잭션으로 처리
	 * 출처는 결제 작업 토픽의 원본 좌표나, 원본을 알 수 없을 때의 그 DLT 좌표
	 */
	@Transactional
	public void record(String message, OperatorAlertSourcePosition sourcePosition) {
		String topic = sourcePosition.topic();
		if (!PaymentOperationExecutionRequestedV1.TOPIC.equals(topic)
			&& !IntegrationEventDestination.toDltTopic(PaymentOperationExecutionRequestedV1.TOPIC).equals(topic)) {
			throw new IllegalArgumentException("payment DLT source topic must be the payment topic or its DLT");
		}
		Optional<PaymentOperationExecutionRequestedV1> decoded = decode(message);
		decoded.ifPresent(this::redispatchQueuedGeneration);
		alertPublisher.append(OperatorAlertRequest.paymentOperationQuarantined(
			decoded.map(PaymentOperationExecutionRequestedV1::operationUid).orElse(null),
			sourcePosition));
	}

	private Optional<PaymentOperationExecutionRequestedV1> decode(String message) {
		try {
			return Optional.of(codec.decode(
				message,
				PaymentOperationExecutionRequestedV1.DESCRIPTOR,
				PaymentOperationExecutionRequestedV1.class).payload());
		} catch (InvalidIntegrationEventException poison) {
			return Optional.empty();
		}
	}

	private void redispatchQueuedGeneration(PaymentOperationExecutionRequestedV1 event) {
		Optional<PaymentOperation> found = operationReader.findForUpdate(
			event.operationUid());
		if (found.isEmpty()) {
			return;
		}
		PaymentOperation operation = found.orElseThrow();
		if (!operation.getReservation().getReservationUid().equals(event.reservationUid())) {
			return;
		}
		if (!operation.redispatchQuarantinedGeneration(event.dispatchGeneration(), clock.instant())) {
			return;
		}
		appendExecutionRequest(operation);
	}

	private void appendExecutionRequest(PaymentOperation operation) {
		outboxWriter.append(new PaymentOperationExecutionRequestedV1(
			operation.getOperationUid(),
			operation.getReservation().getReservationUid(),
			operation.getDispatchGeneration()));
	}
}
