package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Scheduled;

import kr.kro.airbob.core.api.config.SchedulingConfiguration;
import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssuanceStateMetrics;

@DisplayName("쿠폰 발급의 주기 작업")
@ExtendWith(MockitoExtension.class)
class CouponIssuanceSchedulerTest {

	@Mock
	private CouponIssueRepublishService republishService;
	@Mock
	private CouponIssueCancelService cancelService;
	@Mock
	private CouponCampaignReopenService reopenService;
	@Mock
	private CouponIssuanceStopMonitorService stopMonitorService;
	@Mock
	private CouponCampaignCleanupService cleanupService;
	@Mock
	private CouponIssuanceStateMetrics stateMetrics;
	@InjectMocks
	private CouponIssuanceScheduler scheduler;

	@Test
	@DisplayName("다시 발행은 저장을 기다리는 발급, 격리를 푼 발급, 끝나지 않은 취소를 차례로 처리한다")
	void processesUnsettledIssues() {
		scheduler.processUnsettledIssues();

		then(republishService).should().republishDue();
		then(republishService).should().republishRetrying();
		then(cancelService).should().finishCanceling();
	}

	@Test
	@DisplayName("앞의 처리가 실패해도 나머지를 처리하고, 예외를 던지지 않는다")
	void continuesAfterFailure() {
		willThrow(new IllegalStateException("redis")).given(republishService).republishDue();
		willThrow(new IllegalStateException("database")).given(republishService).republishRetrying();

		assertThatCode(scheduler::processUnsettledIssues).doesNotThrowAnyException();

		then(cancelService).should().finishCanceling();
	}

	@Test
	@DisplayName("중단 감시가 실패해도 상태 지표를 새로 읽는다")
	void refreshesMetricsAfterMonitorFailure() {
		willThrow(new IllegalStateException("database")).given(stopMonitorService).monitor();

		assertThatCode(scheduler::monitorStops).doesNotThrowAnyException();

		then(stateMetrics).should().refresh();
	}

	@Test
	@DisplayName("닫힌 캠페인 다시 열기, 중단 감시, 끝난 캠페인 정리를 각각 부른다")
	void delegatesOtherTasks() {
		scheduler.reopenClosedCampaigns();
		scheduler.monitorStops();
		scheduler.removeEndedCampaigns();

		then(reopenService).should().reopenClosed();
		then(stopMonitorService).should().monitor();
		then(cleanupService).should().removeEnded();
	}

	@Test
	@DisplayName("정리만 1분, 나머지는 5초 간격으로 쿠폰 전용 스케줄러에서 돈다")
	void runsOnCouponScheduler() {
		Map<String, Scheduled> tasks = Arrays.stream(CouponIssuanceScheduler.class.getDeclaredMethods())
			.filter(method -> method.isAnnotationPresent(Scheduled.class))
			.collect(Collectors.toMap(method -> method.getName(), method -> method.getAnnotation(Scheduled.class)));

		assertThat(tasks.values()).extracting(Scheduled::scheduler)
			.containsOnly(SchedulingConfiguration.COUPON_ISSUANCE_TASK_SCHEDULER);
		assertThat(tasks).hasSize(4).allSatisfy((name, task) -> assertThat(
			Duration.of(task.fixedDelay(), task.timeUnit().toChronoUnit()))
			.isEqualTo(name.equals("removeEndedCampaigns") ? Duration.ofMinutes(1) : Duration.ofSeconds(5)));
	}
}
