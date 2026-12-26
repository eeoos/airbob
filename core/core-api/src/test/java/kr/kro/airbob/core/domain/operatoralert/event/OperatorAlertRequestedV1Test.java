package kr.kro.airbob.core.domain.operatoralert.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.payment.messaging.event.PaymentOperationExecutionRequestedV1;
import kr.kro.airbob.core.support.messaging.event.EventEnvelope;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("operator alert integration event contract")
class OperatorAlertRequestedV1Test {

	private static final UUID SUBJECT_UID = UUID.fromString("7b70cd2f-6393-430e-9b60-907fbeab6891");
	private static final UUID OCCURRENCE_UID = UUID.fromString("58389514-570c-43b6-a445-75ecb82d962b");

	@Test
	void containsOnlyAllowlistedIdentifiersAndUsesStableSubjectRouting() {
		OperatorAlertRequestedV1 event = OperatorAlertRequestedV1.create(
			OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED,
			SUBJECT_UID,
			OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED,
			new OperatorAlertSourcePosition(
				PaymentOperationExecutionRequestedV1.TOPIC, 2, 41L),
			null, null, OCCURRENCE_UID);

		assertThat(event.descriptor()).isEqualTo(OperatorAlertRequestedV1.DESCRIPTOR);
		assertThat(event.aggregateId()).isEqualTo(event.alertUid().toString());
		assertThat(event.partitionKey()).isEqualTo(SUBJECT_UID.toString());
		assertThat(event.deduplicationKey())
			.isEqualTo("OPERATOR_ALERT:PAYMENT_OPERATION_QUARANTINED:"
				+ SUBJECT_UID + ":" + event.alertUid());

		IntegrationEventCodec codec = new IntegrationEventCodec(
			JsonMapper.builderWithJackson2Defaults().build());
		String encoded = codec.encode(EventEnvelope.of(
			UUID.fromString("0e129431-0b47-46fd-af02-3874571cbb16"),
			java.time.Instant.parse("2026-08-17T00:00:00Z"),
			event));

		JsonMapper reader = JsonMapper.builder().build();
		assertThat(reader.readTree(encoded)).isEqualTo(reader.readTree("""
			{
			  "event_id": "0e129431-0b47-46fd-af02-3874571cbb16",
			  "event_type": "OPERATOR_ALERT_REQUESTED",
			  "event_version": "1",
			  "occurred_at": "2026-08-17T00:00:00Z",
			  "payload": {
			    "alert_uid": "%s",
			    "kind": "PAYMENT_OPERATION_QUARANTINED",
			    "subject_uid": "%s",
			    "source_topic": "PAYMENT_OPERATION.events",
			    "source_partition": 2,
			    "source_offset": 41,
			    "summary_code": "MESSAGE_PROCESSING_FAILED"
			  }
			}
			""".formatted(event.alertUid(), SUBJECT_UID)));
	}

	@Test
	@DisplayName("출처가 없는 알림은 출처 칸을 null로 두고 다른 칸을 더하지 않는다")
	void encodesAlertWithoutSourceWithNullSourceFieldsOnly() {
		OperatorAlertRequestedV1 event = event(OCCURRENCE_UID);
		IntegrationEventCodec codec = new IntegrationEventCodec(
			JsonMapper.builderWithJackson2Defaults().build());
		String encoded = codec.encode(EventEnvelope.of(
			UUID.fromString("0e129431-0b47-46fd-af02-3874571cbb16"),
			java.time.Instant.parse("2026-08-17T00:00:00Z"),
			event));

		JsonMapper reader = JsonMapper.builder().build();
		assertThat(reader.readTree(encoded).get("payload")).isEqualTo(reader.readTree("""
			{
			  "alert_uid": "%s",
			  "kind": "PAYMENT_OPERATION_QUARANTINED",
			  "subject_uid": "%s",
			  "source_topic": null,
			  "source_partition": null,
			  "source_offset": null,
			  "summary_code": "MESSAGE_PROCESSING_FAILED"
			}
			""".formatted(event.alertUid(), SUBJECT_UID)));
	}

