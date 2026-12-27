package kr.kro.airbob.core.domain.coupon.redis;

import static kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture.micros;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;
import kr.kro.airbob.testsupport.CouponRedisContainer;

@Tag("context")
@DisplayName("쿠폰 발급 스크립트")
class CouponIssueScriptIntegrationTest {

	private static final long COUPON = 7;
	private static final long OTHER_COUPON = 8;
	private static final long MEMBER = 100;
	private static final long HOLDER = 200;
	private static final int TOTAL = 10;
	private static final Instant NOW = Instant.parse("2026-12-23T03:00:00.123456Z");
	private static final Instant START = NOW.minus(Duration.ofHours(1));
	private static final Instant END = NOW.plus(Duration.ofHours(1));
	private static final Duration ONE_MICRO = Duration.ofNanos(1_000);

	private CouponRedisFixture redis;
	private CouponRedisClient client;

	@BeforeEach
	void openCampaign() {
		redis = new CouponRedisFixture(CouponRedisContainer.shared());
		redis.clear();
		client = new CouponRedisConfiguration().couponRedisClient(CouponRedisContainer.shared().properties());
		redis.markReady();
		redis.createCampaign(COUPON, TOTAL, START, END);
	}

	@AfterEach
	void disconnect() {
		client.destroy();
		redis.close();
	}

	@Test
	@DisplayName("확정하면 번호, 회원 기록, 저장 대기, 15초 뒤 다시 발행할 시각을 함께 남긴다")
	void recordsEverythingOfTheConfirmedIssue() {
		CouponIssueJudgment judgment = issueAt(NOW, MEMBER);

		CouponIssueId issueId = new CouponIssueId(COUPON, MEMBER, 1, NOW);
		assertThat(judgment.result()).isEqualTo(Result.CONFIRMED);
		assertThat(judgment.judgedAt()).isEqualTo(NOW);
		assertThat(judgment.issueId()).contains(issueId);
		assertThat(issueId.toValue()).isEqualTo("7:100:1:" + micros(NOW));
		assertThat(redis.contents()).isEqualTo(Map.of(
			"ready", "1",
			"campaign:7",
			Map.of("total", "10", "start", micros(START), "end", micros(END), "last", "1", "unsaved", "1"),
			"campaign:7:members", Map.of("100", "1:" + micros(NOW) + ":U"),
			"pending", Map.of(issueId.toValue(), micros(NOW)),
			"publish-due", Map.of(issueId.toValue(), micros(NOW.plusSeconds(15)))));
	}

	@Test
	@DisplayName("시각은 Redis에서 읽는다")
	void readsTheTimeFromRedis() {
		Instant before = redis.time();
		redis.changeCampaign(COUPON, "start", micros(before.minusSeconds(60)));
		redis.changeCampaign(COUPON, "end", micros(before.plusSeconds(60)));

		CouponIssueJudgment judgment = new CouponIssuanceStore(client).issue(COUPON, MEMBER);

		assertThat(judgment.result()).isEqualTo(Result.CONFIRMED);
		assertThat(judgment.judgedAt()).isBetween(before, redis.time());
	}

	@Test
	@DisplayName("1. 적재 완료 표시가 없으면 이미 받은 회원과 매진된 캠페인까지 모두 멈춘다")
	void stopsEveryIssueWithoutTheReadyMark() {
		redis.addMember(COUPON, HOLDER, "1:" + micros(START) + ":S");
		redis.changeCampaign(COUPON, "last", "10");
		redis.deleteReady();

		assertRejected(NOW, HOLDER, Result.NOT_READY);
		assertRejected(NOW, MEMBER, Result.NOT_READY);
		assertThat(issueOf(OTHER_COUPON).result()).isEqualTo(Result.NOT_READY);
	}

