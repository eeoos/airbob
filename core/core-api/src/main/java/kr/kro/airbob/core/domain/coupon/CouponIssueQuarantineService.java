package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import lombok.RequiredArgsConstructor;

/**
 * 저장할 수 없는 발급의 격리
 */
@Service
@RequiredArgsConstructor
public class CouponIssueQuarantineService {

	private final CouponIssueQuarantineRecorder recorder;
	private final CouponIssuanceStore store;

	/**
	 * 격리 기록과 알림을 남긴 뒤 저장 대기에서 제거
	 * 저장 대기에 남으면 저장이 밀린 것으로 보여 모든 캠페인의 발급이 멈추므로, 제거에 실패하면 예외로 알려 다시 부르게 함
	 * @param failedAt 저장에 실패해 DLT로 보낸 시각
	 */
	public void quarantine(CouponIssueId issueId, CouponIssueQuarantineCause cause, Instant failedAt,
		OperatorAlertSourcePosition sourcePosition) {
		if (recorder.record(issueId, cause, failedAt, sourcePosition)) {
			store.quarantine(issueId);
		}
	}

	/** 어느 발급인지 모르는 메시지의 알림, 그 발급의 저장 대기는 남아 있어 새 메시지로 다시 발행 */
	public void alertUnidentified(OperatorAlertSourcePosition sourcePosition) {
		recorder.recordUnidentified(sourcePosition);
	}
}
