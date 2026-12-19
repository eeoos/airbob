package kr.kro.airbob.core.domain.recentlyviewed;

import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.List;

import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/** 최근 본 숙소 기록 쓰기 구현 컴포넌트, 회원별 최대 100개를 마지막 기록 뒤 7일 동안 보관 */
@Component
@RequiredArgsConstructor
public class RecentlyViewedWriter {

	private static final int MAX_COUNT = 100;
	private static final long TTL_DAYS = 7;
	private static final DefaultRedisScript<Long> ADD_HISTORY = new DefaultRedisScript<>("""
		redis.call('ZADD', KEYS[1], 'GT', ARGV[2], ARGV[1])
		local size = redis.call('ZCARD', KEYS[1])
		local maxCount = tonumber(ARGV[3])
		if size > maxCount then
			redis.call('ZREMRANGEBYRANK', KEYS[1], 0, size - maxCount - 1)
		end
		redis.call('EXPIRE', KEYS[1], ARGV[4])
		return 1
		""", Long.class);

	private final RedisTemplate<String, String> redisTemplate;
	private final Clock clock;

	public void add(Long accommodationId, Long memberId) {
		long timestamp = clock.millis();
		// 기록·개수 제한·만료 갱신을 한 스크립트로 실행해 사이에 끼어든 요청의 과도한 삭제 방지
		// GT로 이미 있는 기록은 더 늦은 시각일 때만 갱신, 늦게 도착한 이른 시각의 되돌림 방지
		redisTemplate.execute(ADD_HISTORY, List.of(RecentlyViewedKeys.of(memberId)),
			RecentlyViewedKeys.toMember(accommodationId),
			Long.toString(timestamp), Integer.toString(MAX_COUNT),
			Long.toString(Duration.ofDays(TTL_DAYS).toSeconds()));
	}

	public void remove(Long accommodationId, Long memberId) {
		redisTemplate.opsForZSet().remove(RecentlyViewedKeys.of(memberId),
			RecentlyViewedKeys.toMember(accommodationId));
	}

	public void removeAll(Collection<Long> accommodationIds, Long memberId) {
		Object[] members = accommodationIds.stream().map(RecentlyViewedKeys::toMember).toArray();
		redisTemplate.opsForZSet().remove(RecentlyViewedKeys.of(memberId), members);
	}
}
