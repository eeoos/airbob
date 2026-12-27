package kr.kro.airbob.core.domain.coupon.redis;

import static kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture.micros;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.spy;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.script.RedisScript;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;
import kr.kro.airbob.testsupport.CouponRedisContainer;

@Tag("context")
@DisplayName("쿠폰 캠페인 설정 스크립트")
class CouponCampaignScriptIntegrationTest {

	private static final long COUPON = 7;
	private static final long OTHER_COUPON = 8;
	private static final long MEMBER = 100;
	private static final Instant START = Instant.parse("2026-12-23T03:00:00.123456Z");
	private static final Instant END = START.plus(Duration.ofHours(1));
	private static final Instant BEFORE_START = START.minusNanos(1_000);
	private static final CouponIssuanceTerms TERMS = new CouponIssuanceTerms(COUPON, 10, START, END);

	private CouponRedisFixture redis;
	private CouponRedisClient client;

	@BeforeEach
	void connect() {
		redis = new CouponRedisFixture(CouponRedisContainer.shared());
		redis.clear();
		client = new CouponRedisConfiguration().couponRedisClient(CouponRedisContainer.shared().properties());
		redis.markReady();
	}

	@AfterEach
	void disconnect() {
		client.destroy();
		redis.close();
	}

	@Nested
	@DisplayName("닫기")
	class CloseTest {

		@Test
		@DisplayName("발급 정보가 없는 시작 전 캠페인은 닫힌 채 새로 만든다")
		void createsClosedCampaignBeforeStart() {
			assertThat(storeAt(BEFORE_START).close(TERMS)).isEqualTo(new CouponCampaignClosing(false, false));

			assertThat(redis.contents()).isEqualTo(Map.of("ready", "1", "closed", Set.of("7"), "campaign:7",
				Map.of("total", "10", "start", micros(START), "end", micros(END), "last", "0", "unsaved", "0",
					"closed", redis.campaign(COUPON).get("closed"))));
		}

		@Test
		@DisplayName("발급 정보가 있으면 닫기만 하고 설정과 발급 기록은 그대로 둔다")
		void onlyClosesExistingCampaign() {
			redis.createCampaign(COUPON, 5, START, END);
			storeAt(START).issue(COUPON, MEMBER);
			Map<String, String> before = redis.campaign(COUPON);

			storeAt(START).close(TERMS);

			assertThat(redis.campaign(COUPON)).containsAllEntriesOf(before).containsKey("closed")
				.hasSize(before.size() + 1);
			assertThat(redis.members(COUPON)).hasSize(1);
		}

		@Test
		@DisplayName("시작 시각 정각부터 시작된 것으로 알린다")
		void reportsStartedFromTheExactStart() {
			redis.createCampaign(COUPON, 10, START, END);

			assertThat(storeAt(BEFORE_START).close(TERMS)).isEqualTo(new CouponCampaignClosing(false, false));
			assertThat(storeAt(START).close(TERMS)).isEqualTo(new CouponCampaignClosing(true, false));
		}

		@Test
		@DisplayName("시작 여부는 Redis에 남은 옛 시각이 아니라 넘겨받은 DB 값으로 판단한다")
		void judgesStartByTheGivenTerms() {
			// 시작을 늦춘 수정이 DB에는 남고 Redis를 맞추기 전에 실패한 상태
			redis.createCampaign(COUPON, 10, START.minusSeconds(60), END);
			redis.changeCampaign(COUPON, "closed", "1");

			assertThat(storeAt(BEFORE_START).close(TERMS)).isEqualTo(new CouponCampaignClosing(false, false));
		}

		@Test
		@DisplayName("저장되기 전의 발급도 있는 것으로 알리고, 닫은 뒤에는 새로 발급하지 않는다")
		void reportsIssueThatIsNotSavedYet() {
			redis.createCampaign(COUPON, 10, START, END);
			storeAt(START).issue(COUPON, MEMBER);

			assertThat(storeAt(START).close(TERMS)).isEqualTo(new CouponCampaignClosing(true, true));

			assertThat(storeAt(START).issue(COUPON, MEMBER + 1).result()).isEqualTo(Result.CLOSED);
		}

		@Test
		@DisplayName("시작된 캠페인의 발급 정보가 없으면 새로 만들지 않아, 이미 준 번호를 다시 주지 않는다")
		void doesNotCreateCampaignAfterStart() {
			assertThat(storeAt(START).close(TERMS)).isEqualTo(new CouponCampaignClosing(true, false));

			assertThat(redis.contents()).isEqualTo(Map.of("ready", "1"));
		}

