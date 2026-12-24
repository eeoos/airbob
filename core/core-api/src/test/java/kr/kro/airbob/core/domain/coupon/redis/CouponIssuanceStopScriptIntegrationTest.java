package kr.kro.airbob.core.domain.coupon.redis;

import static kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture.micros;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.testsupport.CouponRedisContainer;

@Tag("context")
@DisplayName("쿠폰 발급이 멈춘 원인 스크립트")
class CouponIssuanceStopScriptIntegrationTest {

	private static final long COUPON = 7;
	private static final long MISSING_COUPON = 8;
	private static final long MEMBER = 100;
	private static final Instant NOW = Instant.parse("2026-12-23T03:00:00.123456Z");
	private static final Instant LATER = NOW.plusSeconds(5);
	private static final Instant END = NOW.plus(Duration.ofHours(1));
	private static final Duration ONE_MICRO = Duration.ofNanos(1_000);
	private static final String WAITING = "7:1:1:1";
	private static final CouponIssuanceStop RECORDS_LOST = new CouponIssuanceStop(
		CouponIssuanceStopCause.RECORDS_LOST, Optional.empty(), NOW);
	private static final CouponIssuanceStop SAVE_DELAYED = new CouponIssuanceStop(
		CouponIssuanceStopCause.SAVE_DELAYED, Optional.empty(), NOW);
	private static final CouponIssuanceStop CAMPAIGN_MISSING = new CouponIssuanceStop(
		CouponIssuanceStopCause.CAMPAIGN_RECORDS_MISSING, Optional.of(MISSING_COUPON), NOW);

	private CouponRedisFixture redis;
	private CouponRedisClient client;

	@BeforeEach
	void openCampaign() {
		redis = new CouponRedisFixture(CouponRedisContainer.shared());
		redis.clear();
		client = new CouponRedisConfiguration().couponRedisClient(CouponRedisContainer.shared().properties());
		redis.markReady();
		redis.createCampaign(COUPON, 10, NOW.minus(Duration.ofHours(1)), END);
	}

	@AfterEach
	void disconnect() {
		client.destroy();
		redis.close();
	}

	@Nested
	@DisplayName("기록")
	class RecordTest {

		@Test
		@DisplayName("발급 요청이 기록 유실을 만나면 처음 만난 시각만 남긴다")
		void recordsLostRecordsOnce() {
			redis.deleteReady();

			storeAt(NOW).issue(COUPON, MEMBER);
			storeAt(LATER).issue(COUPON, MEMBER);

			assertThat(redis.stops()).isEqualTo(Map.of("RECORDS_LOST", micros(NOW) + ":N:"));
		}

		@Test
		@DisplayName("발급 요청이 저장 지연을 만나면 처음 만난 시각만 남긴다")
		void recordsSaveDelayOnce() {
			redis.addPending(WAITING, NOW.minusSeconds(31));

			storeAt(NOW).issue(COUPON, MEMBER);
			storeAt(LATER).issue(COUPON, MEMBER);

			assertThat(redis.stops()).isEqualTo(Map.of("SAVE_DELAYED", micros(NOW) + ":N:"));
		}

		@Test
		@DisplayName("발급 정보가 없는 캠페인은 캠페인마다 처음 만난 시각만 남긴다")
		void recordsEachMissingCampaignOnce() {
			storeAt(NOW).recordCampaignMissing(MISSING_COUPON, END);
			storeAt(LATER).recordCampaignMissing(MISSING_COUPON, END);
			storeAt(LATER).recordCampaignMissing(9, END);

			assertThat(redis.stops()).isEqualTo(Map.of(
				"CAMPAIGN_RECORDS_MISSING:8", micros(NOW) + ":N:" + micros(END),
				"CAMPAIGN_RECORDS_MISSING:9", micros(LATER) + ":N:" + micros(END)));
		}

		@Test
		@DisplayName("그사이 발급 정보가 되살아났거나 기록을 통째로 잃었으면 캠페인 원인을 남기지 않는다")
		void doesNotRecordCampaignRestoredMeanwhile() {
			storeAt(NOW).recordCampaignMissing(COUPON, END);
			redis.deleteReady();
			storeAt(NOW).recordCampaignMissing(MISSING_COUPON, END);

			assertThat(redis.stops()).isEmpty();
		}
	}

	@Nested
	@DisplayName("감시")
	class ObserveTest {

		@Test
		@DisplayName("발급 요청이 없어도 기록 유실과 저장 지연을 찾아 남긴다")
		void findsStopsWithoutRequests() {
			redis.deleteReady();
			redis.addPending(WAITING, NOW.minusSeconds(30).minus(ONE_MICRO));

			assertThat(storeAt(NOW).observeStops()).containsExactlyInAnyOrder(RECORDS_LOST, SAVE_DELAYED);
			assertThat(redis.stops()).containsOnlyKeys("RECORDS_LOST", "SAVE_DELAYED");
		}