	@Test
	@DisplayName("2. 발급 정보가 없는 캠페인은 DB로 판정하게 한다")
	void requiresTheDatabaseForCampaignWithoutIssuanceInformation() {
		Map<String, Object> before = redis.contents();

		assertThat(issueOf(OTHER_COUPON).result()).isEqualTo(Result.DATABASE_REQUIRED);

		assertThat(redis.contents()).isEqualTo(before);
	}

	@Test
	@DisplayName("2. 시작 전에 닫힌 캠페인은 DB로 판정하고, 시작 시각부터는 닫힘으로 답한다")
	void requiresTheDatabaseForClosedCampaignOnlyBeforeStart() {
		redis.changeCampaign(COUPON, "closed", "1");

		assertRejected(START.minus(ONE_MICRO), MEMBER, Result.DATABASE_REQUIRED);
		assertRejected(START, MEMBER, Result.CLOSED);
	}

	@Test
	@DisplayName("3. 종료 1마이크로초 전에는 확정하고, 종료 시각 정각부터는 이미 받은 회원에게도 종료로 답한다")
	void endsAtTheExactEnd() {
		redis.addMember(COUPON, HOLDER, "1:" + micros(START) + ":S");
		redis.changeCampaign(COUPON, "last", "1");

		assertRejected(END, MEMBER, Result.ENDED);
		assertRejected(END, HOLDER, Result.ENDED);
		assertThat(issueAt(END.minus(ONE_MICRO), MEMBER).result()).isEqualTo(Result.CONFIRMED);
	}

	@Test
	@DisplayName("3. 닫혀 있거나 매진됐거나 저장이 밀려도 종료를 먼저 답한다")
	void answersEndedBeforeStoppedOrSoldOut() {
		redis.changeCampaign(COUPON, "closed", "1");
		redis.changeCampaign(COUPON, "last", "10");
		redis.addPending("8:1:1:1", START);

		assertRejected(END, MEMBER, Result.ENDED);
	}

	@Test
	@DisplayName("3. 이벤트가 꺼진 캠페인은 시작 전이거나 이미 받았거나 매진됐거나 저장이 밀려도 종료로 답한다")
	void answersEndedForSuspendedCampaign() {
		redis.addMember(COUPON, HOLDER, "1:" + micros(START) + ":S");
		redis.changeCampaign(COUPON, "last", "1");
		redis.changeCampaign(COUPON, "suspended", "1");

		assertRejected(START.minus(ONE_MICRO), MEMBER, Result.ENDED);
		assertRejected(NOW, MEMBER, Result.ENDED);
		assertRejected(NOW, HOLDER, Result.ENDED);

		redis.changeCampaign(COUPON, "last", "10");
		redis.addPending("8:1:1:1", START);
		assertRejected(NOW, MEMBER, Result.ENDED);
	}

	@Test
	@DisplayName("3. 이벤트가 꺼진 캠페인을 바꾸는 중이면 시작 전에는 DB로 판정하고, 시작 시각부터는 종료로 답한다")
	void requiresTheDatabaseForSuspendedCampaignClosedBeforeStart() {
		redis.changeCampaign(COUPON, "suspended", "1");
		redis.changeCampaign(COUPON, "closed", "1");

		assertRejected(START.minus(ONE_MICRO), MEMBER, Result.DATABASE_REQUIRED);
		assertRejected(START, MEMBER, Result.ENDED);
	}

	@Test
	@DisplayName("4. 시작 1마이크로초 전에는 시작 전으로 답하고, 시작 시각 정각부터 확정한다")
	void startsAtTheExactStart() {
		assertRejected(START.minus(ONE_MICRO), MEMBER, Result.NOT_STARTED);
		assertThat(issueAt(START, MEMBER).result()).isEqualTo(Result.CONFIRMED);
	}

	@Test
	@DisplayName("4. 저장이 밀려 멈춘 동안에도 시작 전이면 시작 전으로 답한다")
	void answersNotStartedEvenWhenDelayed() {
		redis.addPending("8:1:1:1", START.minus(Duration.ofHours(1)));

		assertRejected(START.minus(ONE_MICRO), MEMBER, Result.NOT_STARTED);
	}

