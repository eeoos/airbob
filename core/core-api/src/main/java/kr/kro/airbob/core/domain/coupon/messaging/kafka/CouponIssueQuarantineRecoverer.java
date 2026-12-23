package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;

import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineService;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import lombok.RequiredArgsConstructor;

/**
 * 저장할 수 없는 발급의 원본을 DLT에 남긴 뒤 격리
 * 같은 회원의 발급을 차례로 처리하는 저장 소비자가 직접 격리해, 격리하는 사이에 다른 사본이 저장되지 않게 함
 */
@RequiredArgsConstructor
class CouponIssueQuarantineRecoverer implements ConsumerRecordRecoverer {

	private final ConsumerRecordRecoverer deadLetterRecoverer;
	private final CouponIssueMessageReader messageReader;
	private final CouponIssueQuarantineService quarantineService;

	/** 실패하면 예외로 알려 같은 레코드를 다시 받음, 그때 원본은 DLT에 한 번 더 남을 수 있음 */
	@Override
	public void accept(ConsumerRecord<?, ?> record, Exception failure) {
		// 격리를 먼저 기록하면 DLT로 보내지 못했을 때 다시 받은 레코드를 격리된 발급으로 보고 건너뛰어 원본이 남지 않음
		deadLetterRecoverer.accept(record, failure);
		CouponIssueQuarantineCause cause = UnsavableCouponIssueException.findQuarantineCause(failure);
		OperatorAlertSourcePosition sourcePosition = OperatorAlertSourcePosition.from(
			CouponIssueConfirmedV1.DESCRIPTOR, record.topic(), record.partition(), record.offset());
		messageReader.findIssueId(record).ifPresentOrElse(
			issueId -> quarantineService.quarantine(issueId, cause, sourcePosition),
			() -> quarantineService.alertUnidentified(sourcePosition));
	}
}
