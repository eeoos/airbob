package kr.kro.airbob.core.domain.coupon;

import static kr.kro.airbob.core.api.config.SchedulingConfiguration.COUPON_ISSUANCE_TASK_SCHEDULER;

import java.util.concurrent.TimeUnit;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssuanceStateMetrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 쿠폰 발급의 주기 작업
 * 다시 발행이 브로커의 응답을 오래 기다려도 나머지가 밀리지 않도록 작업을 나누고 전용 스케줄러 사용
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponIssuanceScheduler {

	private final CouponIssueRepublishService republishService;
	private final CouponIssueCancelService cancelService;
	private final CouponCampaignReopenService reopenService;
	private final CouponIssuanceStopMonitorService stopMonitorService;
	private final CouponCampaignCleanupService cleanupService;
	private final CouponIssuanceStateMetrics stateMetrics;

	/** 저장을 기다리는 발급과 격리를 푼 발급의 다시 발행, 도중에 멈춘 취소의 마무리 */
	@Scheduled(fixedDelay = 5, timeUnit = TimeUnit.SECONDS, scheduler = COUPON_ISSUANCE_TASK_SCHEDULER)
	public void processUnsettledIssues() {
		runSafely("republish-due", republishService::republishDue);
		runSafely("republish-retrying", republishService::republishRetrying);
		runSafely("finish-canceling", cancelService::finishCanceling);
	}

	@Scheduled(fixedDelay = 5, timeUnit = TimeUnit.SECONDS, scheduler = COUPON_ISSUANCE_TASK_SCHEDULER)
	public void reopenClosedCampaigns() {
		reopenService.reopenClosed();
	}

	/** 멈춘 원인의 감시와 상태 지표 갱신 */
	@Scheduled(fixedDelay = 5, timeUnit = TimeUnit.SECONDS, scheduler = COUPON_ISSUANCE_TASK_SCHEDULER)
	public void monitorStops() {
		runSafely("monitor-stops", stopMonitorService::monitor);
		runSafely("refresh-metrics", stateMetrics::refresh);
	}

	@Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES, scheduler = COUPON_ISSUANCE_TASK_SCHEDULER)
	public void removeEndedCampaigns() {
		cleanupService.removeEnded();
	}

	// Redis나 DB가 멈춰 앞의 처리가 실패해도 그것을 쓰지 않는 뒤의 처리는 이어감
	private static void runSafely(String step, Runnable action) {
		try {
			action.run();
		} catch (RuntimeException failure) {
			log.error("Coupon issuance task failed. step={}", step, failure);
		}
	}
}
