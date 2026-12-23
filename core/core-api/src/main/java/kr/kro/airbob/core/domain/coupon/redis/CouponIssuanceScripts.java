package kr.kro.airbob.core.domain.coupon.redis;

/**
 * 쿠폰 전용 Redis에서 실행하는 스크립트
 * 머리줄(#!lua)은 메모리가 찼을 때의 동작을 정함
 * 기본값은 실행 전 거절이라 일부만 쓰이지 않고, allow-oom과 no-writes는 메모리가 차도 실행
 * 발급 뒤 스크립트까지 거절하면 저장 대기가 줄지 않아, 메모리가 비어도 발급이 멈춘 채 남음
 */
final class CouponIssuanceScripts {

	/** 시각을 읽는 조각, 시험에서는 고정 시각으로 교체 */
	static final String READ_REDIS_TIME = """
		local time = redis.call('TIME')
		local now = tonumber(time[1]) * 1000000 + tonumber(time[2])
		""";

	/** 여러 발급의 회원 기록을 저장됨으로 바꾸고 저장 대기에서 제거, 식별자가 다른 기록은 유지 */
	static final String MARK_SAVED = """
		#!lua flags=allow-oom
		local pending, publish_due = KEYS[1], KEYS[2]
		for index, issue_id in ipairs(ARGV) do
			local campaign, members = KEYS[index * 2 + 1], KEYS[index * 2 + 2]
			local member_id, record = string.match(issue_id, '^%d+:(%d+):(%d+:%d+)$')
			if redis.call('HGET', members, member_id) == record .. ':U' then
				redis.call('HSET', members, member_id, record .. ':S')
				if redis.call('EXISTS', campaign) == 1 then
					redis.call('HINCRBY', campaign, 'unsaved', -1)
				end
			end
			redis.call('ZREM', pending, issue_id)
			redis.call('ZREM', publish_due, issue_id)
		end
		""";

	/** 발행 시각이 된 발급을 오래된 순서로 조회 */
	private static final String READ_PUBLISH_DUE = """
		return redis.call('ZRANGE', KEYS[1], '-inf', string.format('%.0f', now), 'BYSCORE', 'LIMIT', 0, ARGV[1])
		""";

	/** 지금부터 5분 뒤로 연기, 그사이 저장돼 지워진 발급은 다시 넣지 않음(XX) */
	private static final String POSTPONE_PUBLISH = """
		local publish_at = string.format('%.0f', now + 300000000)
		for _, issue_id in ipairs(ARGV) do
			redis.call('ZADD', KEYS[1], 'XX', publish_at, issue_id)
		end
		""";

	/** 저장 대기에서만 제거, 회원 기록과 번호는 계속 쓰인 것으로 유지 */
	static final String QUARANTINE = """
		#!lua flags=allow-oom
		redis.call('ZREM', KEYS[1], ARGV[1])
		redis.call('ZREM', KEYS[2], ARGV[1])
		""";

	/** 식별자가 같고 저장되지 않은 회원 기록만 지워, 두 번 실행해도 번호는 한 번만 반환 */
	static final String CANCEL = """
		#!lua flags=allow-oom
		local campaign, members, returned = KEYS[1], KEYS[2], KEYS[3]
		local pending, publish_due = KEYS[4], KEYS[5]
		local issue_id, number_reusable = ARGV[1], ARGV[2] == 'true'
		local member_id, number, issued_at = string.match(issue_id, '^%d+:(%d+):(%d+):(%d+)$')
		if redis.call('HGET', members, member_id) == number .. ':' .. issued_at .. ':U' then
			redis.call('HDEL', members, member_id)
			local total = redis.call('HGET', campaign, 'total')
			if total then
				redis.call('HINCRBY', campaign, 'unsaved', -1)
				if number_reusable and tonumber(number) <= tonumber(total) then
					redis.call('ZADD', returned, number, number)
				end
			end
		end
		redis.call('ZREM', pending, issue_id)
		redis.call('ZREM', publish_due, issue_id)
		""";

	static final String FIND = """
		#!lua flags=no-writes
		if redis.call('EXISTS', KEYS[1]) == 0 then
			return 'NOT_READY'
		end
		if redis.call('EXISTS', KEYS[2]) == 0 then
			return 'DATABASE_REQUIRED'
		end
		local record = redis.call('HGET', KEYS[3], ARGV[1])
		if not record then
			return redis.call('HEXISTS', KEYS[2], 'closed') == 1 and 'NOT_ISSUED_WHILE_CLOSED' or 'NOT_ISSUED'
		end
		return string.sub(record, -1) == 'S' and 'SAVED' or 'SAVING'
		""";

	/**
	 * 새 발급을 막고 시작 여부와 발급 유무를 함께 반환
	 * 발급 정보가 없으면 시작 전에만 닫힌 채 생성, 시작된 뒤에 빈 정보를 만들면 이미 준 번호를 다시 줌
	 */
	private static final String CLOSE = """
		local campaign, members, closed = KEYS[1], KEYS[2], KEYS[3]
		local coupon_id, total, starts_at, ends_at = ARGV[1], ARGV[2], ARGV[3], ARGV[4]
		local started = now >= tonumber(starts_at)
		if redis.call('EXISTS', campaign) == 0 then
			if started then
				return {1, 0}
			end
			redis.call('HSET', campaign, 'total', total, 'start', starts_at, 'end', ends_at, 'last', 0, 'unsaved', 0)
		end
		redis.call('HSET', campaign, 'closed', 1)
		redis.call('SADD', closed, coupon_id)
		return {started and 1 or 0, redis.call('EXISTS', members)}
		""";

	/** 설정을 바꾸고 열기, 닫은 뒤 발급 정보가 사라졌으면 재건할 때까지 만들지 않음 */
	static final String OPEN = """
		#!lua
		local campaign, closed, ends = KEYS[1], KEYS[2], KEYS[3]
		local coupon_id, total, starts_at, ends_at = ARGV[1], ARGV[2], ARGV[3], ARGV[4]
		if redis.call('EXISTS', campaign) == 1 then
			redis.call('HSET', campaign, 'total', total, 'start', starts_at, 'end', ends_at)
			redis.call('HDEL', campaign, 'closed')
			redis.call('ZADD', ends, ends_at, coupon_id)
		end
		redis.call('SREM', closed, coupon_id)
		""";

	/** 캠페인의 모든 키와 목록 항목 제거 */
	static final String REMOVE = """
		#!lua flags=allow-oom
		redis.call('UNLINK', KEYS[1], KEYS[2], KEYS[3])
		redis.call('SREM', KEYS[4], ARGV[1])
		redis.call('ZREM', KEYS[5], ARGV[1])
		""";

	static final String READ_CLOSED = """
		#!lua flags=no-writes
		return redis.call('SMEMBERS', KEYS[1])
		""";

	/** 판정 순서가 곧 응답의 우선순위 */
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

	private CouponIssuanceScripts() {}

	static String createIssueScript(String readTime) {
		return "#!lua\n" + readTime + ISSUE;
	}

	static String createCloseScript(String readTime) {
		return "#!lua\n" + readTime + CLOSE;
	}

	static String createReadPublishDueScript(String readTime) {
		return "#!lua flags=no-writes\n" + readTime + READ_PUBLISH_DUE;
	}

	static String createPostponePublishScript(String readTime) {
		return "#!lua flags=allow-oom\n" + readTime + POSTPONE_PUBLISH;
	}
}
