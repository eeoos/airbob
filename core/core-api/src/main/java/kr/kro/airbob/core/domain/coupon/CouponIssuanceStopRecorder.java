package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStop;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueOutageRepository;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertRequest;
import lombok.RequiredArgsConstructor;

/**
 * 발급이 멈춘 원인의 운영자 알림을 남기는 구현 컴포넌트
 * 알림은 원인과 시작 시각으로 구분되어 같은 원인을 여러 번 기록해도 하나
 */
@Component
@RequiredArgsConstructor
public class CouponIssuanceStopRecorder {

	private final CouponIssueOutageRepository outageRepository;
	private final OperatorAlertOutboxPublisher alertPublisher;

	@Transactional
	public void record(CouponIssuanceStop stop) {
		alertPublisher.append(switch (stop.cause()) {
			case SAVE_DELAYED -> OperatorAlertRequest.couponIssueSaveDelayed(stop.startedAt());
			case RECORDS_LOST -> OperatorAlertRequest.couponIssueRecordsLost(stop.startedAt());
			case CAMPAIGN_RECORDS_MISSING -> OperatorAlertRequest.couponCampaignRecordsMissing(
				stop.couponId().orElseThrow(), stop.startedAt());
		});
	}

	/** Redis 연결 장애의 기록과 알림, 앞서 기록한 장애가 이어지는 중이면 아무것도 하지 않음 */
	@Transactional
	public void recordOutage(Instant startedAt) {
		if (outageRepository.insertIfAbsent(startedAt)) {
			alertPublisher.append(OperatorAlertRequest.couponIssueStoreUnavailable(startedAt));
		}
	}

	@Transactional
	public void clearOutage() {
		outageRepository.delete();
	}
}
