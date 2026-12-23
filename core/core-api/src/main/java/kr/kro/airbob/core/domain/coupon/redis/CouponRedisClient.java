package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import io.lettuce.core.RedisCommandExecutionException;

/**
 * 쿠폰 전용 Redis 연결을 감싸고 실패를 "실행되지 않음"과 "모름"으로 구분
 * 분명하지 않은 실패는 모두 "모름", 거꾸로 답하면 발급되지 않았다고 들은 회원에게 쿠폰이 들어옴
 */
public final class CouponRedisClient {

	private final LettuceClientConfiguration clientConfiguration;
	private final SharedConnectionFactory connectionFactory;
	private final StringRedisTemplate redisTemplate;
	private final Duration connectTimeout;
	private final Lock firstConnection = new ReentrantLock();
	// 한 번 연결한 뒤에는 Lettuce가 같은 연결을 스스로 다시 이음
	private volatile boolean connectedOnce;
	private volatile int failedFirstConnections;

	CouponRedisClient(RedisStandaloneConfiguration server, LettuceClientConfiguration client,
		Duration connectTimeout) {
		this.clientConfiguration = client;
		this.connectTimeout = connectTimeout;
		this.connectionFactory = new SharedConnectionFactory(server, client);
		this.connectionFactory.afterPropertiesSet();
		this.redisTemplate = new StringRedisTemplate(connectionFactory);
	}

	/**
	 * @throws CouponRedisRejectedException 스크립트가 실행되지 않은 것이 분명한 실패
	 * @throws CouponRedisOutcomeUnknownException 스크립트가 실행됐는지 모르는 실패
	 */
	public <T> T execute(RedisScript<T> script, List<String> keys, String... args) {
		requireConnection();
		try {
			return redisTemplate.execute(script, keys, (Object[])args);
		} catch (RuntimeException exception) {
			if (isErrorReply(exception)) {
				throw new CouponRedisRejectedException("The coupon Redis answered with an error.", exception);
			}
			throw new CouponRedisOutcomeUnknownException(exception);
		}
	}

	// 보내기 전에 확인해, 끊겨 있던 경우와 보낸 뒤 끊긴 경우를 예외 종류나 메시지에 기대지 않고 구분
	private void requireConnection() {
		if (!connectedOnce) {
			connectFirst();
		}
		if (!connectionFactory.isSharedConnectionOpen()) {
			throw new CouponRedisRejectedException("The coupon Redis is disconnected.", null);
		}
	}

	// 한 요청만 연결을 시도하고, 나머지는 연결 제한 시간까지만 기다려 그 결과를 함께 받음
	// 답 없는 Redis에 요청마다 차례로 연결을 시도하면 뒤에 선 요청일수록 오래 기다림
	private void connectFirst() {
		int failuresBeforeWaiting = failedFirstConnections;
		if (!awaitFirstConnectionTurn()) {
			throw new CouponRedisRejectedException("The coupon Redis is not connected yet.", null);
		}
		try {
			if (failedFirstConnections != failuresBeforeWaiting) {
				throw new CouponRedisRejectedException("Another request failed to connect to the coupon Redis.", null);
			}
			connect();
		} finally {
			firstConnection.unlock();
		}
	}

	private void connect() {
		try {
			connectionFactory.isSharedConnectionOpen();
			connectedOnce = true;
		} catch (RuntimeException exception) {
			failedFirstConnections++;
			throw new CouponRedisRejectedException("Could not connect to the coupon Redis.", exception);
		}
	}

	private boolean awaitFirstConnectionTurn() {
		try {
			return firstConnection.tryLock(connectTimeout.toNanos(), TimeUnit.NANOSECONDS);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new CouponRedisRejectedException("Interrupted while connecting to the coupon Redis.", exception);
		}
	}

	private static boolean isErrorReply(Throwable exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof RedisCommandExecutionException) {
				return true;
			}
		}
		return false;
	}

	void destroy() {
		connectionFactory.destroy();
		// 따로 만들어 넘긴 자원은 Lettuce가 닫지 않음
		clientConfiguration.getClientResources()
			.ifPresent(resources -> resources.shutdown(0, 0, TimeUnit.MILLISECONDS).awaitUninterruptibly());
	}

	/**
	 * 모든 요청이 함께 쓰는 연결의 상태를 볼 수 있게 한 연결 팩토리
	 */
	private static final class SharedConnectionFactory extends LettuceConnectionFactory {

		private SharedConnectionFactory(RedisStandaloneConfiguration server, LettuceClientConfiguration client) {
			super(server, client);
		}

		// 아직 연결하지 않았으면 여기서 연결
		private boolean isSharedConnectionOpen() {
			return getSharedConnection().isOpen();
		}
	}
}
