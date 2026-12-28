package kr.kro.airbob.core.domain.coupon.promotion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.testsupport.ManualTicker;

/** 단조 시계를 재는 때와 만료처럼 HTTP 테스트로 정밀하게 정할 수 없는 것만 확인, 화면에 보이는 결과는 PromotionViewingApiIntegrationTest가 확인 */
@ExtendWith(MockitoExtension.class)
@DisplayName("이벤트 상세 캐시")
class PromotionDetailCacheTest {

	private static final long PROMOTION_ID = 1L;
	private static final int CALLERS = 5;
	private static final LocalDateTime DATABASE_NOW = LocalDateTime.of(2026, 12, 28, 3, 0);

	@Mock
	private PromotionReader promotionReader;
	@Mock
	private CouponReader couponReader;
	@Mock
	private PlatformTransactionManager transactionManager;
	private final ManualTicker ticker = new ManualTicker();
	private PromotionDetailCache cache;

	@BeforeEach
	void setUp() {
		cache = new PromotionDetailCache(promotionReader, couponReader, transactionManager, ticker);
	}

	@Test
	@DisplayName("DB 시각을 읽는 데 걸린 시간은 더하지 않고 그 뒤에 흐른 시간만 더해, 서버 시각이 DB 시각을 앞서지 않는다")
	void addsOnlyTimeElapsedAfterDatabaseTime() {
		given(couponReader.readDatabaseNow()).willAnswer(call -> {
			ticker.advance(Duration.ofMillis(100));
			return DATABASE_NOW;
		});
		given(promotionReader.findActive(PROMOTION_ID)).willAnswer(call -> {
			ticker.advance(Duration.ofMillis(30));
			return Optional.of(promotion());
		});

		assertThat(readServerTime()).isEqualTo(DATABASE_NOW.plus(Duration.ofMillis(30)));
	}

	@Test
	@DisplayName("다 읽은 때가 아니라 DB 시각을 받은 때부터 1초 동안 다시 읽지 않고, 그사이 조회해도 1초가 늘어나지 않는다")
	void expiresSecondAfterDatabaseTimeEvenIfViewed() {
		given(couponReader.readDatabaseNow()).willAnswer(call -> {
			ticker.advance(Duration.ofSeconds(5));
			return DATABASE_NOW;
		});
		given(promotionReader.findActive(PROMOTION_ID)).willAnswer(call -> {
			ticker.advance(Duration.ofMillis(100));
			return Optional.of(promotion());
		});

		readServerTime();
		ticker.advance(Duration.ofMillis(500));
		readServerTime();
		ticker.advance(Duration.ofMillis(400).minusNanos(1));
		readServerTime();
		then(promotionReader).should(times(1)).findActive(PROMOTION_ID);

		ticker.advance(Duration.ofNanos(1));
		readServerTime();
		then(promotionReader).should(times(2)).findActive(PROMOTION_ID);
	}

	@Test
	@DisplayName("DB 시각을 받은 뒤 나머지를 읽는 데 1초가 걸리면 그 내용을 다음 요청에 다시 쓰지 않는다")
	void doesNotReuseReadingThatTookSecond() {
		given(couponReader.readDatabaseNow()).willReturn(DATABASE_NOW);
		given(promotionReader.findActive(PROMOTION_ID)).willAnswer(call -> {
			ticker.advance(Duration.ofSeconds(1));
			return Optional.of(promotion());
		});

		readServerTime();
		readServerTime();

		then(promotionReader).should(times(2)).findActive(PROMOTION_ID);
	}

	@Test
	@DisplayName("같은 이벤트를 함께 조회한 요청은 처음 온 요청이 한 번 읽은 상세를 모두 받는다")
	void sharesReadingAmongConcurrentRequests() throws Exception {
		given(promotionReader.findActive(PROMOTION_ID)).willReturn(Optional.of(promotion()));

		List<Object> results = findTogether(() -> DATABASE_NOW, this::find);

		assertThat(results).hasSize(CALLERS).hasOnlyElementsOfType(PublicPromotionDetail.class);
		then(couponReader).should(times(1)).readDatabaseNow();
	}

