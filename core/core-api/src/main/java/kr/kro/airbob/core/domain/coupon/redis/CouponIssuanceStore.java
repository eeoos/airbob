package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;

/**
 * 쿠폰 전용 Redis의 발급 정보를 스크립트 하나로 판정하고 기록
 */
@Component
public class CouponIssuanceStore {

	/** 시각을 읽는 조각, 시험에서는 고정 시각으로 교체 */
	private static final String READ_REDIS_TIME = """
		local time = redis.call('TIME')
		local now = tonumber(time[1]) * 1000000 + tonumber(time[2])
		""";

	/**
	 * 판정 순서가 곧 응답의 우선순위
	 * 머리줄이 있으면 메모리가 찼을 때 일부만 쓰지 않고 시작 전에 거절됨
	 */
	private static final String SCRIPT_HEADER = "#!lua\n";
	private static final String ISSUE = """
		local ready, campaign, members, returned = KEYS[1], KEYS[2], KEYS[3], KEYS[4]
		local pending, publish_due = KEYS[5], KEYS[6]
		local coupon_id, member_id = ARGV[1], ARGV[2]

		if redis.call('EXISTS', ready) == 0 then
			return {'NOT_READY', now}
		end
		local fields = redis.call('HMGET', campaign, 'start', 'end', 'total', 'last', 'closed')
		if not fields[1] then
			return {'DATABASE_REQUIRED', now}
		end
		local starts_at, ends_at = tonumber(fields[1]), tonumber(fields[2])
		local total, last, closed = tonumber(fields[3]), tonumber(fields[4]), fields[5]
		if closed and now < starts_at then
			return {'DATABASE_REQUIRED', now}
		end
		if now >= ends_at then
			return {'ENDED', now}
		end
		if now < starts_at then
			return {'NOT_STARTED', now}
		end
		if redis.call('HEXISTS', members, member_id) == 1 then
			return {'ALREADY_ISSUED', now}
		end
		local number = redis.call('ZRANGE', returned, 0, 0)[1]
		if not number and last >= total then
			return {'SOLD_OUT', now}
		end
		if closed then
			return {'CLOSED', now}
		end
		local oldest = redis.call('ZRANGE', pending, 0, 0, 'WITHSCORES')
		if oldest[2] and now - tonumber(oldest[2]) > 30000000 then
			return {'SAVE_DELAYED', now}
		end

		if number then
			redis.call('ZREM', returned, number)
		else
			number = redis.call('HINCRBY', campaign, 'last', 1)
		end
		local issued_at = string.format('%.0f', now)
		local issue_id = coupon_id .. ':' .. member_id .. ':' .. number .. ':' .. issued_at
		redis.call('HSET', members, member_id, number .. ':' .. issued_at .. ':U')
		redis.call('ZADD', pending, issued_at, issue_id)
		redis.call('ZADD', publish_due, string.format('%.0f', now + 15000000), issue_id)
		redis.call('HINCRBY', campaign, 'unsaved', 1)
		return {'CONFIRMED', now, tonumber(number)}
		""";

	private final CouponRedisClient client;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> issueScript;

	@Autowired
	public CouponIssuanceStore(CouponRedisClient client) {
		this(client, READ_REDIS_TIME);
	}

	CouponIssuanceStore(CouponRedisClient client, String readTime) {
		this.client = client;
		this.issueScript = new DefaultRedisScript<>(SCRIPT_HEADER + readTime + ISSUE, List.class);
	}

	/**
	 * @throws CouponRedisRejectedException 발급되지 않은 것이 분명한 실패
	 * @throws CouponRedisOutcomeUnknownException 발급됐는지 모르는 실패
	 */
	public CouponIssueJudgment issue(long couponId, long memberId) {
		List<?> reply = client.execute(issueScript,
			List.of(CouponRedisKeys.READY, CouponRedisKeys.campaign(couponId), CouponRedisKeys.members(couponId),
				CouponRedisKeys.returned(couponId), CouponRedisKeys.PENDING, CouponRedisKeys.PUBLISH_DUE),
			Long.toString(couponId), Long.toString(memberId));
		Result result = Result.valueOf((String)reply.get(0));
		Instant judgedAt = Instant.EPOCH.plus((Long)reply.get(1), ChronoUnit.MICROS);
		Optional<CouponIssueId> issueId = result == Result.CONFIRMED
			? Optional.of(new CouponIssueId(couponId, memberId, Math.toIntExact((Long)reply.get(2)), judgedAt))
			: Optional.empty();
		return new CouponIssueJudgment(result, judgedAt, issueId);
	}
}
