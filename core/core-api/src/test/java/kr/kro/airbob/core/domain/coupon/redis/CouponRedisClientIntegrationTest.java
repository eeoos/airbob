package kr.kro.airbob.core.domain.coupon.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import kr.kro.airbob.testsupport.CouponRedisContainer;

/**
 * Redis를 죽이고 멈추므로 공유 컨테이너 대신 이 클래스만 쓰는 컨테이너
 */
@Tag("context")
@DisplayName("쿠폰 전용 Redis 연결")
class CouponRedisClientIntegrationTest {

	private static final String COUNTER = "counter";
	private static final int CONCURRENT_REQUESTS = 6;
	private static final DefaultRedisScript<Long> INCREASE = new DefaultRedisScript<>(
		"return redis.call('INCR', KEYS[1])", Long.class);
	private static final DefaultRedisScript<Long> FAIL = new DefaultRedisScript<>(
		"return redis.error_reply('ERR refused by the test')", Long.class);

	private static final DefaultRedisScript<Long> PING = new DefaultRedisScript<>("return 1", Long.class);

	private static final CouponRedisContainer REDIS = new CouponRedisContainer();

	private CouponRedisClient client;

	@BeforeAll
	static void startContainer() {
		REDIS.start();
	}

	@AfterAll
	static void stopContainer() {
		REDIS.stop();
	}

	@BeforeEach
	void connect() {
		REDIS.redisCli("DEL", COUNTER);
		client = new CouponRedisConfiguration().couponRedisClient(REDIS.properties());
		// 스크립트를 미리 올리고 연결을 열어 둠
		assertThat(increase()).isEqualTo(1);
		REDIS.redisCli("DEL", COUNTER);
	}

	@AfterEach
	void disconnect() {
		client.destroy();
	}

	@Test
	@DisplayName("Redis가 없어도 앱은 뜨고, 명령은 실행되지 않은 것으로 거절한다")
	void startsWithoutRedisAndRejectsCommands() {
		new ApplicationContextRunner()
			.withUserConfiguration(CouponRedisConfiguration.class, PropertiesConfiguration.class)
			.withPropertyValues("coupon.redis.host=127.0.0.1", "coupon.redis.port=1",
				"coupon.redis.connect-timeout=1s", "coupon.redis.command-timeout=2s")
			.run(context -> {
				assertThat(context).hasNotFailed();
				CouponRedisClient disconnected = context.getBean(CouponRedisClient.class);
				assertThatThrownBy(() -> disconnected.execute(INCREASE, List.of(COUNTER)))
					.isInstanceOf(CouponRedisRejectedException.class);
			});
	}

