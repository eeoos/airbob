package kr.kro.airbob.core.domain.coupon.redis;

import java.util.List;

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

	private final SharedConnectionFactory connectionFactory;
	private final StringRedisTemplate redisTemplate;

	CouponRedisClient(RedisStandaloneConfiguration server, LettuceClientConfiguration client) {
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
		boolean connected;
		try {
			connected = connectionFactory.isSharedConnectionOpen();
		} catch (RuntimeException exception) {
			throw new CouponRedisRejectedException("Could not connect to the coupon Redis.", exception);
		}
		if (!connected) {
			throw new CouponRedisRejectedException("The coupon Redis is disconnected.", null);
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
