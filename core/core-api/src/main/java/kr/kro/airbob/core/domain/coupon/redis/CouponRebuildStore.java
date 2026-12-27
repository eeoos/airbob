package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import lombok.RequiredArgsConstructor;

/**
 * 잃은 발급 기록을 쿠폰 전용 Redis에 되살리는 저장소
 * 캠페인은 startLoading, 회원 기록과 빈 번호, finishLoading 순서로 올리고 finishLoading 전에는 발급하지 않음
 */
@Component
@RequiredArgsConstructor
public class CouponRebuildStore {

	private static final RedisScript<Long> IS_READY = RedisScript.of(CouponRebuildScripts.IS_READY, Long.class);
	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> FIND_MISSING = RedisScript.of(CouponRebuildScripts.FIND_MISSING, List.class);
	private static final RedisScript<Long> HAS_PENDING = RedisScript.of(CouponRebuildScripts.HAS_PENDING, Long.class);
	private static final RedisScript<Long> CHECK_IN_FLIGHT = RedisScript.of(
		CouponRebuildScripts.createCheckInFlightScript(CouponIssuanceScripts.READ_REDIS_TIME), Long.class);
	private static final RedisScript<Long> START_LOADING = RedisScript.of(
		CouponRebuildScripts.START_LOADING, Long.class);
	private static final RedisScript<Void> LOAD_ISSUES = RedisScript.of(CouponRebuildScripts.LOAD_ISSUES);
	private static final RedisScript<Void> LOAD_RETURNED = RedisScript.of(CouponRebuildScripts.LOAD_RETURNED);
	private static final RedisScript<Long> FINISH_LOADING = RedisScript.of(
		CouponRebuildScripts.FINISH_LOADING, Long.class);
	private static final RedisScript<Void> MARK_READY = RedisScript.of(CouponRebuildScripts.MARK_READY);

	private final CouponRedisClient client;

	/** 적재 완료 표시가 있는지, 없으면 발급 기록을 통째로 잃은 것 */
	public boolean isReady() {
		return client.execute(IS_READY, List.of(CouponRedisKeys.READY)) == 1;
	}

	/** 발급 정보가 없는 캠페인 */
	public List<Long> findMissing(List<Long> couponIds) {
		List<?> missing = client.execute(FIND_MISSING, couponIds.stream().map(CouponRedisKeys::toCampaignKey).toList(),
			toArguments(couponIds));
		return missing.stream().map(couponId -> Long.valueOf((String)couponId)).toList();
	}

	/**
	 * 기록을 통째로 잃기 직전의 발급이 확정됐는지 정해질 시간(15초)이 지났는지
	 * 멈춘 시각이 적혀 있지 않으면 지금부터 셈
	 */
	public boolean areIssuesSettledSinceLoss() {
		return checkInFlight(CouponIssuanceStopCause.RECORDS_LOST.name(), "");
	}

	/** 발급 정보가 없는 캠페인마다 15초가 지났는지, 하나라도 지나지 않았으면 false */
	public boolean areIssuesSettledSinceMissing(List<CouponIssuanceTerms> campaigns) {
		return checkInFlight(campaigns.stream()
			.flatMap(terms -> Stream.of(CouponIssuanceStopCause.CAMPAIGN_RECORDS_MISSING + ":" + terms.couponId(),
				toMicros(terms.issueEndAt())))
			.toArray(String[]::new));
	}

	private boolean checkInFlight(String... causesAndEnds) {
		return client.execute(CHECK_IN_FLIGHT, List.of(CouponRedisKeys.STOPS), causesAndEnds) == 1;
	}

	/** 이 캠페인들의 발급 가운데 저장을 기다리는 것이 있는지 */
	public boolean hasPending(List<Long> couponIds) {
		return client.execute(HAS_PENDING, List.of(CouponRedisKeys.PENDING), toArguments(couponIds)) == 1;
	}

	/**
	 * 이전 재건이 올리다 만 기록까지 지우고 새로 올릴 준비
	 * @return 올려야 하는지, 그사이 발급 정보가 생겨 이미 발급 중이면 아무것도 지우지 않고 false
	 */
	public boolean startLoading(long couponId) {
		return client.execute(START_LOADING,
			List.of(CouponRedisKeys.READY, CouponRedisKeys.toCampaignKey(couponId),
				CouponRedisKeys.toMembersKey(couponId), CouponRedisKeys.toReturnedKey(couponId))) == 1;
	}

	public void loadIssues(long couponId, List<CouponIssueId> issueIds, boolean saved) {
		List<String> arguments = new ArrayList<>(issueIds.size() * 2 + 1);
		arguments.add(saved ? "S" : "U");
		for (CouponIssueId issueId : issueIds) {
			arguments.add(Long.toString(issueId.memberId()));
			arguments.add(issueId.issueNumber() + ":" + toMicros(issueId.issuedAt()));
		}
		client.execute(LOAD_ISSUES, List.of(CouponRedisKeys.toMembersKey(couponId)), arguments.toArray(String[]::new));
	}

	/** 다시 줄 수 있는 빈 번호 */
	public void loadReturned(long couponId, List<Integer> numbers) {
		client.execute(LOAD_RETURNED, List.of(CouponRedisKeys.toReturnedKey(couponId)), toArguments(numbers));
	}

	/**
	 * 캠페인 설정과 번호를 마지막에 올림, 적재 완료 표시가 있으면 이때부터 발급
	 * @param suspended 이벤트가 꺼져 있는지, true면 기록을 되살려도 이벤트를 켤 때까지 발급하지 않음
	 * @param lastNumber 1번부터 총수량까지의 번호 가운데 쓰인 가장 큰 번호, 없으면 0
	 * @throws IllegalStateException 올린 회원 기록이 그사이 사라짐
	 */
	public void finishLoading(CouponIssuanceTerms terms, boolean suspended, int lastNumber, int unsavedCount,
		int memberCount) {
		long couponId = terms.couponId();
		Long finished = client.execute(FINISH_LOADING,
			List.of(CouponRedisKeys.toCampaignKey(couponId), CouponRedisKeys.toMembersKey(couponId),
				CouponRedisKeys.ENDS, CouponRedisKeys.STOPS),
			Long.toString(couponId), Integer.toString(terms.totalQuantity()), toMicros(terms.issueStartAt()),
			toMicros(terms.issueEndAt()), Integer.toString(lastNumber), Integer.toString(unsavedCount),
			Integer.toString(memberCount), Boolean.toString(suspended));
		if (finished == 0) {
			throw new IllegalStateException(
				"Loaded coupon issues disappeared from the coupon Redis. couponId=" + couponId);
		}
	}

	/** 적재 완료 표시, 이때부터 모든 캠페인이 발급 */
	public void markReady() {
		client.execute(MARK_READY, List.of(CouponRedisKeys.READY, CouponRedisKeys.STOPS));
	}

	private static String[] toArguments(List<? extends Number> values) {
		return values.stream().map(Number::toString).toArray(String[]::new);
	}

	private static String toMicros(Instant instant) {
		return Long.toString(ChronoUnit.MICROS.between(Instant.EPOCH, instant));
	}
}
