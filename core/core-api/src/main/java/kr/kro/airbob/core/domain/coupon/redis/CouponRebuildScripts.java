package kr.kro.airbob.core.domain.coupon.redis;

/**
 * 잃은 발급 기록을 되살리는 스크립트
 * 머리줄이 기본값이면 메모리가 찼을 때 실행 전에 거절되어, 일부만 올린 채 열리지 않음
 */
final class CouponRebuildScripts {

	static final String IS_READY = """
		#!lua flags=no-writes
		return redis.call('EXISTS', KEYS[1])
		""";

	static final String FIND_MISSING = """
		#!lua flags=no-writes
		local missing = {}
		for index, coupon_id in ipairs(ARGV) do
			if redis.call('EXISTS', KEYS[index]) == 0 then
				table.insert(missing, coupon_id)
			end
		end
		return missing
		""";

	/** 저장 대기는 모든 캠페인이 함께 쓰므로 식별자의 캠페인으로 구분 */
	static final String HAS_PENDING = """
		#!lua flags=no-writes
		local targets = {}
		for _, coupon_id in ipairs(ARGV) do
			targets[coupon_id] = true
		end
		for _, issue_id in ipairs(redis.call('ZRANGE', KEYS[1], 0, -1)) do
			if targets[string.match(issue_id, '^(%d+):')] then
				return 1
			end
		end
		return 0
		""";

	/** 원인마다 15초가 지났는지 확인, 적힌 적이 없는 원인은 지금 적음 */
	private static final String CHECK_IN_FLIGHT = """
		local settled = 1
		for index = 1, #ARGV, 2 do
			record_stop(KEYS[1], ARGV[index], ARGV[index + 1])
			local started_at = string.match(redis.call('HGET', KEYS[1], ARGV[index]), '^(%d+):')
			if now - tonumber(started_at) < 15000000 then
				settled = 0
			end
		end
		return settled
		""";

	/** 다른 캠페인이 발급 중일 때 그사이 되살아난 캠페인은 새 발급이 있을 수 있어 지우지 않음 */
	static final String START_LOADING = """
		#!lua
		local ready, campaign, members, returned = KEYS[1], KEYS[2], KEYS[3], KEYS[4]
		if redis.call('EXISTS', ready) == 1 and redis.call('EXISTS', campaign) == 1 then
			return 0
		end
		redis.call('UNLINK', campaign, members, returned)
		return 1
		""";

	static final String LOAD_ISSUES = """
		#!lua
		for index = 2, #ARGV, 2 do
			redis.call('HSET', KEYS[1], ARGV[index], ARGV[index + 1] .. ':' .. ARGV[1])
		end
		""";

	static final String LOAD_RETURNED = """
		#!lua
		for _, number in ipairs(ARGV) do
			redis.call('ZADD', KEYS[1], number, number)
		end
		""";

	/** 알림을 남긴 원인만 제거, 남겨 두면 곧바로 다시 잃었을 때 옛 시작 시각으로 15초가 지난 것으로 보임 */
	private static final String RESOLVE_STOP = """
		local function resolve_stop(stops, cause)
			if string.match(redis.call('HGET', stops, cause) or '', '^%d+:A:') then
				redis.call('HDEL', stops, cause)
			end
		end
		""";

	/** 올린 회원 기록이 그대로일 때만 캠페인을 엶, 올리는 도중 다시 잃었으면 받은 회원이 또 받음 */
	static final String FINISH_LOADING = "#!lua\n" + RESOLVE_STOP + CouponIssuanceScripts.MARK_SUSPENDED
		+ """
			local campaign, members, ends, stops = KEYS[1], KEYS[2], KEYS[3], KEYS[4]
			local coupon_id, total, starts_at, ends_at = ARGV[1], ARGV[2], ARGV[3], ARGV[4]
			local last, unsaved, member_count = ARGV[5], ARGV[6], tonumber(ARGV[7])
			if redis.call('HLEN', members) ~= member_count then
				return 0
			end
			redis.call('HSET', campaign, 'total', total, 'start', starts_at, 'end', ends_at, 'last', last, 'unsaved', unsaved)
			mark_suspended(campaign, ARGV[8])
			redis.call('ZADD', ends, ends_at, coupon_id)
			resolve_stop(stops, 'CAMPAIGN_RECORDS_MISSING:' .. coupon_id)
			return 1
			""";

	static final String MARK_READY = "#!lua\n" + RESOLVE_STOP + """
		redis.call('SET', KEYS[1], 1)
		resolve_stop(KEYS[2], 'RECORDS_LOST')
		""";

	private CouponRebuildScripts() {}

	static String createCheckInFlightScript(String readTime) {
		return "#!lua\n" + readTime + CouponIssuanceScripts.RECORD_STOP + CHECK_IN_FLIGHT;
	}
}
