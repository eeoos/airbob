package kr.kro.airbob.core.domain.coupon.redis;

import static kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture.micros;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.testsupport.CouponRedisContainer;

@Tag("context")
@DisplayName("쿠폰 발급 뒤 스크립트")
class CouponIssueFollowUpScriptIntegrationTest {

	private static final long COUPON = 7;
	private static final long OTHER_COUPON = 8;
	private static final long MEMBER = 100;
	private static final long OTHER_MEMBER = 101;
	private static final int TOTAL = 1_000;
	private static final Instant NOW = Instant.parse("2026-12-23T03:00:00.123456Z");
	private static final Instant LATER = NOW.plusSeconds(1);

	private CouponRedisFixture redis;
	private CouponRedisClient client;
	private CouponIssuanceStore store;

	@BeforeEach
	void openCampaigns() {
		redis = new CouponRedisFixture(CouponRedisContainer.shared());
		redis.clear();
		client = new CouponRedisConfiguration().couponRedisClient(CouponRedisContainer.shared().properties());
		store = new CouponIssuanceStore(client);
		redis.markReady();
		for (long couponId : List.of(COUPON, OTHER_COUPON)) {
			redis.createCampaign(couponId, TOTAL, NOW.minus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(1)));
		}
	}

	@AfterEach
	void disconnect() {
		client.destroy();
		redis.close();
	}

	@Nested
	@DisplayName("다시 발행할 발급")
	class PublishDueTest {

		@Test
		@DisplayName("확정하고 15초가 된 발급부터 오래된 순서로 읽는다")
		void readsIssuesFifteenSecondsAfterConfirmation() {
			CouponIssueId first = issue(COUPON, MEMBER, NOW);
			CouponIssueId second = issue(OTHER_COUPON, MEMBER, NOW.plusNanos(1_000));

			assertThat(storeAt(NOW.plusSeconds(15).minusNanos(1_000)).readPublishDue(10)).isEmpty();
			assertThat(storeAt(NOW.plusSeconds(15)).readPublishDue(10)).containsExactly(first);
			assertThat(storeAt(NOW.plusSeconds(16)).readPublishDue(10)).containsExactly(first, second);
			assertThat(storeAt(NOW.plusSeconds(16)).readPublishDue(1)).containsExactly(first);
		}

		@Test
		@DisplayName("미루면 그때부터 5분 뒤에 다시 읽힌다")
		void readsPostponedIssueAfterFiveMinutes() {
			CouponIssueId issueId = issue(COUPON, MEMBER, NOW);
			Instant published = NOW.plusSeconds(20);

			storeAt(published).postponePublish(List.of(issueId));

			assertThat(storeAt(published.plusSeconds(300).minusNanos(1_000)).readPublishDue(10)).isEmpty();
			assertThat(storeAt(published.plusSeconds(300)).readPublishDue(10)).containsExactly(issueId);
			assertThat(redis.waiting("pending")).containsExactly(issueId.toValue());
		}

		@Test
		@DisplayName("발행하는 사이 저장된 발급은 미뤄도 다시 발행 대상이 되지 않는다")
		void doesNotRestoreIssueSavedMeanwhile() {
			CouponIssueId issueId = issue(COUPON, MEMBER, NOW);
			store.markSaved(List.of(issueId));

			storeAt(NOW).postponePublish(List.of(issueId));

			assertNotWaiting();
		}

		private CouponIssuanceStore storeAt(Instant now) {
			return new CouponIssuanceStore(client, "local now = " + micros(now) + "\n");
		}
	}

	@Nested
	@DisplayName("저장됨 표시")
	class MarkSavedTest {

		@Test
		@DisplayName("여러 캠페인의 발급을 한 번에 저장됨으로 바꾸고 저장 대기에서 지운다")
		void marksIssuesOfSeveralCampaigns() {
			CouponIssueId first = issue(COUPON, MEMBER, NOW);
			CouponIssueId second = issue(OTHER_COUPON, MEMBER, NOW);
			CouponIssueId waiting = issue(COUPON, OTHER_MEMBER, NOW);

			store.markSaved(List.of(first, second));

			assertThat(redis.members(COUPON)).containsExactlyInAnyOrder(
				"1:" + micros(NOW) + ":S", "2:" + micros(NOW) + ":U");
			assertThat(redis.members(OTHER_COUPON)).containsExactly("1:" + micros(NOW) + ":S");
			assertThat(redis.campaign(COUPON)).containsEntry("unsaved", "1").containsEntry("last", "2");
			assertThat(redis.campaign(OTHER_COUPON)).containsEntry("unsaved", "0");
			assertWaiting(waiting);
		}

		@Test
		@DisplayName("같은 발급이 한 묶음에 두 번 있거나 다시 표시해도 결과가 같다")
		void isIdempotent() {
			CouponIssueId saved = issue(COUPON, MEMBER, NOW);
			issue(COUPON, OTHER_MEMBER, NOW);

			store.markSaved(List.of(saved, saved));
			Map<String, Object> once = redis.contents();
			store.markSaved(List.of(saved));

			assertThat(redis.campaign(COUPON)).containsEntry("unsaved", "1");
			assertThat(redis.contents()).isEqualTo(once);
		}

		@Test
		@DisplayName("저장됨으로 바뀌었는데 저장 대기에 남은 발급은 대기에서만 지운다")
		void clearsLeftoverPending() {
			CouponIssueId saved = issue(COUPON, MEMBER, NOW);
			store.markSaved(List.of(saved));
			Map<String, Object> expected = redis.contents();
			redis.addPending(saved.toValue(), NOW);

			store.markSaved(List.of(saved));

			assertThat(redis.contents()).isEqualTo(expected);
		}

		@Test
		@DisplayName("같은 회원이 취소 뒤 같은 번호로 다시 받은 발급은 이전 식별자로 바꾸지 않는다")
		void leavesNewerIssueOfTheSameMember() {
			CouponIssueId canceled = issue(COUPON, MEMBER, NOW);
			store.cancel(List.of(canceled), true);
			CouponIssueId current = issue(COUPON, MEMBER, LATER);
			Map<String, Object> before = redis.contents();

			store.markSaved(List.of(canceled));

			assertThat(current.issueNumber()).isEqualTo(canceled.issueNumber());
			assertThat(redis.contents()).isEqualTo(before);
		}

		@Test
		@DisplayName("발급 정보를 지운 캠페인의 정보를 새로 만들지 않는다")
		void doesNotCreateCampaign() {
			CouponIssueId saved = issue(COUPON, MEMBER, NOW);
			redis.deleteCampaign(COUPON);

			store.markSaved(List.of(saved));

			assertThat(redis.campaign(COUPON)).isEmpty();
			assertNotWaiting();
		}

		@Test
		@DisplayName("1,000건을 한 번에 표시한다")
		void marksOneThousandIssues() {
			List<CouponIssueId> issueIds = LongStream.rangeClosed(1, 1_000)
				.mapToObj(memberId -> issue(COUPON, memberId, NOW)).toList();

			store.markSaved(issueIds);

			assertThat(redis.members(COUPON)).hasSize(1_000).allMatch(record -> record.endsWith(":S"));
			assertThat(redis.campaign(COUPON)).containsEntry("unsaved", "0");
			assertNotWaiting();
		}
	}

	@Nested
	@DisplayName("격리 표시")
	class QuarantineTest {

		@Test
		@DisplayName("저장 대기에서만 지우고 회원 기록과 번호, 저장 안 된 수는 그대로 두며, 다시 해도 같다")
		void removesOnlyFromPending() {
			CouponIssueId quarantined = issue(COUPON, MEMBER, NOW);
			CouponIssueId waiting = issue(COUPON, OTHER_MEMBER, NOW);

			store.quarantine(quarantined);
			Map<String, Object> once = redis.contents();
			store.quarantine(quarantined);

			assertWaiting(waiting);
			assertThat(redis.members(COUPON)).containsExactlyInAnyOrder(
				"1:" + micros(NOW) + ":U", "2:" + micros(NOW) + ":U");
			assertThat(redis.campaign(COUPON)).containsEntry("last", "2").containsEntry("unsaved", "2");
			assertThat(redis.contents()).isEqualTo(once);
		}

		@Test
		@DisplayName("같은 회원이 같은 번호로 다시 받은 발급은 저장 대기에 그대로 둔다")
		void leavesNewerIssueOfTheSameMember() {
			CouponIssueId canceled = issue(COUPON, MEMBER, NOW);
			store.cancel(List.of(canceled), true);
			CouponIssueId current = issue(COUPON, MEMBER, LATER);

			store.quarantine(canceled);

			assertWaiting(current);
		}
	}

	@Nested
	@DisplayName("발급 취소")
	class CancelTest {

		@Test
		@DisplayName("회원 기록을 지우고 번호를 돌려주며 저장 대기에서도 지운다")
		void removesTheIssueAndReturnsItsNumber() {
			CouponIssueId canceled = issue(COUPON, MEMBER, NOW);
			CouponIssueId waiting = issue(COUPON, OTHER_MEMBER, NOW);

			store.cancel(List.of(canceled), true);

			assertThat(redis.members(COUPON)).containsExactly("2:" + micros(NOW) + ":U");
			assertThat(redis.campaign(COUPON)).containsEntry("last", "2").containsEntry("unsaved", "1");
			assertThat(redis.returned(COUPON)).containsExactly("1");
			assertWaiting(waiting);
			assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.NOT_ISSUED);
		}

		@Test
		@DisplayName("발급 정보를 지운 캠페인의 정보를 새로 만들지 않고 번호도 돌려주지 않는다")
		void doesNotCreateCampaign() {
			CouponIssueId canceled = issue(COUPON, MEMBER, NOW);
			redis.deleteCampaign(COUPON);

			store.cancel(List.of(canceled), true);

			assertThat(redis.members(COUPON)).isEmpty();
			assertThat(redis.campaign(COUPON)).isEmpty();
			assertThat(redis.returned(COUPON)).isEmpty();
			assertNotWaiting();
		}

		@Test
		@DisplayName("돌려준 번호를 다른 회원이 받은 뒤 다시 취소해도 번호를 또 돌려주지 않는다")
		void returnsTheNumberOnlyOnce() {
			CouponIssueId canceled = issue(COUPON, MEMBER, NOW);
			store.cancel(List.of(canceled), true);
			assertThat(issue(COUPON, OTHER_MEMBER, LATER).issueNumber()).isEqualTo(1);
			Map<String, Object> before = redis.contents();

			store.cancel(List.of(canceled), true);

			assertThat(redis.contents()).isEqualTo(before);
		}

		@Test
		@DisplayName("같은 회원이 같은 번호로 다시 받은 발급은 이전 식별자로 취소되지 않는다")
		void leavesNewerIssueOfTheSameMember() {
			CouponIssueId canceled = issue(COUPON, MEMBER, NOW);
			store.cancel(List.of(canceled), true);
			issue(COUPON, MEMBER, LATER);
			Map<String, Object> before = redis.contents();

			store.cancel(List.of(canceled), true);

			assertThat(redis.contents()).isEqualTo(before);
		}

		@Test
		@DisplayName("이미 저장된 발급은 취소하지 않는다")
		void leavesSavedIssue() {
			CouponIssueId saved = issue(COUPON, MEMBER, NOW);
			store.markSaved(List.of(saved));
			Map<String, Object> before = redis.contents();

			store.cancel(List.of(saved), true);

			assertThat(redis.contents()).isEqualTo(before);
		}

		@Test
		@DisplayName("다시 줄 수 없는 번호면 회원 기록만 지우고 번호는 돌려주지 않는다")
		void doesNotReturnUnusableNumber() {
			CouponIssueId canceled = issue(COUPON, MEMBER, NOW);

			store.cancel(List.of(canceled), false);

			assertThat(redis.members(COUPON)).isEmpty();
			assertThat(redis.campaign(COUPON)).containsEntry("unsaved", "0");
			assertThat(redis.returned(COUPON)).isEmpty();
		}

		@Test
		@DisplayName("번호가 겹친 발급을 함께 취소하면, 앞서 지워진 발급이 섞여 있어도 번호를 한 번만 돌려준다")
		void returnsSharedNumberOnce() {
			CouponIssueId removedBefore = issue(COUPON, MEMBER, NOW);
			CouponIssueId sharing = new CouponIssueId(COUPON, OTHER_MEMBER, removedBefore.issueNumber(), NOW);
			CouponIssueId another = new CouponIssueId(COUPON, 3, removedBefore.issueNumber(), NOW);
			redis.addIssue(sharing);
			redis.addIssue(another);
			store.cancel(List.of(removedBefore), false);

			store.cancel(List.of(removedBefore, sharing, another), true);

			assertThat(redis.members(COUPON)).isEmpty();
			assertThat(redis.campaign(COUPON)).containsEntry("unsaved", "0");
			assertThat(redis.returned(COUPON)).containsExactly("1");
			assertNotWaiting();
			assertThat(issue(COUPON, MEMBER, LATER).issueNumber()).isEqualTo(1);
			Map<String, Object> before = redis.contents();

			store.cancel(List.of(removedBefore, sharing, another), true);

			assertThat(redis.contents()).isEqualTo(before);
		}

		@Test
		@DisplayName("총수량과 같은 번호는 돌려주고, 총수량을 넘는 번호는 돌려주지 않는다")
		void returnsNumbersOnlyUpToTotal() {
			redis.changeCampaign(COUPON, "unsaved", "2");
			CouponIssueId lastOne = new CouponIssueId(COUPON, MEMBER, TOTAL, NOW);
			CouponIssueId beyondTotal = new CouponIssueId(COUPON, OTHER_MEMBER, TOTAL + 1, NOW);
			for (CouponIssueId issueId : List.of(lastOne, beyondTotal)) {
				redis.addMember(COUPON, issueId.memberId(), issueId.issueNumber() + ":" + micros(NOW) + ":U");
			}

			store.cancel(List.of(lastOne), true);
			store.cancel(List.of(beyondTotal), true);

			assertThat(redis.returned(COUPON)).containsExactly("1000");
			assertThat(redis.members(COUPON)).isEmpty();
			assertThat(redis.campaign(COUPON)).containsEntry("unsaved", "0");
		}
	}

	@Nested
	@DisplayName("발급 여부 확인")
	class FindTest {

		@Test
		@DisplayName("저장됨, 저장 중, 발급 안 됨을 구분하고 아무것도 바꾸지 않는다")
		void distinguishesIssueStates() {
			store.markSaved(List.of(issue(COUPON, MEMBER, NOW)));
			issue(COUPON, OTHER_MEMBER, NOW);
			Map<String, Object> before = redis.contents();

			assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.SAVED);
			assertThat(store.find(COUPON, OTHER_MEMBER)).isEqualTo(CouponIssueLookup.SAVING);
			assertThat(store.find(COUPON, 999)).isEqualTo(CouponIssueLookup.NOT_ISSUED);
			assertThat(redis.contents()).isEqualTo(before);
		}

		@Test
		@DisplayName("닫힌 캠페인은 기록이 없으면 숨긴 캠페인인지 확인하게 하고, 기록이 있으면 그대로 알린다")
		void distinguishesClosedCampaign() {
			issue(COUPON, MEMBER, NOW);
			redis.changeCampaign(COUPON, "closed", "1");

			assertThat(store.find(COUPON, OTHER_MEMBER)).isEqualTo(CouponIssueLookup.NOT_ISSUED_WHILE_CLOSED);
			assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.SAVING);
		}

		@Test
		@DisplayName("적재 완료 표시가 없으면 기록이 있어도 믿지 않는다")
		void doesNotTrustRecordsWithoutTheReadyMark() {
			issue(COUPON, MEMBER, NOW);
			redis.deleteReady();

			assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.NOT_READY);
			assertThat(store.find(999, MEMBER)).isEqualTo(CouponIssueLookup.NOT_READY);
		}

		@Test
		@DisplayName("발급 정보가 없는 캠페인은 DB로 판정하게 한다")
		void requiresTheDatabaseForCampaignWithoutIssuanceInformation() {
			assertThat(store.find(999, MEMBER)).isEqualTo(CouponIssueLookup.DATABASE_REQUIRED);
		}
	}

	private CouponIssueId issue(long couponId, long memberId, Instant now) {
		return new CouponIssuanceStore(client, "local now = " + micros(now) + "\n").issue(couponId, memberId)
			.issueId().orElseThrow();
	}

	private void assertWaiting(CouponIssueId issueId) {
		assertThat(redis.waiting("pending")).containsExactly(issueId.toValue());
		assertThat(redis.waiting("publish-due")).containsExactly(issueId.toValue());
	}

	private void assertNotWaiting() {
		assertThat(redis.waiting("pending")).isEmpty();
		assertThat(redis.waiting("publish-due")).isEmpty();
	}
}
