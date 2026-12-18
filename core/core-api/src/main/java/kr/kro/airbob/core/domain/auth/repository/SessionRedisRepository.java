package kr.kro.airbob.core.domain.auth.repository;

import static kr.kro.airbob.core.domain.auth.SessionLifetime.ABSOLUTE_TIMEOUT;
import static kr.kro.airbob.core.domain.auth.SessionLifetime.IDLE_TIMEOUT;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/**
 * 로그인 세션의 Redis 저장 형식
 * 세션 키(AUTH_SESSION:{세션 ID}): 회원 ID, 세대, 발급 시각, 마지막 사용 시각을 담은 해시
 * 세대 키(AUTH_SESSION_GENERATION:{회원 ID}): 회원의 지금 세대(무작위 값)
 * 세션의 세대가 세대 키와 다르거나 세대 키가 없으면 무효, 회원의 모든 세션 무효화는 세대 키 하나 삭제
 * 무효화 뒤 다시 로그인하면 새 세대가 생겨 무효화 전 세션은 되살아나지 않음
 * 저장과 확인·연장은 각각 스크립트 하나라 중간까지만 반영되는 일 없음
 * 확인 스크립트는 세션에서 읽은 회원 ID로 세대 키 이름을 만들어 단일 노드 Redis 전제(클러스터에서는 두 키의 슬롯이 다를 수 있음)
 * 키 이름이 이전 형식(SESSION:, MEMBER_SESSION_ACTIVE:, MEMBER_SESSIONS:)과 달라 이전 형식의 세션은 찾지 못해 무효
 */
@Repository
@RequiredArgsConstructor
public class SessionRedisRepository {

	private static final String SESSION = "AUTH_SESSION:";
	private static final String GENERATION = "AUTH_SESSION_GENERATION:";

	// 세대 키의 수명은 발급 때마다 절대 수명으로 늘려, 그 세대의 어느 세션보다 늦게 사라짐
	private static final DefaultRedisScript<Long> SAVE = new DefaultRedisScript<>("""
		local generation = redis.call('GET', KEYS[2])
		if not generation then
			generation = ARGV[2]
			redis.call('SET', KEYS[2], generation)
		end
		redis.call('PEXPIRE', KEYS[2], ARGV[5])
		redis.call('HSET', KEYS[1], 'member_id', ARGV[1], 'generation', generation,
			'issued_at', ARGV[3], 'last_used_at', ARGV[3])
		redis.call('PEXPIRE', KEYS[1], ARGV[4])
		return 1
		""", Long.class);

	// 무효한 세션은 지우고 nil, 유효하면 마지막 사용 시각과 만료를 늘리고 회원 ID
	// 만료는 유휴 수명과 절대 수명까지 남은 시간 중 짧은 쪽
	private static final DefaultRedisScript<Long> TOUCH = new DefaultRedisScript<>("""
		local session = redis.call('HMGET', KEYS[1], 'member_id', 'generation', 'issued_at', 'last_used_at')
		if not session[1] then
			return false
		end
		local now = tonumber(ARGV[2])
		local idle = tonumber(ARGV[3])
		local remaining = tonumber(session[3]) + tonumber(ARGV[4]) - now
		if redis.call('GET', ARGV[1] .. session[1]) ~= session[2]
			or now - tonumber(session[4]) >= idle or remaining <= 0 then
			redis.call('DEL', KEYS[1])
			return false
		end
		redis.call('HSET', KEYS[1], 'last_used_at', ARGV[2])
		redis.call('PEXPIRE', KEYS[1], math.min(idle, remaining))
		return tonumber(session[1])
		""", Long.class);

	private final StringRedisTemplate redisTemplate;
	private final Clock clock;

	/** 회원의 지금 세대로 새 세션 저장, 세대가 없으면 새 세대를 만듦 */
	public void save(String sessionId, Long memberId) {
		String now = Long.toString(clock.millis());
		redisTemplate.execute(SAVE, List.of(SESSION + sessionId, GENERATION + memberId), memberId.toString(),
			UUID.randomUUID().toString(), now, Long.toString(IDLE_TIMEOUT.toMillis()),
			Long.toString(ABSOLUTE_TIMEOUT.toMillis()));
	}

	/**
	 * 유효한 세션의 회원 ID, 확인과 함께 마지막 사용 시각 갱신
	 * 없거나 무효화되었거나 수명이 지난 세션은 비어 있음
	 */
	public Optional<Long> touch(String sessionId) {
		return Optional.ofNullable(redisTemplate.execute(TOUCH, List.of(SESSION + sessionId), GENERATION,
			Long.toString(clock.millis()), Long.toString(IDLE_TIMEOUT.toMillis()),
			Long.toString(ABSOLUTE_TIMEOUT.toMillis())));
	}

	public void delete(String sessionId) {
		redisTemplate.delete(SESSION + sessionId);
	}

	/** 회원의 모든 세션 무효화, 세대 키 삭제 */
	public void invalidateAll(Long memberId) {
		redisTemplate.delete(GENERATION + memberId);
	}
}
