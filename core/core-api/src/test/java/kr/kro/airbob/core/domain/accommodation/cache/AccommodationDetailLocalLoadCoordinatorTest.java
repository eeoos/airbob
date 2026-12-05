package kr.kro.airbob.core.domain.accommodation.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.accommodation.AccommodationDetailSnapshot;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("숙소 상세 로컬 단일 조회 조정자 단위 테스트")
class AccommodationDetailLocalLoadCoordinatorTest {

	@Test
	@DisplayName("분리된 이전 조회가 끝나도 이후에 등록된 조회는 제거하지 않는다")
	void detachedOldLoadCompletionDoesNotRemoveReplacementLoad() throws Exception {
		AccommodationDetailLocalLoadCoordinator coordinator = new AccommodationDetailLocalLoadCoordinator(
			mock(AccommodationDetailCacheMetricRecorder.class), Duration.ofSeconds(5));
		CountDownLatch oldLoadStarted = new CountDownLatch(1);
		CountDownLatch releaseOldLoad = new CountDownLatch(1);
		CompletableFuture<AccommodationDetailSnapshot> oldLoad = CompletableFuture
			.supplyAsync(() -> coordinator.loadOrJoin(1L, () -> {
				oldLoadStarted.countDown();
				await(releaseOldLoad);
				return snapshot("old");
			}));
		assertThat(oldLoadStarted.await(5, TimeUnit.SECONDS)).isTrue();

		coordinator.detachCurrent(1L);
		CountDownLatch replacementStarted = new CountDownLatch(1);
		CountDownLatch releaseReplacement = new CountDownLatch(1);
		CompletableFuture<AccommodationDetailSnapshot> replacement = CompletableFuture
			.supplyAsync(() -> coordinator.loadOrJoin(1L, () -> {
				replacementStarted.countDown();
				await(releaseReplacement);
				return snapshot("replacement");
			}));
		assertThat(replacementStarted.await(5, TimeUnit.SECONDS)).isTrue();

		releaseOldLoad.countDown();
		assertThat(oldLoad.get(5, TimeUnit.SECONDS).name()).isEqualTo("old");
		AtomicInteger unexpectedLoads = new AtomicInteger();
		AtomicReference<Thread> followerThread = new AtomicReference<>();
		CompletableFuture<AccommodationDetailSnapshot> follower = CompletableFuture.supplyAsync(() -> {
			followerThread.set(Thread.currentThread());
			return coordinator.loadOrJoin(1L, () -> {
				unexpectedLoads.incrementAndGet();
				return snapshot("unexpected");
			});
		});
		awaitWaiting(followerThread);

		releaseReplacement.countDown();

		assertThat(replacement.get(5, TimeUnit.SECONDS).name()).isEqualTo("replacement");
		assertThat(follower.get(5, TimeUnit.SECONDS).name()).isEqualTo("replacement");
		assertThat(unexpectedLoads).hasValue(0);
	}

	@Test
	@DisplayName("숙소 없음이 아닌 CoreException은 대기 요청도 재조회 없이 같은 예외를 받고 부정 지표를 남기지 않는다")
	void otherCoreExceptionReachesWaitersWithoutNegativeMetrics() throws Exception {
		AccommodationDetailCacheMetricRecorder metricRecorder = mock(AccommodationDetailCacheMetricRecorder.class);
		AccommodationDetailLocalLoadCoordinator coordinator = new AccommodationDetailLocalLoadCoordinator(
			metricRecorder, Duration.ofSeconds(5));
		CoreException failure = new CoreException(ErrorType.INTERNAL_SERVER_ERROR);
		CountDownLatch leaderStarted = new CountDownLatch(1);
		CountDownLatch releaseLeader = new CountDownLatch(1);
		CompletableFuture<AccommodationDetailSnapshot> leader = CompletableFuture
			.supplyAsync(() -> coordinator.loadOrJoin(1L, () -> {
				leaderStarted.countDown();
				await(releaseLeader);
				throw failure;
			}));
		assertThat(leaderStarted.await(5, TimeUnit.SECONDS)).isTrue();
		AtomicInteger followerLoads = new AtomicInteger();
		AtomicReference<Thread> followerThread = new AtomicReference<>();
		CompletableFuture<AccommodationDetailSnapshot> follower = CompletableFuture.supplyAsync(() -> {
			followerThread.set(Thread.currentThread());
			return coordinator.loadOrJoin(1L, () -> {
				followerLoads.incrementAndGet();
				return snapshot("unexpected");
			});
		});
		awaitWaiting(followerThread);

		releaseLeader.countDown();

		assertThatThrownBy(() -> leader.get(5, TimeUnit.SECONDS)).hasCause(failure);
		assertThatThrownBy(() -> follower.get(5, TimeUnit.SECONDS)).hasCause(failure);
		assertThat(followerLoads).hasValue(0);
		then(metricRecorder).should(never())
			.recordRequest(AccommodationDetailCacheMetricRecorder.RequestResult.NEGATIVE_LOADED);
		then(metricRecorder).should(never())
			.recordRequest(AccommodationDetailCacheMetricRecorder.RequestResult.NEGATIVE_COALESCED);
	}

	private static AccommodationDetailSnapshot snapshot(String name) {
		return new AccommodationDetailSnapshot(
			1L, name, null, null, null, null, null, null, "Asia/Seoul",
			null, null, null, null, List.of(), List.of(), null);
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(5, TimeUnit.SECONDS)) {
				throw new IllegalStateException("latch wait timed out");
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(exception);
		}
	}

	private static void awaitWaiting(AtomicReference<Thread> threadReference) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (System.nanoTime() < deadline) {
			Thread thread = threadReference.get();
			if (thread != null
				&& (thread.getState() == Thread.State.WAITING
					|| thread.getState() == Thread.State.TIMED_WAITING)) {
				return;
			}
			try {
				Thread.sleep(1);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(exception);
			}
		}
		throw new IllegalStateException("replacement 조회 follower가 대기 상태에 진입하지 않음");
	}
}
