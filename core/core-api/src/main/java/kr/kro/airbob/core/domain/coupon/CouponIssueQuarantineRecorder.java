package kr.kro.airbob.core.domain.coupon;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertRequest;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import lombok.RequiredArgsConstructor;

/**
 * 격리 기록과 운영자 알림을 한 트랜잭션으로 남기는 구현 컴포넌트
 */
@Component
@RequiredArgsConstructor
public class CouponIssueQuarantineRecorder {

	private final CouponIssueQuarantineRepository quarantineRepository;
	private final OperatorAlertOutboxPublisher alertPublisher;
	private final Clock clock;

	/**
	 * 격리 기록, 새로 격리했을 때만 알림
	 * 이미 격리됐거나 저장·취소가 끝난 발급이 다시 오면 아무것도 바꾸지 않음
	 */
	@Transactional
	public void record(CouponIssueId issueId, CouponIssueQuarantineCause cause,
		OperatorAlertSourcePosition sourcePosition) {
		Instant now = clock.instant();
		Optional<CouponIssueQuarantine> existing = quarantineRepository.findByIssueForUpdate(
			issueId.memberId(), issueId.couponId(), issueId.issuedAt());
		if (existing.isPresent() && !existing.get().quarantineAgain(cause, now)) {
			return;
		}
		if (existing.isEmpty()) {
			quarantineRepository.save(CouponIssueQuarantine.of(issueId, cause, now));
		}
		alertPublisher.append(OperatorAlertRequest.couponIssueQuarantined(sourcePosition));
	}

	/** 어느 발급인지 몰라 기록할 수 없는 메시지의 알림 */
	@Transactional
	public void recordUnidentified(OperatorAlertSourcePosition sourcePosition) {
		alertPublisher.append(OperatorAlertRequest.couponIssueQuarantined(sourcePosition));
	}
}