	@ParameterizedTest
	@ValueSource(strings = {"U", "S"})
	@DisplayName("5. 저장됐든 저장되기 전이든 이미 받은 회원은 매진·닫힘·저장 지연보다 먼저 중복으로 답한다")
	void answersAlreadyIssuedFirst(String saved) {
		redis.addMember(COUPON, HOLDER, "10:" + micros(START) + ":" + saved);
		assertRejected(NOW, HOLDER, Result.ALREADY_ISSUED);

		redis.changeCampaign(COUPON, "last", "10");
		redis.changeCampaign(COUPON, "closed", "1");
		redis.addPending("8:1:1:1", START);
		assertRejected(NOW, HOLDER, Result.ALREADY_ISSUED);
	}

	@ParameterizedTest
	@ValueSource(strings = {"10", "11"})
	@DisplayName("6. 마지막 번호가 총수량에 닿거나 넘었으면 닫혀 있거나 저장이 밀려도 매진으로 답한다")
	void answersSoldOutBeforeStopped(String last) {
		redis.changeCampaign(COUPON, "last", last);
		assertRejected(NOW, MEMBER, Result.SOLD_OUT);

		redis.changeCampaign(COUPON, "closed", "1");
		redis.addPending("8:1:1:1", START);
		assertRejected(NOW, MEMBER, Result.SOLD_OUT);
	}

	@Test
	@DisplayName("6. 마지막 한 장까지 확정하고 그다음 회원부터 매진으로 답한다")
	void issuesTheLastOne() {
		redis.changeCampaign(COUPON, "last", "9");

		assertThat(issueAt(NOW, MEMBER).issueId()).contains(new CouponIssueId(COUPON, MEMBER, 10, NOW));
		assertRejected(NOW, MEMBER + 1, Result.SOLD_OUT);
	}

	@Test
	@DisplayName("7. 닫혀 있으면 저장 지연보다 먼저 닫힘으로 답한다")
	void answersClosedBeforeDelayed() {
		redis.changeCampaign(COUPON, "closed", "1");
		redis.addPending("8:1:1:1", START);

		assertRejected(NOW, MEMBER, Result.CLOSED);
	}

	@Test
	@DisplayName("8. 다른 캠페인의 것이라도 가장 오래된 저장 대기가 30초를 넘으면 멈추고, 정확히 30초면 확정한다")
	void stopsWhenTheOldestPendingIsOlderThanThirtySeconds() {
		Instant oldest = NOW.minusSeconds(30);
		redis.addPending("8:1:1:1", oldest);
		redis.addPending("8:2:2:2", NOW.minusSeconds(5));

		assertRejected(NOW.plus(ONE_MICRO), MEMBER, Result.SAVE_DELAYED);
		assertThat(issueAt(NOW, MEMBER).result()).isEqualTo(Result.CONFIRMED);
	}

	@Test
	@DisplayName("9. 돌려받은 번호 가운데 가장 작은 것부터 주고, 다 주면 마지막 번호 다음을 준다")
	void issuesReturnedNumbersFirst() {
		redis.changeCampaign(COUPON, "total", "11");
		redis.changeCampaign(COUPON, "last", "10");
		redis.addReturned(COUPON, 10, 9, 2);

		assertThat(IntStream.range(0, 4)
			.map(index -> issueAt(NOW, MEMBER + index).issueId().orElseThrow().issueNumber()))
			.containsExactly(2, 9, 10, 11);
		assertRejected(NOW, MEMBER + 4, Result.SOLD_OUT);
	}

	@ParameterizedTest
	@ValueSource(strings = {"10", "11"})
	@DisplayName("9. 마지막 번호가 총수량에 닿거나 넘었어도 돌려받은 번호가 있으면 그 번호로 확정한다")
	void issuesReturnedNumberOfSoldOutCampaign(String last) {
		redis.changeCampaign(COUPON, "last", last);
		redis.addReturned(COUPON, 3);

		assertThat(issueAt(NOW, MEMBER).issueId()).contains(new CouponIssueId(COUPON, MEMBER, 3, NOW));
		assertRejected(NOW, MEMBER + 1, Result.SOLD_OUT);
		assertThat(redis.contents()).extractingByKey("campaign:7").asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsEntry("last", last);
	}