	@Test
	@DisplayName("연결이 끊긴 동안의 명령은 쌓지 않고 바로 거절하고, 다시 연결된 뒤에도 실행하지 않는다")
	void rejectsCommandsWhileDisconnected() {
		REDIS.killRedis();
		try {
			awaitDisconnected();
			long startedAt = System.nanoTime();

			assertThatThrownBy(this::increase).isInstanceOf(CouponRedisRejectedException.class);

			assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(1));
		} finally {
			REDIS.startRedis();
		}
		awaitReconnected();
		assertThat(REDIS.redisCli("EXISTS", COUNTER)).isEqualTo("0");
		assertThat(increase()).isEqualTo(1);
	}

	@Test
	@DisplayName("Redis가 오래 멈췄다 살아나도 재연결 간격이 1초를 넘지 않아 곧 다시 실행한다")
	void reconnectsSoonAfterLongOutage() {
		REDIS.killRedis();
		try {
			// Lettuce 기본 간격이면 끊긴 뒤 약 5초와 9초에 시도해(실측), 지금 살아나도 3초 넘게 끊겨 있을 시점
			Awaitility.await().pollDelay(Duration.ofMillis(5_500)).until(() -> true);
		} finally {
			REDIS.startRedis();
		}

		Awaitility.await().atMost(Duration.ofMillis(2_500)).pollInterval(Duration.ofMillis(20))
			.until(this::answersPing);
	}

	@Test
	@DisplayName("Redis가 오류로 답하면 실행되지 않은 것으로 거절한다")
	void rejectsCommandsAnsweredWithAnError() {
		assertThatThrownBy(() -> client.execute(FAIL, List.of(COUNTER)))
			.isInstanceOf(CouponRedisRejectedException.class);
	}

	@Test
	@DisplayName("보낸 뒤 답하기 전에 Redis가 강제 종료되면 바로 결과를 모른다고 하고, 다시 연결된 뒤 그 명령을 보내지 않는다")
	void reportsUnknownOutcomeWithoutResendingWhenKilledBeforeReply() throws InterruptedException {
		REDIS.freezeRedis();
		AtomicReference<Throwable> failure = new AtomicReference<>();
		Thread request = Thread.ofPlatform().start(() -> failure.set(catchThrowable(this::increase)));
		awaitWaiting(request);

		REDIS.killRedis();
		try {
			// 제한 시간 2초를 기다리지 않고 끝나야 다시 연결될 때 보낼 명령이 남지 않음
			assertThat(request.join(Duration.ofSeconds(1))).isTrue();
			assertThat(failure.get()).isInstanceOf(CouponRedisOutcomeUnknownException.class);
		} finally {
			REDIS.startRedis();
		}
		awaitReconnected();
		assertThat(REDIS.redisCli("EXISTS", COUNTER)).isEqualTo("0");
	}

	@Test
	@DisplayName("2초 안에 답이 없으면 결과를 모른다고 하고, 그 명령은 뒤늦게 실행될 수 있다")
	void reportsUnknownOutcomeAfterTimeout() {
		REDIS.freezeRedis();
		try {
			long startedAt = System.nanoTime();

			assertThatThrownBy(this::increase).isInstanceOf(CouponRedisOutcomeUnknownException.class);

			assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
				.isBetween(Duration.ofMillis(1_900), Duration.ofSeconds(3));
		} finally {
			REDIS.resumeRedis();
		}
		Awaitility.await().atMost(Duration.ofSeconds(5))
			.untilAsserted(() -> assertThat(REDIS.redisCli("GET", COUNTER)).isEqualTo("1"));
	}

	@Test
	@DisplayName("처음 연결할 때 Redis가 답하지 않으면, 몰린 요청이 차례로 연결을 시도하지 않고 함께 거절된다")
	void doesNotQueueRequestsBehindTheFirstConnection() throws Exception {
		CouponRedisClient unconnected = new CouponRedisConfiguration().couponRedisClient(REDIS.properties());
		REDIS.freezeRedis();
		try {
			long startedAt = System.nanoTime();

			assertThat(requestTogether(unconnected)).hasSize(CONCURRENT_REQUESTS)
				.allSatisfy(failure -> assertThat(failure).isInstanceOf(CouponRedisRejectedException.class));

			// 연결을 시도한 한 요청이 2초 만에 실패할 때까지
			assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(3));
		} finally {
			REDIS.resumeRedis();
			unconnected.destroy();
		}
	}

	@Test
	@DisplayName("몰린 요청은 첫 연결의 실패를 함께 받아 다시 시도하지 않고, 그 뒤에 온 요청은 새로 시도한다")
	void sharesTheFailureOfTheFirstConnection() throws Exception {
		AtomicInteger attempts = new AtomicInteger();
		CountDownLatch refusal = new CountDownLatch(1);
		// 기다리던 요청이 시간 초과로 끝나지 않도록 넉넉한 제한 시간
		Duration timeout = Duration.ofSeconds(10);
		try (ServerSocket server = new ServerSocket(0)) {
			Thread.ofPlatform().daemon().start(() -> refuseConnections(server, attempts, refusal));
			CouponRedisClient unconnected = new CouponRedisConfiguration().couponRedisClient(
				new CouponRedisProperties("localhost", server.getLocalPort(), timeout, timeout));
			try {
				List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
				List<Thread> requests = IntStream.range(0, CONCURRENT_REQUESTS).mapToObj(index -> Thread.ofPlatform()
					.start(() -> failures.add(catchThrowable(() -> unconnected.execute(INCREASE, List.of(COUNTER))))))
					.toList();
				// 한 요청은 연결의 결과를, 나머지는 그 요청이 끝나기를 기다리는 상태
				Awaitility.await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(5))
					.until(() -> attempts.get() == 1
						&& requests.stream().allMatch(CouponRedisClientIntegrationTest::isWaiting));
				refusal.countDown();
				for (Thread request : requests) {
					request.join();
				}

				assertThat(failures).hasSize(CONCURRENT_REQUESTS)
					.allSatisfy(failure -> assertThat(failure).isInstanceOf(CouponRedisRejectedException.class));
				assertThat(failures).extracting(Throwable::getMessage)
					.filteredOn("Another request failed to connect to the coupon Redis."::equals)
					.hasSize(CONCURRENT_REQUESTS - 1);
				assertThat(attempts).hasValue(1);

				assertThatThrownBy(() -> unconnected.execute(INCREASE, List.of(COUNTER)))
					.isInstanceOf(CouponRedisRejectedException.class);
				assertThat(attempts).hasValue(2);
			} finally {
				refusal.countDown();
				unconnected.destroy();
			}
		}
	}

	// 신호를 받을 때까지 답하지 않다가 끊고, 그 뒤의 연결은 바로 끊음
	private static void refuseConnections(ServerSocket server, AtomicInteger attempts, CountDownLatch refusal) {
		while (!server.isClosed()) {
			try (Socket connection = server.accept()) {
				attempts.incrementAndGet();
				refusal.await();
			} catch (IOException | InterruptedException exception) {
				// 테스트가 끝나 서버를 닫으면 accept가 실패
				return;
			}
		}
	}

	private static boolean isWaiting(Thread request) {
		return request.getState() == Thread.State.WAITING || request.getState() == Thread.State.TIMED_WAITING;
	}

	@Test
	@DisplayName("처음 연결하는 동안 몰린 요청은 연결을 기다렸다가 모두 실행한다")
	void waitsForTheFirstConnection() throws Exception {
		CouponRedisClient unconnected = new CouponRedisConfiguration().couponRedisClient(REDIS.properties());
		try {
			assertThat(requestTogether(unconnected)).hasSize(CONCURRENT_REQUESTS).containsOnlyNulls();
			assertThat(REDIS.redisCli("GET", COUNTER)).isEqualTo(String.valueOf(CONCURRENT_REQUESTS));
		} finally {
			unconnected.destroy();
		}
	}

	// 요청마다 실패 원인, 성공했으면 null
	private List<Throwable> requestTogether(CouponRedisClient target) throws Exception {
		CyclicBarrier start = new CyclicBarrier(CONCURRENT_REQUESTS);
		Callable<Throwable> request = () -> {
			start.await();
			return catchThrowable(() -> target.execute(INCREASE, List.of(COUNTER)));
		};
		List<Throwable> failures = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(CONCURRENT_REQUESTS)) {
			for (Future<Throwable> future : executor.invokeAll(Collections.nCopies(CONCURRENT_REQUESTS, request))) {
				failures.add(future.get());
			}
		}
		return failures;
	}

	private Long increase() {
		return client.execute(INCREASE, List.of(COUNTER));
	}

	private void awaitWaiting(Thread request) {
		Awaitility.await().atMost(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(5))
			.until(() -> request.getState() == Thread.State.TIMED_WAITING);
	}

	private void awaitDisconnected() {
		Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !answersPing());
	}

	private void awaitReconnected() {
		Awaitility.await().atMost(Duration.ofSeconds(10)).until(this::answersPing);
	}

	private boolean answersPing() {
		try {
			return client.execute(PING, List.of()) != null;
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException exception) {
			return false;
		}
	}

	// 실행 클래스의 @ConfigurationPropertiesScan 대신 프로퍼티 등록
	@TestConfiguration(proxyBeanMethods = false)
	@EnableConfigurationProperties(CouponRedisProperties.class)
	static class PropertiesConfiguration {}
}
