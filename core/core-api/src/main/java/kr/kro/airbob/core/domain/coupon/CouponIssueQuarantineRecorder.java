package kr.kro.airbob.core.domain.coupon;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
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
	private final MemberCouponRepository memberCouponRepository;
	private final OperatorAlertOutboxPublisher alertPublisher;
	private final Clock clock;

	/**
	 * 격리 기록, 새로 격리했을 때만 알림
	 * 이미 격리됐거나 취소한 발급이 다시 오면 아무것도 바꾸지 않음
	 * @return 저장을 기다리지 않는 발급인지, 다른 사본으로 이미 저장됐거나 다시 저장을 기다리는 중이면 false
	 */
	@Transactional
	public boolean record(CouponIssueId issueId, CouponIssueQuarantineCause cause, Instant failedAt,
		OperatorAlertSourcePosition sourcePosition) {
		Optional<CouponIssueQuarantine> existing = quarantineRepository.findByIssueForUpdate(
			issueId.memberId(), issueId.couponId(), issueId.issuedAt());
		if (memberCouponRepository.existsByMemberIdAndCouponId(issueId.memberId(), issueId.couponId())) {
			return false;
		}
		if (existing.isEmpty()) {
			quarantineRepository.save(CouponIssueQuarantine.of(issueId, cause, clock.instant()));
		} else if (!existing.get().isAwaitingSave()) {
			return true;
		} else if (!existing.get().quarantineAgain(cause, failedAt, clock.instant())) {
			return false;
		}
		alertPublisher.append(OperatorAlertRequest.couponIssueQuarantined(sourcePosition));
		return true;
	}

	/** 어느 발급인지 몰라 기록할 수 없는 메시지의 알림 */
	@Transactional
	public void recordUnidentified(OperatorAlertSourcePosition sourcePosition) {
		alertPublisher.append(OperatorAlertRequest.couponIssueQuarantined(sourcePosition));
	}
}