	@Test
	@DisplayName("회원 1만 명이 두 번씩 동시에 요청해도 총수량만큼 서로 다른 번호로 한 장씩만 확정한다")
	void neverOverIssuesUnderConcurrency() throws Exception {
		int members = 10_000;
		int total = 6_000;
		redis.createCampaign(COUPON, total, redis.time().minusSeconds(60), redis.time().plusSeconds(600));
		CouponIssuanceStore store = new CouponIssuanceStore(client);
		AtomicInteger inFlight = new AtomicInteger();
		AtomicInteger maxInFlight = new AtomicInteger();
		List<Callable<Entry<Long, CouponIssueJudgment>>> requests = new ArrayList<>();
		for (int index = 0; index < members * 2; index++) {
			long memberId = 1 + index % members;
			requests.add(() -> {
				maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
				try {
					return Map.entry(memberId, store.issue(COUPON, memberId));
				} finally {
					inFlight.decrementAndGet();
				}
			});
		}
		Collections.shuffle(requests, new Random(1));

		Map<Long, List<Result>> resultsByMember = new HashMap<>();
		List<CouponIssueId> confirmed = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(100)) {
			for (Future<Entry<Long, CouponIssueJudgment>> future : executor.invokeAll(requests)) {
				long memberId = future.get().getKey();
				CouponIssueJudgment judgment = future.get().getValue();
				resultsByMember.computeIfAbsent(memberId, key -> new ArrayList<>()).add(judgment.result());
				judgment.issueId().ifPresent(confirmed::add);
			}
		}

		assertThat(maxInFlight.get()).as("requests in flight at once").isGreaterThan(50);
		assertThat(confirmed).hasSize(total);
		assertThat(confirmed).extracting(CouponIssueId::memberId).doesNotHaveDuplicates();
		assertThat(confirmed).extracting(CouponIssueId::issueNumber)
			.containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, total).boxed().toList());
		Set<Long> holders = confirmed.stream().map(CouponIssueId::memberId).collect(Collectors.toSet());
		assertThat(resultsByMember).hasSize(members).allSatisfy((memberId, results) -> assertThat(results)
			.containsExactlyInAnyOrderElementsOf(holders.contains(memberId)
				? List.of(Result.CONFIRMED, Result.ALREADY_ISSUED)
				: List.of(Result.SOLD_OUT, Result.SOLD_OUT)));
		assertThat(redis.members(COUPON)).hasSize(total);
		assertThat(redis.contents()).extractingByKeys("pending", "publish-due")
			.allSatisfy(entries -> assertThat((Map<?, ?>)entries).hasSize(total));
	}

	private CouponIssueJudgment issueAt(Instant now, long memberId) {
		return new CouponIssuanceStore(client, "local now = " + micros(now) + "\n").issue(COUPON, memberId);
	}

	private CouponIssueJudgment issueOf(long couponId) {
		return new CouponIssuanceStore(client, "local now = " + micros(NOW) + "\n").issue(couponId, MEMBER);
	}

	private void assertRejected(Instant now, long memberId, Result expected) {
		Map<String, Object> before = contentsWithoutStops();

		assertThat(issueAt(now, memberId))
			.isEqualTo(new CouponIssueJudgment(expected, now, Optional.empty()));

		assertThat(contentsWithoutStops()).as("a rejected request must not change anything").isEqualTo(before);
	}

	// 멈춘 원인은 거절하면서 남기는 유일한 값, 규칙은 CouponIssuanceStopScriptIntegrationTest에서 확인
	private Map<String, Object> contentsWithoutStops() {
		Map<String, Object> contents = redis.contents();
		contents.remove("stops");
		return contents;
	}
}
