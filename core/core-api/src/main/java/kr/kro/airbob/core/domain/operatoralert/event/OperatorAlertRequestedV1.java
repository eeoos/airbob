package kr.kro.airbob.core.domain.operatoralert.event;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import kr.kro.airbob.core.support.messaging.event.EventDescriptor;
import kr.kro.airbob.core.support.messaging.event.IntegrationEvent;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventDestination;

public record OperatorAlertRequestedV1(
	UUID alertUid,
	OperatorAlertKind kind,
	UUID subjectUid,
	String sourceTopic,
	Integer sourcePartition,
	Long sourceOffset,
	OperatorAlertSummaryCode summaryCode,
	// 회차 준비 실패 알림에만 있는 값, 다른 알림의 JSON에는 칸을 더하지 않음
	@JsonInclude(JsonInclude.Include.NON_NULL) Long promotionId,
	@JsonInclude(JsonInclude.Include.NON_NULL) LocalDate eventDate) implements IntegrationEvent {
	public static final String TOPIC = IntegrationEventDestination.Topic.OPERATOR_ALERT;

	public static final EventDescriptor DESCRIPTOR = new EventDescriptor(
		IntegrationEventDestination.OPERATOR_ALERT,
		"OPERATOR_ALERT",
		"OPERATOR_ALERT_REQUESTED",
		"1");

	public OperatorAlertRequestedV1 {
		Objects.requireNonNull(alertUid, "alertUid must not be null");
		Objects.requireNonNull(kind, "kind must not be null");
		Objects.requireNonNull(subjectUid, "subjectUid must not be null");
		Objects.requireNonNull(summaryCode, "summaryCode must not be null");
		new OperatorAlertSourcePosition(sourceTopic, sourcePartition, sourceOffset);
	}

	public static OperatorAlertRequestedV1 create(
		OperatorAlertKind kind,
		UUID subjectUid,
		OperatorAlertSummaryCode summaryCode,
		OperatorAlertSourcePosition source,
		Long promotionId,
		LocalDate eventDate,
		UUID occurrenceUid) {
		Objects.requireNonNull(kind, "kind must not be null");
		Objects.requireNonNull(subjectUid, "subjectUid must not be null");
		Objects.requireNonNull(summaryCode, "summaryCode must not be null");
		Objects.requireNonNull(source, "source must not be null");
		Objects.requireNonNull(occurrenceUid, "occurrenceUid must not be null");
		UUID alertUid = UUID.nameUUIDFromBytes(
			(kind.name() + ":" + subjectUid + ":" + occurrenceUid)
				.getBytes(StandardCharsets.UTF_8));
		return new OperatorAlertRequestedV1(
			alertUid,
			kind,
			subjectUid,
			source.topic(),
			source.partition(),
			source.offset(),
			summaryCode,
			promotionId,
			eventDate);
	}

	@Override
	public EventDescriptor descriptor() {
		return DESCRIPTOR;
	}

	@Override
	public String aggregateId() {
		return alertUid.toString();
	}

	@Override
	public String partitionKey() {
		return subjectUid.toString();
	}

	@Override
	public String deduplicationKey() {
		return "OPERATOR_ALERT:" + kind + ":" + subjectUid + ":" + alertUid;
	}

	public OperatorAlertSourcePosition sourcePosition() {
		return new OperatorAlertSourcePosition(sourceTopic, sourcePartition, sourceOffset);
	}
}
