package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueSavingService;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import lombok.RequiredArgsConstructor;

/**
 * 확정된 발급을 묶음으로 저장하는 소비자
 * 앞선 메시지를 건너뛰면 발급을 잃으므로 새 그룹도 처음부터 읽음
 */
@Component
@RequiredArgsConstructor
public class CouponIssueListener {

	static final String SAVING_LISTENER_ID = "coupon-issue-saving";
	static final String SAVING_GROUP = "${coupon.issuance.kafka.saving-group:coupon-issue-saving-group}";
	private static final String READ_FROM_EARLIEST = "auto.offset.reset=earliest";

	private final CouponIssueMessageReader messageReader;
	private final CouponIssueSavingService savingService;

	/**
	 * 저장할 수 없는 레코드를 지정해 던지면 그 앞까지 커밋하고 그 레코드만 격리한 뒤 나머지를 다시 받음
	 */
	@KafkaListener(id = SAVING_LISTENER_ID, topics = CouponIssueConfirmedV1.TOPIC, groupId = SAVING_GROUP, containerFactory = CouponIssuanceKafkaConsumerConfiguration.CONTAINER_FACTORY, batch = "true", concurrency = "3", properties = {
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

	private List<CouponIssueId> readUntilUnreadable(List<ConsumerRecord<String, String>> records) {
		List<CouponIssueId> issueIds = new ArrayList<>(records.size());
		for (ConsumerRecord<String, String> record : records) {
			Optional<CouponIssueId> issueId = messageReader.findIssueIdInMessage(record);
			if (issueId.isEmpty()) {
				break;
			}
			issueIds.add(issueId.get());
		}
		return issueIds;
	}

	private static BatchListenerFailedException createRecordFailure(ConsumerRecord<String, String> record,
		CouponIssueQuarantineCause cause) {
		return new BatchListenerFailedException("Coupon issue cannot be saved",
			new UnsavableCouponIssueException(cause), record);
	}
}