		@Test
		@DisplayName("가장 오래된 저장 대기가 정확히 30초면 멈춘 것이 아니다")
		void ignoresPendingOfExactlyThirtySeconds() {
			redis.addPending(WAITING, NOW.minusSeconds(30));

			assertThat(storeAt(NOW).observeStops()).isEmpty();
			assertThat(redis.stops()).isEmpty();
		}

		@Test
		@DisplayName("알림을 남겼다고 표시할 때까지 같은 원인을 처음 시각 그대로 돌려준다")
		void returnsStopUntilAlerted() {
			redis.deleteReady();
			storeAt(NOW).observeStops();

			assertThat(storeAt(LATER).observeStops()).containsExactly(RECORDS_LOST);
			storeAt(LATER).markStopsAlerted(List.of(RECORDS_LOST));

			assertThat(storeAt(LATER).observeStops()).isEmpty();
			assertThat(redis.stops()).isEqualTo(Map.of("RECORDS_LOST", micros(NOW) + ":A:"));
		}

		@Test
		@DisplayName("풀린 원인도 알림을 남길 때까지 돌려주고, 남긴 뒤에 지운다")
		void keepsResolvedStopUntilAlerted() {
			redis.addPending(WAITING, NOW.minusSeconds(31));
			storeAt(NOW).issue(COUPON, MEMBER);
			storeAt(NOW).markSaved(List.of(CouponIssueId.from(WAITING)));

			assertThat(storeAt(LATER).observeStops()).containsExactly(SAVE_DELAYED);
			storeAt(LATER).markStopsAlerted(List.of(SAVE_DELAYED));

			assertThat(storeAt(LATER).observeStops()).isEmpty();
			assertThat(redis.stops()).isEmpty();
		}

		@Test
		@DisplayName("캠페인 원인은 발급 정보가 되살아나거나 발급이 끝나면 풀린 것으로 본다")
		void resolvesCampaignWhenRestoredOrEnded() {
			storeAt(NOW).recordCampaignMissing(MISSING_COUPON, END);
			storeAt(NOW).markStopsAlerted(List.of(CAMPAIGN_MISSING));

			storeAt(END.minus(ONE_MICRO)).observeStops();
			assertThat(redis.stops()).containsOnlyKeys("CAMPAIGN_RECORDS_MISSING:8");
			storeAt(END).observeStops();
			assertThat(redis.stops()).isEmpty();

			storeAt(NOW).recordCampaignMissing(MISSING_COUPON, END);
			storeAt(NOW).markStopsAlerted(List.of(CAMPAIGN_MISSING));
			redis.createCampaign(MISSING_COUPON, 10, NOW, END);
			storeAt(NOW).observeStops();
			assertThat(redis.stops()).isEmpty();
		}

		@Test
		@DisplayName("알림을 남기는 사이 같은 원인이 새로 시작됐으면 새 원인은 알림을 남긴 것으로 표시하지 않는다")
		void doesNotMarkNewerStop() {
			redis.deleteReady();
			storeAt(LATER).observeStops();

			storeAt(LATER).markStopsAlerted(List.of(RECORDS_LOST, SAVE_DELAYED));

			assertThat(redis.stops()).isEqualTo(Map.of("RECORDS_LOST", micros(LATER) + ":N:"));
		}
	}

	@Test
	@DisplayName("30초를 넘긴 저장 대기만 오래된 순서로 정한 수까지 읽는다")
	void readsOverduePendingFromTheOldest() {
		redis.addPending("7:3:3:3", NOW.minusSeconds(30));
		redis.addPending("7:2:2:2", NOW.minusSeconds(31));
		redis.addPending("7:1:1:1", NOW.minusSeconds(32));

		assertThat(storeAt(NOW).readOverduePending(10)).extracting(CouponIssueId::memberId).containsExactly(1L, 2L);
		assertThat(storeAt(NOW).readOverduePending(1)).extracting(CouponIssueId::memberId).containsExactly(1L);
	}

	@Test
	@DisplayName("저장 대기 수와 가장 오래 기다린 시간을 읽고, 기다리는 발급이 없으면 둘 다 0이다")
	void readsPendingState() {
		assertThat(storeAt(NOW).readPending()).isEqualTo(new CouponPendingIssues(0, Duration.ZERO));

		redis.addPending("7:2:2:2", NOW.minusSeconds(3));
		redis.addPending("7:1:1:1", NOW.minusSeconds(40).minus(ONE_MICRO));

		assertThat(storeAt(NOW).readPending())
			.isEqualTo(new CouponPendingIssues(2, Duration.ofSeconds(40).plus(ONE_MICRO)));
	}

	private CouponIssuanceStore storeAt(Instant now) {
		return new CouponIssuanceStore(client, "local now = " + micros(now) + "\n");
	}
}
