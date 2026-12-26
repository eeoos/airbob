package kr.kro.airbob.core.domain.operatoralert;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertRequestedV1;

@Component
public class OperatorAlertOutboxPublisher {

	private final OperatorAlertOutboxAppender outboxAppender;

	public OperatorAlertOutboxPublisher(OperatorAlertOutboxAppender outboxAppender) {
		this.outboxAppender = outboxAppender;
	}

	/** MANDATORY인 outbox 저장으로 호출자의 상태 변경 트랜잭션에 참여 */
	public OperatorAlertPublication append(OperatorAlertRequest request) {
		OperatorAlertRequestedV1 event = createEvent(request);
		boolean appended = outboxAppender.appendIfAbsent(event);
		return new OperatorAlertPublication(event.alertUid(), appended);
	}

	private OperatorAlertRequestedV1 createEvent(OperatorAlertRequest request) {
		return OperatorAlertRequestedV1.create(
			request.kind(),
			request.subjectUid(),
			request.summaryCode(),
			request.sourcePosition(),
			request.promotionId(),
			request.eventDate(),
			request.occurrenceUid());
	}
}
