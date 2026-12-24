package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.testsupport.CouponRedisContainer;

/**
 * 쿠폰 전용 Redis에 발급 정보를 직접 넣고 읽는 테스트 도구
 * 시험 대상 클라이언트와 다른 연결 사용
 */
@Tag("context")
public final class CouponRedisFixture implements AutoCloseable {

	private final LettuceConnectionFactory connectionFactory;
	private final StringRedisTemplate redis;
	private final CouponRedisContainer container;
	private final List<CouponRedisClient> openedClients = new ArrayList<>();

	public CouponRedisFixture(CouponRedisContainer container) {
		this.container = container;
		connectionFactory = new LettuceConnectionFactory(
			new RedisStandaloneConfiguration(container.properties().host(), container.properties().port()),
			LettuceClientConfiguration.builder().shutdownQuietPeriod(Duration.ZERO).build());
		connectionFactory.afterPropertiesSet();
		redis = new StringRedisTemplate(connectionFactory);
	}

	/**
	 * 앱과 같은 구성의 발급 저장소, 스프링 컨텍스트 없는 테스트용이며 이 도구를 닫을 때 함께 닫음
	 */
	public CouponIssuanceStore openStore() {
		CouponRedisClient client = new CouponRedisConfiguration().couponRedisClient(container.properties());
		openedClients.add(client);
		return new CouponIssuanceStore(client);
	}

	public void clear() {
		redis.execute((RedisCallback<Void>)connection -> {
			connection.serverCommands().flushAll();
			return null;
		});
	}

	public void markReady() {
		redis.opsForValue().set("ready", "1");
	}

	public void deleteReady() {
		redis.delete("ready");
	}

	public void createCampaign(long couponId, int total, Instant start, Instant end) {
		redis.opsForHash().putAll("campaign:" + couponId, new HashMap<>(Map.of(
			"total", String.valueOf(total), "start", micros(start), "end", micros(end), "last", "0", "unsaved", "0")));
	}

	public void deleteCampaign(long couponId) {
		redis.delete("campaign:" + couponId);
	}

	/** 관리자가 설정을 바꾸는 중인 상태 */
	public void closeCampaign(long couponId) {
		changeCampaign(couponId, "closed", "1");
		redis.opsForSet().add("closed", String.valueOf(couponId));
	}

	void changeCampaign(long couponId, String field, String value) {
		redis.opsForHash().put("campaign:" + couponId, field, value);
	}

	public void changeTotal(long couponId, int total) {
		changeCampaign(couponId, "total", String.valueOf(total));
	}

	public void changeStart(long couponId, Instant start) {
		changeCampaign(couponId, "start", micros(start));
	}

	public void changeEnd(long couponId, Instant end) {
		changeCampaign(couponId, "end", micros(end));
	}

	/** 발급 판정을 거치지 않은 저장 대기 발급 */
	public void addIssue(CouponIssueId issueId) {
		addPending(issueId.toValue(), issueId.issuedAt());
		addMember(issueId.couponId(), issueId.memberId(),
			issueId.issueNumber() + ":" + micros(issueId.issuedAt()) + ":U");
		redis.opsForHash().increment("campaign:" + issueId.couponId(), "unsaved", 1);
	}

	/** 같은 회원의 확정된 발급을 다른 확정 시각의 발급으로 바꿈 */
	public void replaceIssue(CouponIssueId confirmed, CouponIssueId replacement) {
		redis.opsForZSet().remove("pending", confirmed.toValue());
		redis.opsForZSet().remove("publish-due", confirmed.toValue());
		redis.opsForHash().increment("campaign:" + confirmed.couponId(), "unsaved", -1);
		addIssue(replacement);
	}

	void addMember(long couponId, long memberId, String record) {
		redis.opsForHash().put("campaign:" + couponId + ":members", String.valueOf(memberId), record);
	}

	void addReturned(long couponId, int... numbers) {
		for (int number : numbers) {
			redis.opsForZSet().add("campaign:" + couponId + ":returned", String.valueOf(number), number);
		}
	}

	/** 저장을 기다리기 시작한 시각, 이미 기다리는 발급이면 그 시각을 바꿈 */
	public void addPending(String issueId, Instant waitingSince) {
		redis.opsForZSet().add("pending", issueId, Double.parseDouble(micros(waitingSince)));
	}

	public Instant waitingSince(String issueId) {
		return Instant.EPOCH.plus(redis.opsForZSet().score("pending", issueId).longValue(), ChronoUnit.MICROS);
	}

	public void changePublishDue(String issueId, Instant publishAt) {
		redis.opsForZSet().add("publish-due", issueId, Double.parseDouble(micros(publishAt)));
	}

	public Instant publishDue(String issueId) {
		return Instant.EPOCH.plus(redis.opsForZSet().score("publish-due", issueId).longValue(), ChronoUnit.MICROS);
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
				case SET -> redis.opsForSet().members(key);
				case ZSET -> scores(key);
				default -> throw new IllegalStateException("Unexpected key type: " + key);
			});
		}
		return contents;
	}

	public Map<String, String> campaign(long couponId) {
		return redis.<String, String>opsForHash().entries("campaign:" + couponId);
	}

	public Set<String> returned(long couponId) {
		return redis.opsForZSet().range("campaign:" + couponId + ":returned", 0, -1);
	}

	public Set<String> waiting(String key) {
		return redis.opsForZSet().range(key, 0, -1);
	}

	/** 기록된 멈춘 원인 */
	public Map<String, String> stops() {
		return redis.<String, String>opsForHash().entries("stops");
	}

	/** 멈춘 원인의 시작 시각만 바꿈 */
	public void changeStopStart(String cause, Instant startedAt) {
		String stop = redis.<String, String>opsForHash().get("stops", cause);
		redis.opsForHash().put("stops", cause, micros(startedAt) + stop.substring(stop.indexOf(':')));
	}

	public Map<String, String> ends() {
		return scores("ends");
	}

	public long memberCount(long couponId) {
		return redis.opsForHash().size("campaign:" + couponId + ":members");
	}

	List<String> members(long couponId) {
		return redis.<String, String>opsForHash().values("campaign:" + couponId + ":members");
	}

	/** FixedCouponRedisTimeConfiguration을 쓰는 테스트의 Redis 시각 고정, clear하면 다시 실제 시각 */
	public void fixTime(Instant instant) {
		redis.opsForValue().set(FixedCouponRedisTimeConfiguration.FIXED_TIME_KEY, micros(instant));
	}

	/** 고정한 시각과 무관한 실제 Redis 시각 */
	public Instant time() {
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

	public static String micros(Instant instant) {
		return String.valueOf(ChronoUnit.MICROS.between(Instant.EPOCH, instant));
	}

	@Override
	public void close() {
		openedClients.forEach(CouponRedisClient::destroy);
		connectionFactory.destroy();
	}
}
