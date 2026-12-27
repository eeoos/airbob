package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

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
	private static final RedisScript<Void> REQUIRE_RESPONSE = RedisScript.of(CouponIssuanceScripts.REQUIRE_RESPONSE);
	private static final RedisScript<String> READ_CLOSING = RedisScript.of(CouponIssuanceScripts.READ_CLOSING,
		String.class);
	private static final RedisScript<Void> OPEN = RedisScript.of(CouponIssuanceScripts.OPEN);
	private static final RedisScript<Void> REMOVE = RedisScript.of(CouponIssuanceScripts.REMOVE);
	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> READ_CLOSED = RedisScript.of(CouponIssuanceScripts.READ_CLOSED, List.class);
	private static final RedisScript<Void> MARK_STOPS_ALERTED = RedisScript.of(
		CouponIssuanceScripts.MARK_STOPS_ALERTED);
	private static final RedisScript<String> FIND = RedisScript.of(CouponIssuanceScripts.FIND, String.class);

	private final CouponRedisClient client;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> issueScript;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> readPublishDueScript;
	private final RedisScript<Void> postponePublishScript;
	private final RedisScript<Void> waitForSaveScript;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> closeScript;
	private final RedisScript<Void> removeEndedScript;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> readOverduePendingScript;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> readPendingScript;
	private final RedisScript<Void> recordCampaignMissingScript;
	@SuppressWarnings("rawtypes")
	private final RedisScript<List> observeStopsScript;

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
		this.waitForSaveScript = RedisScript.of(CouponIssuanceScripts.createWaitForSaveScript(readTime));
		this.closeScript = RedisScript.of(CouponIssuanceScripts.createCloseScript(readTime), List.class);
		this.removeEndedScript = RedisScript.of(CouponIssuanceScripts.createRemoveEndedScript(readTime));
		this.readOverduePendingScript = RedisScript.of(
			CouponIssuanceScripts.createReadOverduePendingScript(readTime), List.class);
		this.readPendingScript = RedisScript.of(CouponIssuanceScripts.createReadPendingScript(readTime), List.class);
		this.recordCampaignMissingScript = RedisScript.of(
			CouponIssuanceScripts.createRecordCampaignMissingScript(readTime));
		this.observeStopsScript = RedisScript.of(CouponIssuanceScripts.createObserveStopsScript(readTime), List.class);
	}

	/**
	 * 발급 판정과 확정, 기록 유실이나 저장 지연으로 거절하면 멈춘 원인도 기록
	 * @throws CouponRedisRejectedException 발급되지 않은 것이 분명한 실패
	 * @throws CouponRedisOutcomeUnknownException 발급됐는지 모르는 실패
	 */
	public CouponIssueJudgment issue(long couponId, long memberId) {
		List<?> reply = client.execute(issueScript,
			List.of(CouponRedisKeys.READY, CouponRedisKeys.toCampaignKey(couponId),
				CouponRedisKeys.toMembersKey(couponId),
				CouponRedisKeys.toReturnedKey(couponId), CouponRedisKeys.PENDING, CouponRedisKeys.PUBLISH_DUE,
				CouponRedisKeys.STOPS),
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
	 * 격리를 푼 발급을 저장 대기에 추가, 이미 기다리면 기다리기 시작한 시각을 유지
	 */
	public void waitForSave(List<CouponIssueId> issueIds) {
		client.execute(waitForSaveScript, List.of(CouponRedisKeys.PENDING),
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
	 * @param issueIds 같은 캠페인에서 같은 번호를 쓰는 발급, 보통 한 건
	 * @param numberReusable 같은 번호를 쓰는 다른 발급이 저장됐거나 격리돼 있거나 DB의 총수량을 넘으면 false, Redis의 총수량을 넘는 번호는 true여도 반환하지 않음
	 */
	public void cancel(List<CouponIssueId> issueIds, boolean numberReusable) {
		long couponId = issueIds.getFirst().couponId();
		client.execute(CANCEL,
			List.of(CouponRedisKeys.toCampaignKey(couponId), CouponRedisKeys.toMembersKey(couponId),
				CouponRedisKeys.toReturnedKey(couponId), CouponRedisKeys.PENDING, CouponRedisKeys.PUBLISH_DUE),
			Stream.concat(Stream.of(Boolean.toString(numberReusable)), issueIds.stream().map(CouponIssueId::toValue))
				.toArray(String[]::new));
	}

	/**
	 * 아무것도 바꾸지 않고 응답하는지만 확인
	 * @throws CouponRedisRejectedException 연결이 끊긴 상태
	 * @throws CouponRedisOutcomeUnknownException 제한 시간 안에 답이 없음
	 */
	public void requireResponse() {
		client.execute(REQUIRE_RESPONSE, List.of());
	}

	/** 저장을 기다린 지 30초를 넘긴 발급, 오래된 순서 */
	public List<CouponIssueId> readOverduePending(int limit) {
		List<?> issueIds = client.execute(readOverduePendingScript, List.of(CouponRedisKeys.PENDING),
			Integer.toString(limit));
		return issueIds.stream().map(issueId -> CouponIssueId.from((String)issueId)).toList();
	}

	/** 저장을 기다리는 발급 수와 가장 오래 기다린 시간 */
	public CouponPendingIssues readPending() {
		List<?> reply = client.execute(readPendingScript, List.of(CouponRedisKeys.PENDING));
		return new CouponPendingIssues((Long)reply.get(0), Duration.of((Long)reply.get(1), ChronoUnit.MICROS));
	}

	/**
	 * 발급할 수 있어야 하는데 발급 정보가 없는 캠페인의 기록, 처음 만난 시각만 남음
	 * @param issueEndAt 이 시각이 되면 풀린 원인으로 봄
	 */
	public void recordCampaignMissing(long couponId, Instant issueEndAt) {
		client.execute(recordCampaignMissingScript,
			List.of(CouponRedisKeys.READY, CouponRedisKeys.toCampaignKey(couponId), CouponRedisKeys.STOPS),
			Long.toString(couponId), toMicros(issueEndAt));
	}

	/**
	 * 발급 요청이 없어도 기록 유실과 저장 지연을 찾아 기록, 풀렸고 알림도 남긴 원인은 제거
	 * @return 아직 알림을 남기지 않은 원인, 그사이 풀린 원인 포함
	 */
	public List<CouponIssuanceStop> observeStops() {
		List<?> reply = client.execute(observeStopsScript,
			List.of(CouponRedisKeys.READY, CouponRedisKeys.PENDING, CouponRedisKeys.STOPS));
		List<CouponIssuanceStop> stops = new ArrayList<>();
		for (int index = 0; index < reply.size(); index += 2) {
			stops.add(CouponIssuanceStop.of((String)reply.get(index), (String)reply.get(index + 1)));
		}
		return stops;
	}

	public void markStopsAlerted(List<CouponIssuanceStop> stops) {
		client.execute(MARK_STOPS_ALERTED, List.of(CouponRedisKeys.STOPS), stops.stream()
			.flatMap(stop -> Stream.of(stop.toField(), toMicros(stop.startedAt()))).toArray(String[]::new));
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
			toArguments(terms, UUID.randomUUID().toString()));
		return new CouponCampaignClosing((Long)reply.get(0) == 1, (Long)reply.get(1) == 1);
	}

	/**
	 * 넘겨받은 설정으로 바꾸고 다시 엶, 발급 정보가 없으면 만들지 않음
	 * 닫을 때처럼 쿠폰 행을 잠근 채 부르고, 그때 읽은 닫기만 풀어 그 뒤 다시 닫힌 캠페인은 늦게 실행돼도 열지 않음
	 * @param suspended 이벤트가 꺼져 있는지, true면 발급 기록을 둔 채 발급이 끝난 캠페인처럼 거절
	 */
	public void open(CouponIssuanceTerms terms, boolean suspended) {
		String campaign = CouponRedisKeys.toCampaignKey(terms.couponId());
		client.execute(OPEN, List.of(campaign, CouponRedisKeys.CLOSED, CouponRedisKeys.ENDS),
			toArguments(terms, Boolean.toString(suspended), readClosing(campaign)));
	}

	/**
	 * 닫힌 캠페인의 발급 정보 제거, 저장 대기는 그대로라 확정된 발급은 끝까지 저장됨
	 * open처럼 쿠폰 행을 잠근 채 부르고, 그 뒤 다시 닫힌 캠페인은 늦게 실행돼도 지우지 않음
	 */
	public void remove(long couponId) {
		String campaign = CouponRedisKeys.toCampaignKey(couponId);
		client.execute(REMOVE,
			List.of(campaign, CouponRedisKeys.toMembersKey(couponId), CouponRedisKeys.toReturnedKey(couponId),
				CouponRedisKeys.CLOSED, CouponRedisKeys.ENDS),
			Long.toString(couponId), readClosing(campaign));
	}

	/** 지금의 닫기를 가리키는 값, 닫혀 있지 않으면 빈 문자열 */
	private String readClosing(String campaign) {
		return Objects.requireNonNullElse(client.execute(READ_CLOSING, List.of(campaign)), "");
	}

	/** 발급이 끝났고 저장도 모두 끝난 캠페인의 발급 정보 제거 */
	public void removeEnded() {
		client.execute(removeEndedScript, List.of(CouponRedisKeys.ENDS));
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

	private static String[] toArguments(CouponIssuanceTerms terms, String... others) {
		return Stream.concat(
			Stream.of(Long.toString(terms.couponId()), Integer.toString(terms.totalQuantity()),
				toMicros(terms.issueStartAt()), toMicros(terms.issueEndAt())),
			Stream.of(others)).toArray(String[]::new);
	}

	private static String toMicros(Instant instant) {
		return Long.toString(ChronoUnit.MICROS.between(Instant.EPOCH, instant));
	}
}