		@Test
		@DisplayName("닫힌 캠페인만 닫힌 목록에 있다")
		void listsOnlyClosedCampaigns() {
			redis.createCampaign(OTHER_COUPON, 10, START, END);

			storeAt(BEFORE_START).close(TERMS);

			assertThat(storeAt(BEFORE_START).readClosed()).containsExactly(COUPON);
		}
	}

	@Nested
	@DisplayName("맞춰 열기")
	class OpenTest {

		@Test
		@DisplayName("넘겨받은 총수량과 기간으로 바꾸고 열며, 발급 기록은 그대로 둔다")
		void opensWithTheGivenTerms() {
			redis.createCampaign(COUPON, 5, START.minusSeconds(60), END.plusSeconds(60));
			storeAt(START).issue(COUPON, MEMBER);
			storeAt(START).close(TERMS);

			storeAt(START).open(TERMS, false);

			assertThat(redis.campaign(COUPON)).isEqualTo(Map.of("total", "10", "start", micros(START), "end",
				micros(END), "last", "1", "unsaved", "1"));
			assertThat(redis.contents()).containsEntry("ends", Map.of("7", micros(END))).doesNotContainKey("closed");
			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(storeAt(START).issue(COUPON, MEMBER + 1).result()).isEqualTo(Result.CONFIRMED);
		}

		@Test
		@DisplayName("이벤트를 끈 채 맞추면 기록을 둔 채 종료로 답하고, 켠 채 다시 맞추면 받은 회원과 번호를 이어서 발급한다")
		void continuesIssuanceAfterSuspension() {
			redis.createCampaign(COUPON, 10, START, END);
			storeAt(START).issue(COUPON, MEMBER);
			Map<String, String> issued = redis.campaign(COUPON);

			storeAt(START).close(TERMS);
			storeAt(START).open(TERMS, true);

			assertThat(redis.campaign(COUPON)).containsAllEntriesOf(issued).containsEntry("suspended", "1")
				.doesNotContainKey("closed");
			assertThat(storeAt(START).readClosed()).isEmpty();
			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.ENDED);
			assertThat(storeAt(START).issue(COUPON, MEMBER + 1).result()).isEqualTo(Result.ENDED);

			storeAt(START).close(TERMS);
			storeAt(START).open(TERMS, false);

			assertThat(redis.campaign(COUPON)).isEqualTo(issued);
			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(storeAt(START).issue(COUPON, MEMBER + 1).issueId().orElseThrow().issueNumber()).isEqualTo(2);
		}