	@Test
	void derivesTheSameAlertAndDedupeIdentityForTheSameOccurrence() {
		OperatorAlertRequestedV1 first = event(OCCURRENCE_UID);
		OperatorAlertRequestedV1 replay = event(OCCURRENCE_UID);
		OperatorAlertRequestedV1 nextOccurrence = event(UUID.randomUUID());

		assertThat(replay.alertUid()).isEqualTo(first.alertUid());
		assertThat(replay.deduplicationKey()).isEqualTo(first.deduplicationKey());
		assertThat(nextOccurrence.alertUid()).isNotEqualTo(first.alertUid());
	}

	@Test
	void derivesSourceTopicFromTheTrustedEventDescriptor() {
		OperatorAlertSourcePosition source = OperatorAlertSourcePosition.from(
			PaymentOperationExecutionRequestedV1.DESCRIPTOR,
			PaymentOperationExecutionRequestedV1.TOPIC,
			2,
			41L);

		assertThat(source).isEqualTo(new OperatorAlertSourcePosition(
			PaymentOperationExecutionRequestedV1.DESCRIPTOR.destination(), 2, 41L));
		assertThatThrownBy(() -> OperatorAlertSourcePosition.from(
			PaymentOperationExecutionRequestedV1.DESCRIPTOR,
			"EVIL.events",
			2,
			41L))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("원본 좌표를 모를 때는 신뢰 목적지의 DLT 토픽만 출처로 받는다")
	void acceptsOnlyTheTrustedDestinationsDltTopic() {
		OperatorAlertSourcePosition source = OperatorAlertSourcePosition.from(
			PaymentOperationExecutionRequestedV1.DESCRIPTOR,
			PaymentOperationExecutionRequestedV1.TOPIC + ".DLT",
			2,
			41L);

		assertThat(source).isEqualTo(new OperatorAlertSourcePosition(
			PaymentOperationExecutionRequestedV1.TOPIC + ".DLT", 2, 41L));
		assertThatThrownBy(() -> OperatorAlertSourcePosition.from(
			PaymentOperationExecutionRequestedV1.DESCRIPTOR,
			"ACCOMMODATION_INDEX.events.DLT",
			2,
			41L))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new OperatorAlertSourcePosition(
			OperatorAlertRequestedV1.TOPIC + ".DLT", 0, 1L))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("partition과 offset은 0부터 출처로 받는다")
	void acceptsZeroPartitionAndOffset() {
		OperatorAlertSourcePosition source = new OperatorAlertSourcePosition(
			PaymentOperationExecutionRequestedV1.TOPIC, 0, 0L);

		assertThat(source.partition()).isZero();
		assertThat(source.offset()).isZero();
	}

	@Test
	void rejectsPartialCoordinatesUnknownTopicsInvalidShapesAndNegativeCoordinates() {
		assertThatThrownBy(() -> new OperatorAlertSourcePosition(
			PaymentOperationExecutionRequestedV1.TOPIC, null, 1L))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new OperatorAlertSourcePosition(
			"EVIL.events", 0, 1L))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new OperatorAlertSourcePosition(
			"topic with spaces", 0, 1L))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new OperatorAlertSourcePosition(
			"a".repeat(250), 0, 1L))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new OperatorAlertSourcePosition(
			PaymentOperationExecutionRequestedV1.TOPIC, -1, 1L))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new OperatorAlertSourcePosition(
			PaymentOperationExecutionRequestedV1.TOPIC, 0, -1L))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new OperatorAlertRequestedV1(
			UUID.randomUUID(),
			OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED,
			SUBJECT_UID,
			"EVIL.events",
			0,
			1L,
			OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED,
			null,
			null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	private OperatorAlertRequestedV1 event(UUID occurrenceUid) {
		return OperatorAlertRequestedV1.create(
			OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED,
			SUBJECT_UID,
			OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED,
			OperatorAlertSourcePosition.none(),
			null, null, occurrenceUid);
	}
}
