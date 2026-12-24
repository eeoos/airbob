package kr.kro.airbob.core.domain.coupon.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponPendingIssues;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;

@DisplayName("저장을 기다리거나 격리된 발급의 상태 지표")
@ExtendWith(MockitoExtension.class)
class CouponIssuanceStateMetricsTest {

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	@Mock
	private CouponIssuanceStore store;
	@Mock
	private CouponIssueQuarantineRepository quarantineRepository;
	private CouponIssuanceStateMetrics metrics;

	@BeforeEach
	void setUp() {
		metrics = new CouponIssuanceStateMetrics(registry, store, quarantineRepository);
	}

	@Test
	@DisplayName("저장 대기 수, 가장 오래 기다린 초, 격리 수를 읽은 값으로 바꾼다")
	void refreshesState() {
		given(store.readPending()).willReturn(new CouponPendingIssues(3, Duration.ofMillis(1_500)));
		given(quarantineRepository.countByStatus(CouponIssueQuarantineStatus.QUARANTINED)).willReturn(2L);

		metrics.refresh();

		assertThat(gauge(CouponIssuanceStateMetrics.PENDING_COUNT)).isEqualTo(3);
		assertThat(gauge(CouponIssuanceStateMetrics.PENDING_OLDEST_AGE)).isEqualTo(1.5);
		assertThat(gauge(CouponIssuanceStateMetrics.QUARANTINED_COUNT)).isEqualTo(2);
	}

	@Test
	@DisplayName("한쪽을 읽지 못하면 옛 값을 남기지 않고 비우며, 다른 쪽은 그대로 바꾼다")
	void clearsUnreadableState() {
		given(store.readPending()).willReturn(new CouponPendingIssues(3, Duration.ofSeconds(1)));
		given(quarantineRepository.countByStatus(CouponIssueQuarantineStatus.QUARANTINED)).willReturn(2L);
		metrics.refresh();

		willThrow(new IllegalStateException("redis")).given(store).readPending();
		willReturn(5L).given(quarantineRepository).countByStatus(CouponIssueQuarantineStatus.QUARANTINED);
		metrics.refresh();

		assertThat(gauge(CouponIssuanceStateMetrics.PENDING_COUNT)).isNaN();
		assertThat(gauge(CouponIssuanceStateMetrics.PENDING_OLDEST_AGE)).isNaN();
		assertThat(gauge(CouponIssuanceStateMetrics.QUARANTINED_COUNT)).isEqualTo(5);

		willReturn(new CouponPendingIssues(0, Duration.ZERO)).given(store).readPending();
		willThrow(new IllegalStateException("database")).given(quarantineRepository)
			.countByStatus(CouponIssueQuarantineStatus.QUARANTINED);
		metrics.refresh();

		assertThat(gauge(CouponIssuanceStateMetrics.PENDING_COUNT)).isZero();
		assertThat(gauge(CouponIssuanceStateMetrics.QUARANTINED_COUNT)).isNaN();
	}

	private double gauge(String name) {
		return registry.get(name).gauge().value();
	}
}