		@Test
		@DisplayName("응답을 받지 못한 열기가 이벤트를 끈 뒤에야 실행되면 아무것도 바꾸지 않아, 꺼진 채 발급하지 않는다")
		void ignoresDelayedOpeningAfterSuspension() {
			redis.createCampaign(COUPON, 10, START, END);
			storeAt(START).close(TERMS);
			Runnable delayedOpening = sendWithoutReply(CouponIssuanceScripts.OPEN, store -> store.open(TERMS, false));
			storeAt(START).close(TERMS);
			storeAt(START).open(TERMS, true);
			Map<String, Object> suspended = redis.contents();

			delayedOpening.run();

			assertThat(redis.contents()).isEqualTo(suspended);
			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.ENDED);
		}

		@Test
		@DisplayName("응답을 받지 못한 열기가 다시 닫은 뒤에 실행되면 닫힌 채 두고, 다시 맞추면 열린다")
		void keepsClosedAgainstDelayedOpening() {
			redis.createCampaign(COUPON, 10, START, END);
			storeAt(START).close(TERMS);
			Runnable delayedOpening = sendWithoutReply(CouponIssuanceScripts.OPEN, store -> store.open(TERMS, false));
			storeAt(START).close(TERMS);

			delayedOpening.run();

			assertThat(storeAt(START).readClosed()).containsExactly(COUPON);
			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.CLOSED);
			storeAt(START).open(TERMS, false);
			assertThat(storeAt(START).readClosed()).isEmpty();
			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.CONFIRMED);
		}

		@Test
		@DisplayName("닫은 뒤 발급 정보가 사라졌으면 빈 정보로 열지 않는다")
		void doesNotCreateCampaign() {
			storeAt(BEFORE_START).close(TERMS);
			redis.clear();
			redis.markReady();

			storeAt(START).open(TERMS, false);

			assertThat(redis.contents()).isEqualTo(Map.of("ready", "1"));
		}
	}

	@Nested
	@DisplayName("재건 끝내기")
	class FinishLoadingTest {

		@Test
		@DisplayName("이벤트가 꺼진 캠페인은 기록을 되살려도 종료로 답하고, 켠 채 맞추면 되살린 회원과 번호를 이어서 발급한다")
		void restoresSuspendedCampaign() {
			CouponRebuildStore rebuildStore = new CouponRebuildStore(client);
			rebuildStore.startLoading(COUPON);
			rebuildStore.loadIssues(COUPON, List.of(new CouponIssueId(COUPON, MEMBER, 1, START)), true);

			rebuildStore.finishLoading(TERMS, true, 1, 0, 1);

			assertThat(redis.campaign(COUPON)).isEqualTo(Map.of("total", "10", "start", micros(START), "end",
				micros(END), "last", "1", "unsaved", "0", "suspended", "1"));
			assertThat(storeAt(START).issue(COUPON, MEMBER + 1).result()).isEqualTo(Result.ENDED);

			storeAt(START).close(TERMS);
			storeAt(START).open(TERMS, false);

			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.ALREADY_ISSUED);
			assertThat(storeAt(START).issue(COUPON, MEMBER + 1).issueId().orElseThrow().issueNumber()).isEqualTo(2);
		}
	}

	@Nested
	@DisplayName("키 지우기")
	class RemoveTest {

		@Test
		@DisplayName("그 캠페인의 키와 목록 항목만 모두 지우고, 다시 지워도 같다")
		void removesOnlyTheCampaign() {
			for (long couponId : new long[] {COUPON, OTHER_COUPON}) {
				redis.createCampaign(couponId, 10, START, END);
				storeAt(START).issue(couponId, MEMBER);
				redis.addReturned(couponId, 5);
				CouponIssuanceTerms terms = new CouponIssuanceTerms(couponId, 10, START, END);
				storeAt(START).close(terms);
				storeAt(START).open(terms, false);
				storeAt(START).close(terms);
			}

			storeAt(START).remove(COUPON);
			storeAt(START).remove(COUPON);

			// 저장 대기는 캠페인 키가 없어도 끝까지 발행해야 하므로 유지
			assertThat(redis.contents()).containsOnlyKeys("ready", "campaign:8", "campaign:8:members",
				"campaign:8:returned", "closed", "ends", "pending", "publish-due");
			assertThat(redis.contents()).containsEntry("closed", Set.of("8")).containsEntry("ends",
				Map.of("8", micros(END)));
			assertThat(redis.waiting("pending")).hasSize(2);
		}

		@Test
		@DisplayName("응답을 받지 못한 제거가 캠페인을 다시 닫거나 연 뒤에야 실행되면 아무것도 지우지 않아, 이어서 발급한다")
		void ignoresDelayedRemovalAfterTheNextClosing() {
			storeAt(BEFORE_START).close(TERMS);
			Runnable delayedRemoval = sendWithoutReply(CouponIssuanceScripts.REMOVE, store -> store.remove(COUPON));

			storeAt(BEFORE_START).close(TERMS);
			Map<String, Object> closed = redis.contents();
			delayedRemoval.run();
			assertThat(redis.contents()).isEqualTo(closed);

			storeAt(BEFORE_START).open(TERMS, false);
			delayedRemoval.run();
			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.CONFIRMED);
		}

		@Test
		@DisplayName("발급 정보가 없을 때 보낸 제거가 캠페인을 다시 만들어 연 뒤에 실행돼도 지우지 않는다")
		void ignoresRemovalSentWithoutCampaign() {
			Runnable delayedRemoval = sendWithoutReply(CouponIssuanceScripts.REMOVE, store -> store.remove(COUPON));
			storeAt(BEFORE_START).close(TERMS);
			storeAt(BEFORE_START).open(TERMS, false);

			delayedRemoval.run();

			assertThat(storeAt(START).issue(COUPON, MEMBER).result()).isEqualTo(Result.CONFIRMED);
		}
	}

	@Nested
	@DisplayName("종료 뒤 정리")
	class RemoveEndedTest {

		@BeforeEach
		void openCampaign() {
			storeAt(BEFORE_START).close(TERMS);
			storeAt(BEFORE_START).open(TERMS, false);
		}

		@Test
		@DisplayName("종료 시각 정각부터 지우고, 발급 중인 캠페인과 다른 기록은 그대로 둔다")
		void removesOnlyEndedCampaign() {
			CouponIssuanceTerms other = new CouponIssuanceTerms(OTHER_COUPON, 10, START, END.plusSeconds(1));
			storeAt(BEFORE_START).close(other);
			storeAt(BEFORE_START).open(other, false);
			storeAt(START).issue(OTHER_COUPON, MEMBER);
			Map<String, Object> withoutEndedCampaign = redis.contents();
			withoutEndedCampaign.remove("campaign:7");
			withoutEndedCampaign.put("ends", Map.of("8", micros(END.plusSeconds(1))));
			storeAt(START).markSaved(List.of(storeAt(START).issue(COUPON, MEMBER).issueId().orElseThrow()));
			redis.addReturned(COUPON, 1);

			storeAt(END.minusNanos(1_000)).removeEnded();
			assertThat(redis.campaign(COUPON)).isNotEmpty();
			storeAt(END).removeEnded();

			assertThat(redis.contents()).isEqualTo(withoutEndedCampaign);
		}

		@Test
		@DisplayName("저장을 기다리는 발급이 있으면 남기고, 저장되면 지운다")
		void keepsCampaignUntilIssueIsSaved() {
			CouponIssueId issueId = storeAt(START).issue(COUPON, MEMBER).issueId().orElseThrow();

			storeAt(END).removeEnded();
			assertThat(storeAt(END).find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.SAVING);
			storeAt(END).markSaved(List.of(issueId));
			storeAt(END).removeEnded();

			assertThat(redis.contents()).isEqualTo(Map.of("ready", "1"));
		}

		@Test
		@DisplayName("격리된 발급이 있으면 남기고, 취소하면 지운다")
		void keepsCampaignUntilQuarantineIsSettled() {
			CouponIssueId issueId = storeAt(START).issue(COUPON, MEMBER).issueId().orElseThrow();
			storeAt(START).quarantine(issueId);

			storeAt(END).removeEnded();
			assertThat(storeAt(END).find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.SAVING);
			storeAt(END).cancel(List.of(issueId), true);
			storeAt(END).removeEnded();

			assertThat(redis.contents()).isEqualTo(Map.of("ready", "1"));
		}

		@Test
		@DisplayName("남겨 둔 캠페인이 있어도 다른 종료된 캠페인은 지운다")
		void removesOthersBesideKeptCampaign() {
			CouponIssuanceTerms other = new CouponIssuanceTerms(OTHER_COUPON, 10, START, END.plusSeconds(1));
			storeAt(BEFORE_START).close(other);
			storeAt(BEFORE_START).open(other, false);
			storeAt(START).issue(COUPON, MEMBER);

			storeAt(END.plusSeconds(1)).removeEnded();

			assertThat(redis.campaign(COUPON)).isNotEmpty();
			assertThat(redis.campaign(OTHER_COUPON)).isEmpty();
			assertThat(redis.ends()).containsOnlyKeys("7");
		}

		@Test
		@DisplayName("기간을 늦추다 닫힌 채 옛 종료 시각이 지나도 남겨, 다시 열리면 새 기간에 발급하고 새 종료 시각에 지운다")
		void keepsClosedCampaignUntilReopened() {
			Instant newStart = END.plus(Duration.ofHours(1));
			Instant newEnd = newStart.plus(Duration.ofHours(1));
			storeAt(BEFORE_START).close(TERMS);

			storeAt(END).removeEnded();
			storeAt(END).open(new CouponIssuanceTerms(COUPON, 10, newStart, newEnd), false);

			CouponIssueJudgment judgment = storeAt(newStart).issue(COUPON, MEMBER);
			assertThat(judgment.result()).isEqualTo(Result.CONFIRMED);
			storeAt(newStart).markSaved(List.of(judgment.issueId().orElseThrow()));
			storeAt(newEnd).removeEnded();
			assertThat(redis.contents()).isEqualTo(Map.of("ready", "1"));
		}
	}

	/** 보냈지만 응답을 받지 못한 명령, 반환한 명령을 부를 때 Redis에서 실행됨 */
	private Runnable sendWithoutReply(String script, Consumer<CouponIssuanceStore> command) {
		AtomicReference<Runnable> delayed = new AtomicReference<>();
		CouponRedisClient unanswered = spy(client);
		willAnswer(call -> {
			Object[] arguments = call.getArguments();
			delayed.set(() -> client.execute(call.<RedisScript<?>>getArgument(0), call.getArgument(1),
				Arrays.copyOfRange(arguments, 2, arguments.length, String[].class)));
			throw new CouponRedisOutcomeUnknownException(null);
		}).given(unanswered).execute(isScript(script), anyList(), any(String[].class));

		assertThatThrownBy(() -> command.accept(new CouponIssuanceStore(unanswered)))
			.isInstanceOf(CouponRedisOutcomeUnknownException.class);
		return delayed.get();
	}

	private RedisScript<Object> isScript(String script) {
		return argThat(sent -> sent != null && sent.getScriptAsString().equals(script));
	}

	private CouponIssuanceStore storeAt(Instant now) {
		return new CouponIssuanceStore(client, "local now = " + micros(now) + "\n");
	}
}
