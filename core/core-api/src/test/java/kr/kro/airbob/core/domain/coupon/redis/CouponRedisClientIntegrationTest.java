package kr.kro.airbob.core.domain.coupon.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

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

import io.lettuce.core.ClientOptions;
import kr.kro.airbob.testsupport.CouponRedisContainer;

/**
 * Redis를 죽이고 멈추므로 공유 컨테이너 대신 이 클래스만 쓰는 컨테이너
 */
@Tag("context")
@DisplayName("쿠폰 전용 Redis 연결")
class CouponRedisClientIntegrationTest {

	private static final String COUNTER = "counter";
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
	@DisplayName("Redis가 오류로 답하면 실행되지 않은 것으로 거절한다")
	void rejectsCommandsAnsweredWithAnError() {
		assertThatThrownBy(() -> client.execute(FAIL, List.of(COUNTER)))
			.isInstanceOf(CouponRedisRejectedException.class);
	}

	@Test
	@DisplayName("보낸 뒤 답하기 전에 Redis가 강제 종료되면 결과를 모른다고 하고, 다시 연결된 뒤 그 명령을 보내지 않는다")
	void reportsUnknownOutcomeWithoutResendingWhenKilledBeforeReply() throws InterruptedException {
		REDIS.freezeRedis();
		AtomicReference<Throwable> failure = new AtomicReference<>();
		Thread request = Thread.ofPlatform().start(() -> failure.set(catchThrowable(this::increase)));
		awaitWaiting(request);

		// 명령의 제한 시간 2초 안에 다시 살아나, 재전송한다면 이 요청이 성공으로 끝나는 시점
		REDIS.restartRedisAbruptly();
		request.join();

		assertThat(failure.get()).isInstanceOf(CouponRedisOutcomeUnknownException.class);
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
	@DisplayName("명령을 보내는 사이에 끊겨도 쌓이지 않도록 끊긴 동안의 명령을 거절하도록 설정한다")
	void neverQueuesCommandsWhileDisconnected() {
		var clientConfiguration = new CouponRedisConfiguration().lettuceClientConfiguration(REDIS.properties());

		assertThat(clientConfiguration.getClientOptions().orElseThrow().getDisconnectedBehavior())
			.isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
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