	@Test
	@DisplayName("읽지 못하면 함께 기다리던 요청이 차례로 다시 읽지 않고 처음 읽은 요청과 같은 예외를 받으며, 다음 요청은 새로 읽는다")
	void sharesFailureAmongConcurrentRequests() throws Exception {
		RuntimeException failure = new DataAccessResourceFailureException("database down");

		List<Object> results = findTogether(() -> {
			throw failure;
		}, this::find);

		assertThat(results).hasSize(CALLERS).allSatisfy(result -> assertThat(result).isSameAs(failure));
		then(couponReader).should(times(1)).readDatabaseNow();
		assertThatThrownBy(() -> cache.find(PROMOTION_ID)).isSameAs(failure);
		then(couponReader).should(times(2)).readDatabaseNow();
	}

	@RepeatedTest(20)
	@DisplayName("함께 기다리다 실패를 받은 요청이 바로 다시 조회하면 앞의 실패를 또 받지 않고 새로 읽는다")
	void readsAgainRightAfterSharedFailure() throws Exception {
		AtomicBoolean down = new AtomicBoolean(true);
		given(promotionReader.findActive(PROMOTION_ID)).willReturn(Optional.of(promotion()));

		List<Object> results = findTogether(() -> {
			if (down.getAndSet(false)) {
				throw new DataAccessResourceFailureException("database down");
			}
			return DATABASE_NOW;
		}, () -> {
			try {
				return find();
			} catch (DataAccessResourceFailureException exception) {
				return find();
			}
		});

		assertThat(results).hasSize(CALLERS).hasOnlyElementsOfType(PublicPromotionDetail.class);
	}

	/** 처음 온 요청이 DB 시각을 읽는 동안 나머지 요청이 모두 기다리게 한 뒤 얻은, 요청마다의 상세나 예외 */
	private List<Object> findTogether(Callable<LocalDateTime> databaseTime, Supplier<PublicPromotionDetail> viewing)
		throws Exception {
		CountDownLatch reading = new CountDownLatch(1);
		CountDownLatch othersWaiting = new CountDownLatch(1);
		given(couponReader.readDatabaseNow()).willAnswer(call -> {
			reading.countDown();
			assertThat(othersWaiting.await(5, TimeUnit.SECONDS)).isTrue();
			return databaseTime.call();
		});
		Queue<Object> results = new ConcurrentLinkedQueue<>();
		Runnable request = () -> {
			try {
				results.add(viewing.get());
			} catch (RuntimeException exception) {
				results.add(exception);
			}
		};
		List<Thread> threads = Stream.generate(() -> Thread.ofPlatform().unstarted(request)).limit(CALLERS).toList();
		List<Thread> others = threads.subList(1, CALLERS);

		threads.getFirst().start();
		assertThat(reading.await(5, TimeUnit.SECONDS)).isTrue();
		others.forEach(Thread::start);
		await().atMost(Duration.ofSeconds(5)).until(() -> others.stream().map(Thread::getState)
			.allMatch(state -> state == Thread.State.WAITING || state == Thread.State.BLOCKED));
		othersWaiting.countDown();

		for (Thread thread : threads) {
			assertThat(thread.join(Duration.ofSeconds(5))).isTrue();
		}
		return List.copyOf(results);
	}

	private PublicPromotionDetail find() {
		return cache.find(PROMOTION_ID).orElseThrow();
	}

	private LocalDateTime readServerTime() {
		return find().serverTime();
	}

	private static Promotion promotion() {
		return Promotion.builder().id(PROMOTION_ID).startDate(LocalDate.of(2026, 12, 25))
			.endDate(Promotion.PERPETUAL_END_DATE).isActive(true).issueStartTime(LocalTime.of(12, 0)).build();
	}
}
