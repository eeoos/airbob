package kr.kro.airbob.core.domain.coupon.daily;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Scheduled;

import kr.kro.airbob.core.api.config.SchedulingConfiguration;
import kr.kro.airbob.core.domain.coupon.CouponStockPreparationService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("매일 여는 쿠폰 이벤트의 주기 작업")
@ExtendWith(MockitoExtension.class)
class DailyCouponEventSchedulerTest {

	private static final long COUPON = 1L;

	@Mock
	private DailyCouponEventService eventService;
	@Mock
	private CouponStockPreparationService preparationService;
	@InjectMocks
	private DailyCouponEventScheduler scheduler;

	@Test
	@DisplayName("만들기와 준비가 끝나면 알림을 보지 않는다")
	void skipsAlertWithoutFailure() {
		given(eventService.getCouponIdToPrepare()).willReturn(Optional.of(COUPON));

		scheduler.openTodayEvent();

		then(eventService).should().createTodayCampaign();
		then(preparationService).should().prepare(COUPON);
		then(eventService).should(never()).alertIfNotPrepared();
	}

	@Test
	@DisplayName("준비할 캠페인이 없으면 준비하지 않는다")
	void skipsPreparationWithoutCampaign() {
		given(eventService.getCouponIdToPrepare()).willReturn(Optional.empty());

		scheduler.openTodayEvent();

		then(preparationService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("만들기가 실패해도 준비와 알림을 이어서 하고, 예외를 던지지 않는다")
	void continuesAfterCreationFailure() {
		willThrow(new IllegalStateException("database")).given(eventService).createTodayCampaign();
		given(eventService.getCouponIdToPrepare()).willReturn(Optional.of(COUPON));

		assertThatCode(scheduler::openTodayEvent).doesNotThrowAnyException();

		then(preparationService).should().prepare(COUPON);
		then(eventService).should().alertIfNotPrepared();
	}

	@Test
	@DisplayName("모든 단계가 실패해도 예외를 던지지 않아 다음 확인이 이어진다")
	void keepsCheckingAfterEveryStepFails() {
		willThrow(new IllegalStateException("database")).given(eventService).createTodayCampaign();
		given(eventService.getCouponIdToPrepare()).willReturn(Optional.of(COUPON));
		willThrow(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE)).given(preparationService).prepare(any());
		willThrow(new IllegalStateException("database")).given(eventService).alertIfNotPrepared();

		assertThatCode(() -> {
			scheduler.openTodayEvent();
			scheduler.openTodayEvent();
		}).doesNotThrowAnyException();

		then(eventService).should(times(2)).alertIfNotPrepared();
	}

	@Test
	@DisplayName("관리자가 먼저 만들어 만들기가 거절되면 실패로 보지 않고 준비로 넘어간다")
	void preparesCampaignCreatedByOthers() {
		willThrow(new CoreException(ErrorType.COUPON_EVENT_DATE_DUPLICATE)).given(eventService).createTodayCampaign();
		given(eventService.getCouponIdToPrepare()).willReturn(Optional.of(COUPON));

		scheduler.openTodayEvent();

		then(preparationService).should().prepare(COUPON);
		then(eventService).should(never()).alertIfNotPrepared();
	}

	@ParameterizedTest
	@EnumSource(value = ErrorType.class, names = {"COUPON_ALREADY_PREPARED", "COUPON_STOCK_PREPARATION_NOT_ALLOWED",
		"COUPON_NOT_FOUND"})
	@DisplayName("다른 앱이나 관리자가 먼저 준비했거나 바꿨거나 지운 캠페인은 실패로 보지 않는다")
	void ignoresCampaignHandledByOthers(ErrorType handled) {
		given(eventService.getCouponIdToPrepare()).willReturn(Optional.of(COUPON));
		willThrow(new CoreException(handled)).given(preparationService).prepare(COUPON);

		scheduler.openTodayEvent();

		then(eventService).should(never()).alertIfNotPrepared();
	}

	@Test
	@DisplayName("앱이 뜨면 바로, 그 뒤 5분 간격으로 쿠폰 전용 스케줄러에서 돈다")
	void runsEveryFiveMinutesOnCouponScheduler() throws NoSuchMethodException {
		Scheduled task = DailyCouponEventScheduler.class.getMethod("openTodayEvent").getAnnotation(Scheduled.class);

		assertThat(task.scheduler()).isEqualTo(SchedulingConfiguration.COUPON_ISSUANCE_TASK_SCHEDULER);
		assertThat(Duration.of(task.fixedDelay(), task.timeUnit().toChronoUnit())).isEqualTo(Duration.ofMinutes(5));
		assertThat(task.initialDelay()).as("no initial delay").isNegative();
	}
}
