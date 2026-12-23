package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineService;
import kr.kro.airbob.core.domain.coupon.CouponIssueSavingService;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventDestination;
import kr.kro.airbob.core.support.messaging.event.InvalidIntegrationEventException;
import kr.kro.airbob.core.support.messaging.kafka.DltIncidentAcknowledger;
import kr.kro.airbob.core.support.messaging.kafka.KafkaRetryHeaders;
import lombok.RequiredArgsConstructor;

/**
 * 확정된 발급을 묶음으로 저장하는 소비자와, 저장할 수 없는 발급을 격리하는 DLT 소비자
 * 앞선 메시지를 건너뛰면 발급을 잃으므로 새 그룹도 처음부터 읽음
 */
@Component
@RequiredArgsConstructor
public class CouponIssueListener {

	static final String SAVING_LISTENER_ID = "coupon-issue-saving";
	static final String DLT_LISTENER_ID = "coupon-issue-quarantine";
	private static final String DLT_TOPIC = CouponIssueConfirmedV1.TOPIC
		+ IntegrationEventDestination.Topic.DLT_SUFFIX;
	private static final String READ_FROM_EARLIEST = "auto.offset.reset=earliest";

	private final IntegrationEventCodec codec;
	private final CouponIssueSavingService savingService;
	private final CouponIssueQuarantineService quarantineService;
	private final DltIncidentAcknowledger dltIncidentAcknowledger;

	/**
	 * 저장할 수 없는 레코드를 지정해 던지면 그 앞까지 커밋하고 그 레코드만 DLT로 보낸 뒤 나머지를 다시 받음
	 */
	@KafkaListener(id = SAVING_LISTENER_ID, topics = CouponIssueConfirmedV1.TOPIC, groupId = "${coupon.issuance.kafka.saving-group:coupon-issue-saving-group}", containerFactory = CouponIssuanceKafkaConsumerConfiguration.CONTAINER_FACTORY, batch = "true", concurrency = "3", properties = {
		"max.poll.records=500", READ_FROM_EARLIEST})
	public void handle(List<ConsumerRecord<String, String>> records) {
		List<CouponIssueId> issueIds = readUntilUnreadable(records);
		savingService.save(issueIds).ifPresent(unsavable -> {
			throw createRecordFailure(records.get(issueIds.indexOf(unsavable.issueId())), unsavable.cause());
		});
		if (issueIds.size() < records.size()) {
			throw createRecordFailure(records.get(issueIds.size()), CouponIssueQuarantineCause.UNREADABLE_MESSAGE);
		}
	}

	@KafkaListener(id = DLT_LISTENER_ID, topics = DLT_TOPIC, groupId = "${coupon.issuance.kafka.quarantine-group:coupon-issue-quarantine-group}", containerFactory = CouponIssuanceKafkaConsumerConfiguration.DLT_CONTAINER_FACTORY, properties = READ_FROM_EARLIEST)
	public void handleDlt(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
		dltIncidentAcknowledger.acknowledgeAfterRecording(record, acknowledgment, () -> quarantine(record));
	}

	private void quarantine(ConsumerRecord<String, String> record) {
		OperatorAlertSourcePosition sourcePosition = sourcePosition(record);
		readMessage(record).or(() -> readIssueIdHeader(record)).ifPresentOrElse(
			issueId -> quarantineService.quarantine(issueId, readQuarantineCause(record),
				Instant.ofEpochMilli(record.timestamp()), sourcePosition),
			() -> quarantineService.alertUnidentified(sourcePosition));
	}

	private List<CouponIssueId> readUntilUnreadable(List<ConsumerRecord<String, String>> records) {
		List<CouponIssueId> issueIds = new ArrayList<>(records.size());
		for (ConsumerRecord<String, String> record : records) {
			Optional<CouponIssueId> issueId = readMessage(record);
			if (issueId.isEmpty()) {
				break;
			}
			issueIds.add(issueId.get());
		}
		return issueIds;
	}

	private Optional<CouponIssueId> readMessage(ConsumerRecord<String, String> record) {
		try {
			return Optional.of(codec.decode(record.value(), CouponIssueConfirmedV1.DESCRIPTOR,
				CouponIssueConfirmedV1.class).payload().toIssueId());
		} catch (InvalidIntegrationEventException unreadable) {
			return Optional.empty();
		}
	}

	private Optional<CouponIssueId> readIssueIdHeader(ConsumerRecord<String, String> record) {
		try {
			return KafkaRetryHeaders.readStringHeader(record.headers(), CouponIssueConfirmedV1.ISSUE_ID_HEADER)
				.map(CouponIssueId::from);
		} catch (IllegalArgumentException unreadable) {
			return Optional.empty();
		}
	}

	private CouponIssueQuarantineCause readQuarantineCause(ConsumerRecord<String, String> record) {
		return KafkaRetryHeaders.readStringHeader(record.headers(),
			CouponIssuanceKafkaConsumerConfiguration.QUARANTINE_CAUSE_HEADER)
			.map(CouponIssueQuarantineCause::valueOf)
			.orElse(CouponIssueQuarantineCause.UNREADABLE_MESSAGE);
	}

	private OperatorAlertSourcePosition sourcePosition(ConsumerRecord<String, String> record) {
		KafkaRetryHeaders.RecordCoordinates coordinates = KafkaRetryHeaders.canonicalSourceCoordinates(
			record, CouponIssueConfirmedV1.TOPIC);
		return OperatorAlertSourcePosition.from(CouponIssueConfirmedV1.DESCRIPTOR, coordinates.topic(),
			coordinates.partition(), coordinates.offset());
	}

	private static BatchListenerFailedException createRecordFailure(ConsumerRecord<String, String> record,
		CouponIssueQuarantineCause cause) {
		return new BatchListenerFailedException("Coupon issue cannot be saved",
			new UnsavableCouponIssueException(cause), record);
	}
}
