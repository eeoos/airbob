package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;

/**
 * 쿠폰 전용 Redis의 발급 정보를 스크립트 하나로 판정하고 기록
 */
@Component
public class CouponIssuanceStore {

	private static final RedisScript<Void> MARK_SAVED = RedisScript.of(CouponIssuanceScripts.MARK_SAVED);
	private static final RedisScript<Void> QUARANTINE = RedisScript.of(CouponIssuanceScripts.QUARANTINE);
	private static final RedisScript<Void> CANCEL = RedisScript.of(CouponIssuanceScripts.CANCEL);
	private static final RedisScript<Void> OPEN = RedisScript.of(CouponIssuanceScripts.OPEN);
	private static final RedisScript<Void> REMOVE = RedisScript.of(CouponIssuanceScripts.REMOVE);
	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> READ_CLOSED = RedisScript.of(CouponIssuanceScripts.READ_CLOSED, List.class);
	private static final RedisScript<String> FIND = RedisScript.of(CouponIssuanceScripts.FIND, String.class);

	private final CouponRedisClient client;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> issueScript;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> readPublishDueScript;
	private final RedisScript<Void> postponePublishScript;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> closeScript;

	@Autowired
	public CouponIssuanceStore(CouponRedisClient client) {
		this(client, CouponIssuanceScripts.READ_REDIS_TIME);
	}

	CouponIssuanceStore(CouponRedisClient client, String readTime) {
		this.client = client;
		this.issueScript = RedisScript.of(CouponIssuanceScripts.createIssueScript(readTime), List.class);
		this.readPublishDueScript = RedisScript.of(
			CouponIssuanceScripts.createReadPublishDueScript(readTime), List.class);
		this.postponePublishScript = RedisScript.of(CouponIssuanceScripts.createPostponePublishScript(readTime));
		this.closeScript = RedisScript.of(CouponIssuanceScripts.createCloseScript(readTime), List.class);
	}

	/**
	 * @throws CouponRedisRejectedException 발급되지 않은 것이 분명한 실패
	 * @throws CouponRedisOutcomeUnknownException 발급됐는지 모르는 실패
	 */
	public CouponIssueJudgment issue(long couponId, long memberId) {
		List<?> reply = client.execute(issueScript,
			List.of(CouponRedisKeys.READY, CouponRedisKeys.toCampaignKey(couponId),
				CouponRedisKeys.toMembersKey(couponId),
				CouponRedisKeys.toReturnedKey(couponId), CouponRedisKeys.PENDING, CouponRedisKeys.PUBLISH_DUE),
			Long.toString(couponId), Long.toString(memberId));
		Result result = Result.valueOf((String)reply.get(0));
		Instant judgedAt = Instant.EPOCH.plus((Long)reply.get(1), ChronoUnit.MICROS);
		Optional<CouponIssueId> issueId = result == Result.CONFIRMED
			? Optional.of(new CouponIssueId(couponId, memberId, Math.toIntExact((Long)reply.get(2)), judgedAt))
			: Optional.empty();
		return new CouponIssueJudgment(result, judgedAt, issueId);
	}

	/**
	 * DB에 저장된 발급을 저장됨으로 표시, 여러 번 불러도 결과가 같음
	 */
	public void markSaved(List<CouponIssueId> issueIds) {
		List<String> keys = new ArrayList<>(List.of(CouponRedisKeys.PENDING, CouponRedisKeys.PUBLISH_DUE));
		for (CouponIssueId issueId : issueIds) {
			keys.add(CouponRedisKeys.toCampaignKey(issueId.couponId()));
			keys.add(CouponRedisKeys.toMembersKey(issueId.couponId()));
		}
		client.execute(MARK_SAVED, keys, issueIds.stream().map(CouponIssueId::toValue).toArray(String[]::new));
	}

	/**
	 * 확정하고 15초가 지났거나 다시 발행하고 5분이 지났는데도 저장되지 않은 발급, 오래된 순서
	 */
	public List<CouponIssueId> readPublishDue(int limit) {
		List<?> issueIds = client.execute(readPublishDueScript, List.of(CouponRedisKeys.PUBLISH_DUE),
			Integer.toString(limit));
		return issueIds.stream().map(issueId -> CouponIssueId.from((String)issueId)).toList();
	}

