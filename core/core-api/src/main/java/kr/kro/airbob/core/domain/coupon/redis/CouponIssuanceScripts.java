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

	/** 저장이 밀렸는지 보는 조각, 이 시각보다 먼저 저장을 기다리기 시작했으면 30초를 넘긴 것 */
	private static final String CHECK_SAVE_DELAY = """
		local overdue_before = now - 30000000
		local function is_save_delayed(pending)
			local oldest = redis.call('ZRANGE', pending, 0, 0, 'WITHSCORES')
			return oldest[2] and tonumber(oldest[2]) < overdue_before
		end
		""";

	/**
	 * 멈춘 원인을 적는 조각, 이미 적혀 있으면 처음 시각 유지
	 * 값은 시작 시각, 알림을 남겼는지(N, A), 저절로 풀리는 시각(캠페인의 발급 종료)
	 */
	static final String RECORD_STOP = """
		local function record_stop(stops, cause, ends_at)
			redis.call('HSETNX', stops, cause, string.format('%.0f:N:%s', now, ends_at or ''))
		end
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

	/**
	 * 저장 대기에 지금 시각으로 추가, 확정한 시각을 쓰면 넣자마자 저장이 밀린 것으로 보임
	 * 이미 있으면 그대로 두어(NX), 다시 발행해도 계속 저장되지 않으면 저장 지연으로 드러남
	 */
	private static final String WAIT_FOR_SAVE = """
		for _, issue_id in ipairs(ARGV) do
			redis.call('ZADD', KEYS[1], 'NX', string.format('%.0f', now), issue_id)
		end
		""";

	/** 저장 대기에서만 제거, 회원 기록과 번호는 계속 쓰인 것으로 유지 */
	static final String QUARANTINE = """
		#!lua flags=allow-oom
		redis.call('ZREM', KEYS[1], ARGV[1])
		redis.call('ZREM', KEYS[2], ARGV[1])
		""";

	/**
	 * 같은 번호를 쓰는 발급들의 취소
	 * 식별자가 같고 저장되지 않은 회원 기록만 지우고, 하나라도 지웠을 때만 번호를 돌려주어 두 번 실행해도 한 번만 반환
	 */
	static final String CANCEL = """
		#!lua flags=allow-oom
		local campaign, members, returned = KEYS[1], KEYS[2], KEYS[3]
		local pending, publish_due = KEYS[4], KEYS[5]
		local number_reusable = ARGV[1] == 'true'
		local removed, number = 0, nil
		for index = 2, #ARGV do
			local issue_id = ARGV[index]
			local member_id, record = string.match(issue_id, '^%d+:(%d+):(%d+:%d+)$')
			if redis.call('HGET', members, member_id) == record .. ':U' then
				redis.call('HDEL', members, member_id)
				removed = removed + 1
				number = string.match(record, '^%d+')
			end
			redis.call('ZREM', pending, issue_id)
			redis.call('ZREM', publish_due, issue_id)
		end
		local total = redis.call('HGET', campaign, 'total')
		if removed > 0 and total then
			redis.call('HINCRBY', campaign, 'unsaved', -removed)
			if number_reusable and tonumber(number) <= tonumber(total) then
				redis.call('ZADD', returned, number, number)
			end
		end
		""";

	static final String REQUIRE_RESPONSE = """
		#!lua flags=no-writes
		return 'OK'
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
	 * closed에 닫을 때마다 다른 값을 적어, 앞서 보낸 열기나 제거가 늦게 실행돼도 효과가 없게 함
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
		redis.call('HSET', campaign, 'closed', ARGV[5])
		redis.call('SADD', closed, coupon_id)
		return {started and 1 or 0, redis.call('EXISTS', members)}
		""";

	/** 이벤트가 꺼졌는지 적는 조각, 켜져 있으면 필드를 두지 않아 이 필드를 모르던 앱이 만든 캠페인도 켜진 것으로 봄 */
	static final String MARK_SUSPENDED = """
		local function mark_suspended(campaign, suspended)
			if suspended == 'true' then
				redis.call('HSET', campaign, 'suspended', 1)
			else
				redis.call('HDEL', campaign, 'suspended')
			end
		end
		""";

	static final String READ_CLOSING = """
		#!lua flags=no-writes
		return redis.call('HGET', KEYS[1], 'closed')
		""";

	/**
	 * 설정을 바꾸고 열기, 열기를 보낸 뒤 다시 닫혔으면 아무것도 하지 않음
	 * 닫은 뒤 발급 정보가 사라졌거나 재건됐으면 닫힌 목록에서만 제거
	 */
	static final String OPEN = "#!lua\n" + MARK_SUSPENDED + """
		local campaign, closed, ends = KEYS[1], KEYS[2], KEYS[3]
		local coupon_id, total, starts_at, ends_at = ARGV[1], ARGV[2], ARGV[3], ARGV[4]
		local closing = redis.call('HGET', campaign, 'closed')
		if closing and closing ~= ARGV[6] then
			return
		end
		if closing then
			redis.call('HSET', campaign, 'total', total, 'start', starts_at, 'end', ends_at)
			mark_suspended(campaign, ARGV[5])
			redis.call('HDEL', campaign, 'closed')
			redis.call('ZADD', ends, ends_at, coupon_id)
		end
		redis.call('SREM', closed, coupon_id)
		""";

	/** 캠페인의 모든 키와 목록 항목 제거, 제거를 보낸 뒤 다시 닫혔거나 열렸으면 아무것도 하지 않음 */
	static final String REMOVE = """
		#!lua flags=allow-oom
		local campaign = KEYS[1]
		if redis.call('EXISTS', campaign) == 1 and redis.call('HGET', campaign, 'closed') ~= ARGV[2] then
			return
		end
		redis.call('UNLINK', campaign, KEYS[2], KEYS[3])
		redis.call('SREM', KEYS[4], ARGV[1])
		redis.call('ZREM', KEYS[5], ARGV[1])
		""";

	/**
	 * 저장 안 된 발급이 있으면 다음 정리로 미룸, 격리된 발급도 저장이나 취소로 끝날 때까지 여기에 듦
	 * 닫힌 캠페인은 DB의 종료 시각이 이미 늦춰졌을 수 있어 다시 열린 뒤에 판단
	 */
	private static final String REMOVE_ENDED = """
		local ends = KEYS[1]
		for _, coupon_id in ipairs(redis.call('ZRANGE', ends, '-inf', string.format('%.0f', now), 'BYSCORE')) do
			local campaign = 'campaign:' .. coupon_id
			local fields = redis.call('HMGET', campaign, 'unsaved', 'closed')
			if tonumber(fields[1] or 0) == 0 and not fields[2] then
				redis.call('UNLINK', campaign, campaign .. ':members', campaign .. ':returned')
				redis.call('ZREM', ends, coupon_id)
			end
		end
		""";

	static final String READ_CLOSED = """
		#!lua flags=no-writes
		return redis.call('SMEMBERS', KEYS[1])
		""";

	/** 30초를 넘긴 저장 대기를 오래된 순서로 조회 */
	private static final String READ_OVERDUE_PENDING = """
		return redis.call('ZRANGE', KEYS[1], '-inf', string.format('(%.0f', overdue_before), 'BYSCORE', 'LIMIT', 0, ARGV[1])
		""";

	/** 요청이 DB를 확인하는 사이 되살아난 캠페인은 적지 않음 */
	private static final String RECORD_CAMPAIGN_MISSING = """
		local ready, campaign, stops = KEYS[1], KEYS[2], KEYS[3]
		if redis.call('EXISTS', ready) == 1 and redis.call('EXISTS', campaign) == 0 then
			record_stop(stops, 'CAMPAIGN_RECORDS_MISSING:' .. ARGV[1], ARGV[2])
		end
		""";

	/**
	 * 기록 유실과 저장 지연을 찾아 적고, 알림을 남기지 않은 원인을 반환
	 * 풀린 원인은 알림을 남긴 뒤에만 제거
	 * 머리줄이 기본값이라 메모리가 차면 거절됨, 새 발급도 거절되는 상태이므로 Redis 장애로 알리게 함
	 */
	private static final String OBSERVE_STOPS = """
		local ready, pending, stops = KEYS[1], KEYS[2], KEYS[3]
		local continuing = {
			RECORDS_LOST = redis.call('EXISTS', ready) == 0,
			SAVE_DELAYED = is_save_delayed(pending)
		}
		for cause, stopped in pairs(continuing) do
			if stopped then
				record_stop(stops, cause)
			end
		end
		local unalerted = {}
		local entries = redis.call('HGETALL', stops)
		for index = 1, #entries, 2 do
			local cause = entries[index]
			local started_at, alerted, ends_at = string.match(entries[index + 1], '^(%d+):([NA]):(%d*)$')
			local coupon_id = string.match(cause, '^CAMPAIGN_RECORDS_MISSING:(%d+)$')
			if alerted == 'N' then
				table.insert(unalerted, cause)
				table.insert(unalerted, started_at)
			elseif coupon_id then
				if redis.call('EXISTS', 'campaign:' .. coupon_id) == 1 or now >= tonumber(ends_at) then
					redis.call('HDEL', stops, cause)
				end
			elseif not continuing[cause] then
				redis.call('HDEL', stops, cause)
			end
		end
		return unalerted
		""";

	/** 시작 시각이 같은 원인만 표시, 그사이 풀렸다가 다시 생긴 원인은 알림을 새로 남기게 유지 */
	static final String MARK_STOPS_ALERTED = """
		#!lua
		for index = 1, #ARGV, 2 do
			local cause, started_at = ARGV[index], ARGV[index + 1]
			local ends_at = string.match(redis.call('HGET', KEYS[1], cause) or '', '^' .. started_at .. ':N:(%d*)$')
			if ends_at then
				redis.call('HSET', KEYS[1], cause, started_at .. ':A:' .. ends_at)
			end
		end
		""";

	/**
	 * 판정 순서가 곧 응답의 우선순위
	 * 이벤트가 꺼진 캠페인은 바꾸는 중이어도 시각과 회원을 보지 않고 발급이 끝난 캠페인처럼 답함
	 */
	private static final String ISSUE = """
		local ready, campaign, members, returned = KEYS[1], KEYS[2], KEYS[3], KEYS[4]
		local pending, publish_due, stops = KEYS[5], KEYS[6], KEYS[7]
		local coupon_id, member_id = ARGV[1], ARGV[2]

		if redis.call('EXISTS', ready) == 0 then
			record_stop(stops, 'RECORDS_LOST')
			return {'NOT_READY', now}
		end
		local fields = redis.call('HMGET', campaign, 'start', 'end', 'total', 'last', 'closed', 'suspended')
		if not fields[1] then
			return {'DATABASE_REQUIRED', now}
		end
		local starts_at, ends_at = tonumber(fields[1]), tonumber(fields[2])
		local total, last, closed, suspended = tonumber(fields[3]), tonumber(fields[4]), fields[5], fields[6]
		if suspended then
			return {'ENDED', now}
		end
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
		if is_save_delayed(pending) then
			record_stop(stops, 'SAVE_DELAYED')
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

	/** 저장 대기 수와 가장 오래 기다린 시간(마이크로초) */
	private static final String READ_PENDING = """
		local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
		return {redis.call('ZCARD', KEYS[1]), oldest[2] and now - tonumber(oldest[2]) or 0}
		""";

	private CouponIssuanceScripts() {}

	static String createIssueScript(String readTime) {
		return "#!lua\n" + readTime + CHECK_SAVE_DELAY + RECORD_STOP + ISSUE;
	}

	static String createCloseScript(String readTime) {
		return "#!lua\n" + readTime + CLOSE;
	}

	static String createRemoveEndedScript(String readTime) {
		return "#!lua flags=allow-oom\n" + readTime + REMOVE_ENDED;
	}

	static String createReadOverduePendingScript(String readTime) {
		return "#!lua flags=no-writes\n" + readTime + CHECK_SAVE_DELAY + READ_OVERDUE_PENDING;
	}

	static String createReadPendingScript(String readTime) {
		return "#!lua flags=no-writes\n" + readTime + READ_PENDING;
	}

	static String createRecordCampaignMissingScript(String readTime) {
		return "#!lua\n" + readTime + RECORD_STOP + RECORD_CAMPAIGN_MISSING;
	}

	static String createObserveStopsScript(String readTime) {
		return "#!lua\n" + readTime + CHECK_SAVE_DELAY + RECORD_STOP + OBSERVE_STOPS;
	}

	static String createReadPublishDueScript(String readTime) {
		return "#!lua flags=no-writes\n" + readTime + READ_PUBLISH_DUE;
	}

	static String createWaitForSaveScript(String readTime) {
		return "#!lua flags=allow-oom\n" + readTime + WAIT_FOR_SAVE;
	}

	static String createPostponePublishScript(String readTime) {
		return "#!lua flags=allow-oom\n" + readTime + POSTPONE_PUBLISH;
	}
}
