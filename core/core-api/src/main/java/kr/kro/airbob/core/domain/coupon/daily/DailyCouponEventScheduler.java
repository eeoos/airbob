package kr.kro.airbob.core.domain.coupon.daily;

import static kr.kro.airbob.core.api.config.SchedulingConfiguration.COUPON_ISSUANCE_TASK_SCHEDULER;

import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.CouponStockPreparationService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 오늘의 이벤트 캠페인을 만들고 준비하는 주기 작업
 * 정해진 시각에 한 번 돌면 그 순간 앱이 꺼져 있을 때 하루를 놓치므로, 5분마다 아직 하지 않은 일만 이어서 함
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyCouponEventScheduler {

	/** 다른 앱이나 관리자가 먼저 만들었거나 준비했거나 바꿔서 할 일이 없어진 결과 */
	private static final Set<ErrorType> HANDLED_BY_OTHERS = EnumSet.of(
		ErrorType.COUPON_EVENT_DATE_DUPLICATE, ErrorType.COUPON_ALREADY_PREPARED,
		ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED, ErrorType.COUPON_NOT_FOUND);

	private final DailyCouponEventService eventService;
	private final CouponStockPreparationService preparationService;

	/** 실패가 없으면 알림을 보지 않음, 확인 도중에 켜거나 만든 이벤트는 준비하지 못한 것이 아님 */
	@Scheduled(fixedDelay = 5, timeUnit = TimeUnit.MINUTES, scheduler = COUPON_ISSUANCE_TASK_SCHEDULER)
	public void openTodayEvent() {
		boolean created = runSafely("create", eventService::createTodayCampaign);
		boolean prepared = runSafely("prepare",
			() -> eventService.getCouponIdToPrepare().ifPresent(preparationService::prepare));
		if (!created || !prepared) {
			runSafely("alert", eventService::alertIfNotPrepared);
		}
	}

	// 앞의 단계가 실패해도 다음 단계와 다음 확인을 이어감
	private static boolean runSafely(String step, Runnable action) {
		try {
			action.run();
			return true;
		} catch (RuntimeException failure) {
			if (failure instanceof CoreException rejection && HANDLED_BY_OTHERS.contains(rejection.getErrorType())) {
				return true;
			}
			log.error("Daily coupon event task failed. step={}", step, failure);
			return false;
		}
	}
}
