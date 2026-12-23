package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import kr.kro.airbob.testsupport.CouponRedisContainer;

/**
 * 쿠폰 전용 Redis에 발급 정보를 직접 넣고 읽는 테스트 도구
 * 시험 대상 클라이언트와 다른 연결 사용
 */
@Tag("context")
final class CouponRedisFixture implements AutoCloseable {

	private final LettuceConnectionFactory connectionFactory;
	private final StringRedisTemplate redis;

	CouponRedisFixture(CouponRedisContainer container) {
		connectionFactory = new LettuceConnectionFactory(
			new RedisStandaloneConfiguration(container.properties().host(), container.properties().port()),
			LettuceClientConfiguration.builder().shutdownQuietPeriod(Duration.ZERO).build());
		connectionFactory.afterPropertiesSet();
		redis = new StringRedisTemplate(connectionFactory);
	}

	void clear() {
		redis.execute((RedisCallback<Void>)connection -> {
			connection.serverCommands().flushAll();
			return null;
		});
	}

	void markReady() {
		redis.opsForValue().set("ready", "1");
	}

	void deleteReady() {
		redis.delete("ready");
	}

	void createCampaign(long couponId, int total, Instant start, Instant end) {
		redis.opsForHash().putAll("campaign:" + couponId, new HashMap<>(Map.of(
			"total", String.valueOf(total), "start", micros(start), "end", micros(end), "last", "0", "unsaved", "0")));
	}

	void deleteCampaign(long couponId) {
		redis.delete("campaign:" + couponId);
	}

	void changeCampaign(long couponId, String field, String value) {
		redis.opsForHash().put("campaign:" + couponId, field, value);
	}

	void addMember(long couponId, long memberId, String record) {
		redis.opsForHash().put("campaign:" + couponId + ":members", String.valueOf(memberId), record);
	}

	void addReturned(long couponId, int... numbers) {
		for (int number : numbers) {
			redis.opsForZSet().add("campaign:" + couponId + ":returned", String.valueOf(number), number);
		}
	}

	void addPending(String issueId, Instant waitingSince) {
		redis.opsForZSet().add("pending", issueId, Double.parseDouble(micros(waitingSince)));
	}

	/**
	 * 모든 키의 내용, 거절된 요청이 아무것도 바꾸지 않았는지 비교하는 데도 사용
	 */
	Map<String, Object> contents() {
		Map<String, Object> contents = new TreeMap<>();
		for (String key : redis.keys("*")) {
			contents.put(key, switch (redis.type(key)) {
				case STRING -> redis.opsForValue().get(key);
				case HASH -> new TreeMap<>(redis.<String, String>opsForHash().entries(key));
				case ZSET -> scores(key);
				default -> throw new IllegalStateException("Unexpected key type: " + key);
			});
		}
		return contents;
	}

	Map<String, String> campaign(long couponId) {
		return redis.<String, String>opsForHash().entries("campaign:" + couponId);
	}

	Set<String> returned(long couponId) {
		return redis.opsForZSet().range("campaign:" + couponId + ":returned", 0, -1);
	}

	Set<String> waiting(String key) {
		return redis.opsForZSet().range(key, 0, -1);
	}

	List<String> members(long couponId) {
		return redis.<String, String>opsForHash().values("campaign:" + couponId + ":members");
	}

	Instant time() {
		Long micros = redis.execute((RedisCallback<Long>)connection -> connection
			.serverCommands().time(TimeUnit.MICROSECONDS));
		return Instant.EPOCH.plus(micros, ChronoUnit.MICROS);
	}

	private Map<String, String> scores(String key) {
		Map<String, String> scores = new TreeMap<>();
		redis.opsForZSet().rangeWithScores(key, 0, -1)
			.forEach(entry -> scores.put(entry.getValue(), String.format("%.0f", entry.getScore())));
		return scores;
	}

	static String micros(Instant instant) {
		return String.valueOf(ChronoUnit.MICROS.between(Instant.EPOCH, instant));
	}

	@Override
	public void close() {
		connectionFactory.destroy();
	}
}
