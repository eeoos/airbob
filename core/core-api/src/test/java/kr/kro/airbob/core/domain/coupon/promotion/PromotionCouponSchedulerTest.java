package kr.kro.airbob.core.domain.coupon.promotion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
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

@DisplayName("이벤트의 오늘 회차를 여는 주기 작업")
@ExtendWith(MockitoExtension.class)
class PromotionCouponSchedulerTest {

	private static final long PROMOTION = 1L;
	private static final long OTHER_PROMOTION = 2L;
	private static final long COUPON = 10L;

	@Mock
	private PromotionCouponOpeningService openingService;
	@Mock
	private CouponStockPreparationService preparationService;
	@InjectMocks
	private PromotionCouponScheduler scheduler;

	@BeforeEach
	void openOnePromotion() {
		lenient().when(openingService.getPromotionIdsToOpen()).thenReturn(List.of(PROMOTION));
	}

	@Test
	@DisplayName("만들기와 준비가 끝나면 알림을 보지 않는다")
	void skipsAlertWithoutFailure() {
		given(openingService.getCouponIdToPrepare(PROMOTION)).willReturn(Optional.of(COUPON));

		scheduler.openTodayCoupons();

		then(openingService).should().createTodayCoupon(PROMOTION);
		then(preparationService).should().prepare(COUPON);
		then(openingService).should(never()).alertIfNotPrepared(PROMOTION);
	}

	@Test
	@DisplayName("준비할 회차가 없으면 준비하지 않는다")
	void skipsPreparationWithoutCoupon() {
		given(openingService.getCouponIdToPrepare(PROMOTION)).willReturn(Optional.empty());

		scheduler.openTodayCoupons();

		then(preparationService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("만들기가 실패해도 준비와 알림을 이어서 하고, 예외를 던지지 않는다")
	void continuesAfterCreationFailure() {
		willThrow(new IllegalStateException("database")).given(openingService).createTodayCoupon(PROMOTION);
		given(openingService.getCouponIdToPrepare(PROMOTION)).willReturn(Optional.of(COUPON));

		assertThatCode(scheduler::openTodayCoupons).doesNotThrowAnyException();

		then(preparationService).should().prepare(COUPON);
		then(openingService).should().alertIfNotPrepared(PROMOTION);
	}

	@Test
	@DisplayName("모든 단계가 실패해도 예외를 던지지 않아 다음 확인이 이어진다")
	void keepsCheckingAfterEveryStepFails() {
		willThrow(new IllegalStateException("database")).given(openingService).createTodayCoupon(PROMOTION);
		given(openingService.getCouponIdToPrepare(PROMOTION)).willReturn(Optional.of(COUPON));
		willThrow(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE)).given(preparationService).prepare(any());
		willThrow(new IllegalStateException("database")).given(openingService).alertIfNotPrepared(PROMOTION);

		assertThatCode(() -> {
			scheduler.openTodayCoupons();
			scheduler.openTodayCoupons();
		}).doesNotThrowAnyException();

		then(openingService).should(times(2)).alertIfNotPrepared(PROMOTION);
	}

	@Test
	@DisplayName("한 이벤트의 모든 단계가 실패해도 다음 이벤트를 이어서 연다")
	void continuesWithNextPromotionAfterFailure() {
		given(openingService.getPromotionIdsToOpen()).willReturn(List.of(PROMOTION, OTHER_PROMOTION));
		willThrow(new IllegalStateException("database")).given(openingService).createTodayCoupon(PROMOTION);
		willThrow(new IllegalStateException("database")).given(openingService).getCouponIdToPrepare(PROMOTION);
		willThrow(new IllegalStateException("database")).given(openingService).alertIfNotPrepared(PROMOTION);
		given(openingService.getCouponIdToPrepare(OTHER_PROMOTION)).willReturn(Optional.of(COUPON));

		scheduler.openTodayCoupons();

		then(openingService).should().createTodayCoupon(OTHER_PROMOTION);
		then(preparationService).should().prepare(COUPON);
		then(openingService).should(never()).alertIfNotPrepared(OTHER_PROMOTION);
	}

	@ParameterizedTest
	@EnumSource(value = ErrorType.class, names = {"COUPON_ALREADY_PREPARED", "COUPON_STOCK_PREPARATION_NOT_ALLOWED",
		"COUPON_NOT_FOUND"})
	@DisplayName("다른 앱이나 관리자가 먼저 준비했거나 바꿨거나 지운 회차는 실패로 보지 않는다")
	void ignoresCouponHandledByOthers(ErrorType handled) {
		given(openingService.getCouponIdToPrepare(PROMOTION)).willReturn(Optional.of(COUPON));
		willThrow(new CoreException(handled)).given(preparationService).prepare(COUPON);

		scheduler.openTodayCoupons();

		then(openingService).should(never()).alertIfNotPrepared(PROMOTION);
	}

	@Test
	@DisplayName("확인 도중에 관리자가 지운 이벤트는 실패로 보지 않고 다음 이벤트를 이어서 연다")
	void ignoresPromotionDeletedDuringCheck() {
		given(openingService.getPromotionIdsToOpen()).willReturn(List.of(PROMOTION, OTHER_PROMOTION));
		willThrow(new CoreException(ErrorType.PROMOTION_NOT_FOUND)).given(openingService).createTodayCoupon(PROMOTION);
		given(openingService.getCouponIdToPrepare(PROMOTION)).willReturn(Optional.empty());
		given(openingService.getCouponIdToPrepare(OTHER_PROMOTION)).willReturn(Optional.of(COUPON));

		scheduler.openTodayCoupons();

		then(openingService).should(never()).alertIfNotPrepared(PROMOTION);
		then(openingService).should().createTodayCoupon(OTHER_PROMOTION);
		then(preparationService).should().prepare(COUPON);
	}

	@Test
	@DisplayName("앱이 뜨면 바로, 그 뒤 5분 간격으로 쿠폰 전용 스케줄러에서 돈다")
	void runsEveryFiveMinutesOnCouponScheduler() throws NoSuchMethodException {
		Scheduled task = PromotionCouponScheduler.class.getMethod("openTodayCoupons").getAnnotation(Scheduled.class);

		assertThat(task.scheduler()).isEqualTo(SchedulingConfiguration.COUPON_ISSUANCE_TASK_SCHEDULER);
		assertThat(Duration.of(task.fixedDelay(), task.timeUnit().toChronoUnit())).isEqualTo(Duration.ofMinutes(5));
		assertThat(task.initialDelay()).as("no initial delay").isNegative();
	}
}