	/**
	 * 브로커가 받은 발급의 다음 발행을 5분 뒤로 연기
	 */
	public void postponePublish(List<CouponIssueId> issueIds) {
		client.execute(postponePublishScript, List.of(CouponRedisKeys.PUBLISH_DUE),
			issueIds.stream().map(CouponIssueId::toValue).toArray(String[]::new));
	}

	/**
	 * 격리한 발급을 저장 대기에서 제거, 회원에게는 계속 저장 중인 발급
	 */
	public void quarantine(CouponIssueId issueId) {
		client.execute(QUARANTINE, List.of(CouponRedisKeys.PENDING, CouponRedisKeys.PUBLISH_DUE), issueId.toValue());
	}

	/**
	 * 저장되지 않은 발급을 없던 것으로 되돌림, 여러 번 불러도 번호는 한 번만 반환
	 * @param numberReusable 같은 번호가 이미 저장돼 있으면 false, 총수량을 넘는 번호는 true여도 반환하지 않음
	 */
	public void cancel(CouponIssueId issueId, boolean numberReusable) {
		long couponId = issueId.couponId();
		client.execute(CANCEL,
			List.of(CouponRedisKeys.toCampaignKey(couponId), CouponRedisKeys.toMembersKey(couponId),
				CouponRedisKeys.toReturnedKey(couponId), CouponRedisKeys.PENDING, CouponRedisKeys.PUBLISH_DUE),
			issueId.toValue(), Boolean.toString(numberReusable));
	}

	/**
	 * 새 발급을 멈추고 그 순간의 상태를 확인, open이나 remove를 부를 때까지 닫힘
	 * 발급 정보가 없는 시작 전 캠페인은 닫힌 채 생성(재고 준비, 비활성에서 다시 활성으로 바꿀 때)
	 */
	public CouponCampaignClosing close(CouponIssuanceTerms terms) {
		long couponId = terms.couponId();
		List<?> reply = client.execute(closeScript,
			List.of(CouponRedisKeys.toCampaignKey(couponId), CouponRedisKeys.toMembersKey(couponId),
				CouponRedisKeys.CLOSED),
			toArguments(terms));
		return new CouponCampaignClosing((Long)reply.get(0) == 1, (Long)reply.get(1) == 1);
	}

	/** 넘겨받은 설정으로 바꾸고 발급을 다시 엶, 발급 정보가 없으면 만들지 않음 */
	public void open(CouponIssuanceTerms terms) {
		client.execute(OPEN,
			List.of(CouponRedisKeys.toCampaignKey(terms.couponId()), CouponRedisKeys.CLOSED, CouponRedisKeys.ENDS),
			toArguments(terms));
	}

	/** 캠페인의 발급 정보 제거, 저장 대기는 그대로라 확정된 발급은 끝까지 저장됨 */
	public void remove(long couponId) {
		client.execute(REMOVE,
			List.of(CouponRedisKeys.toCampaignKey(couponId), CouponRedisKeys.toMembersKey(couponId),
				CouponRedisKeys.toReturnedKey(couponId), CouponRedisKeys.CLOSED, CouponRedisKeys.ENDS),
			Long.toString(couponId));
	}

	/** 설정을 바꾸는 중이거나 바꾸다 실패해 닫혀 있는 캠페인 */
	public List<Long> readClosed() {
		List<?> couponIds = client.execute(READ_CLOSED, List.of(CouponRedisKeys.CLOSED));
		return couponIds.stream().map(couponId -> Long.valueOf((String)couponId)).toList();
	}

	public CouponIssueLookup find(long couponId, long memberId) {
		return CouponIssueLookup.valueOf(client.execute(FIND,
			List.of(CouponRedisKeys.READY, CouponRedisKeys.toCampaignKey(couponId),
				CouponRedisKeys.toMembersKey(couponId)),
			Long.toString(memberId)));
	}

	private static String[] toArguments(CouponIssuanceTerms terms) {
		return new String[] {Long.toString(terms.couponId()), Integer.toString(terms.totalQuantity()),
			toMicros(terms.issueStartAt()), toMicros(terms.issueEndAt())};
	}

	private static String toMicros(Instant instant) {
		return Long.toString(ChronoUnit.MICROS.between(Instant.EPOCH, instant));
	}
}
