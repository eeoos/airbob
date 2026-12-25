package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.Address;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.coupon.CouponWriter;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponEventScheduler;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicyReader;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.testsupport.SharedContainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 앱의 확인 한 번(DailyCouponEventScheduler.openTodayEvent)을 직접 불러 그날 캠페인의 생성·준비·알림을 확인
 * test 프로필에서는 주기 작업이 돌지 않음
 */
@DisplayName("매일 여는 쿠폰 이벤트의 자동 생성·준비·알림 명세의 HTTP·MySQL·Redis 계약")
@Import(DailyCouponEventIntegrationTest.ReservationClockConfiguration.class)
class DailyCouponEventIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final String YESTERDAY = "2026-12-27";
	private static final String TODAY = "2026-12-28";
	private static final String TOMORROW = "2026-12-29";
	private static final String TURN_ON = "{\"enabled\":true}";
	private static final String TURN_OFF = "{\"enabled\":false}";
	private static final long HOST = 30L;

	@Autowired
	private DailyCouponEventScheduler scheduler;
	@MockitoSpyBean
	private DailyCouponPolicyReader policyReader;
	@MockitoSpyBean
	private CouponWriter couponWriter;
	@MockitoSpyBean
	private CouponIssuanceStore store;
	@Autowired
	private AccommodationRepository accommodationRepository;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private ReservationInventoryManager inventoryManager;

	@BeforeEach
	void clearAlerts() {
		jdbc.update("DELETE FROM outbox");
	}

	@AfterEach
	void deleteReservationData() {
		for (String table : List.of("reservation_quote", "accommodation_inventory_day", "accommodation", "address",
			"occupancy_policy")) {
			jdbc.update("DELETE FROM " + table);
		}
	}

	@Test
	@DisplayName("켜져 있으면 한국 날짜가 바뀐 뒤 첫 확인에서 그날의 캠페인을 기본값으로 만들어 UPCOMING으로 공개한다")
	void opensCampaignFromDefaultsAfterMidnight() {
		moveToKoreanTime(YESTERDAY + "T09:00:00");
		change(TURN_ON);

		checkAt(TODAY + "T00:03:00");

		JsonNode campaign = listedEvent(TODAY);
		assertThat(campaign.get("issuance_status").asString()).isEqualTo("UPCOMING");
		assertThat(event(TODAY)).isEqualTo(mapper.readTree("""
			{"id":%d,"event_date":"2026-12-28","name":"12월 28일 고객 감사 선착순 쿠폰","description":null,
			"discount_type":"PERCENTAGE","discount_value":10,"min_payment_price":50000,"max_discount_amount":20000,
			"issue_start_at":"2026-12-28T03:00:00Z","issue_end_at":"2026-12-28T14:59:59Z",
			"usable_from":"2026-12-28T03:00:00Z","usable_until":"2026-12-28T14:59:59Z","total_quantity":100,
			"is_active":true,"stock_prepared":true}""".formatted(campaign.get("id").asLong())));
	}

	@Test
	@DisplayName("발급을 그날 일찍 끝내는 기본값이어도 쿠폰은 그날 23:59:59까지 쓸 수 있다")
	void keepsCouponUsableUntilEndOfDay() {
		moveToKoreanTime(YESTERDAY + "T09:00:00");
		change("{\"enabled\":true,\"issue_start_time\":\"01:00\",\"issue_end_time\":\"18:00\"}");

		checkAt(TODAY + "T00:03:00");

		JsonNode campaign = event(TODAY);
		assertThat(campaign.get("issue_start_at").asString()).isEqualTo("2026-12-27T16:00:00Z");
		assertThat(campaign.get("issue_end_at").asString()).isEqualTo("2026-12-28T09:00:00Z");
		assertThat(campaign.get("usable_from").asString()).isEqualTo("2026-12-27T16:00:00Z");
		assertThat(campaign.get("usable_until").asString()).isEqualTo("2026-12-28T14:59:59Z");
	}

	@Test
	@DisplayName("한국 날짜가 바뀌기 직전의 확인은 다음 날의 캠페인을 만들지 않는다")
	void doesNotCreateTomorrowJustBeforeMidnight() {
		moveToKoreanTime(YESTERDAY + "T00:03:00");
		createEvent(YESTERDAY, true);
		change(TURN_ON);

		moveTo(Instant.parse("2026-12-27T14:59:59Z"));
		check();
		assertThat(events(TODAY)).isEmpty();

		moveTo(Instant.parse("2026-12-27T15:00:00Z"));
		check();
		assertThat(events(TODAY)).hasSize(1);
	}

	@Test
	@DisplayName("한 자리 월과 일은 앞에 0을 붙이지 않는다")
	void omitsLeadingZeroesInName() {
		moveToKoreanTime(TODAY + "T09:00:00");
		change(TURN_ON);

		checkAt("2027-01-05T00:03:00");

		assertThat(event("2027-01-05").get("name").asString()).isEqualTo("1월 5일 고객 감사 선착순 쿠폰");
	}

	@Test
	@DisplayName("기본값 이름이 247자여도 12월 31일의 캠페인이 만들어진다")
	void createsCampaignWithLongestName() {
		String longest = "쿠".repeat(247);
		moveToKoreanTime(TODAY + "T09:00:00");
		change("{\"enabled\":true,\"name\":\"" + longest + "\"}");

		checkAt("2026-12-31T00:03:00");

		assertThat(listedEvent("2026-12-31").get("name").asString()).isEqualTo("12월 31일 " + longest).hasSize(255);
	}

	@ParameterizedTest(name = "{0}에 켜면 오늘의 캠페인 {1}개")
	@CsvSource({"09:00:00, 1", "11:59:59, 1", "12:00:00, 0", "14:00:00, 0"})
	@DisplayName("오늘 켜면 발급 시작 전일 때만 오늘의 캠페인을 만들고, 지났으면 다음 날부터 만든다")
	void createsTodayOnlyBeforeIssueStart(String time, int todayCampaigns) {
		moveToKoreanTime(TODAY + "T" + time);
		change(TURN_ON);

		check();
		assertThat(events(TODAY)).hasSize(todayCampaigns);

		checkAt(TOMORROW + "T00:03:00");
		assertThat(listedEvent(TOMORROW).get("issuance_status").asString()).isEqualTo("UPCOMING");
	}

	@Test
	@DisplayName("만드는 사이 발급 시작 시각이 되면 캠페인을 남기지 않아, 관리자가 같은 날짜에 더 늦게 시작하는 캠페인을 열 수 있다")
	void discardsCampaignWhenIssueStartPassesWhileCreating() {
		moveToKoreanTime(TODAY + "T11:59:59");
		change(TURN_ON);
		willAnswer(call -> {
			Object created = call.callRealMethod();
			moveToKoreanTime(TODAY + "T12:00:00");
			return created;
		}).given(couponWriter).create(any());

		check();
		assertThat(events(TODAY)).isEmpty();

		long couponId = create(eventCampaign(TODAY, TODAY + "T13:00:00+09:00"));
		check();
		assertThat(listedEvent(TODAY).get("id").asLong()).isEqualTo(couponId);
	}

	@Test
	@DisplayName("한 번도 켜지 않았으면 날이 바뀌고 낮 12시가 지나도 이벤트 캠페인이 생기지 않는다")
	void createsNothingWhileNeverTurnedOn() {
		checkAt(TODAY + "T00:03:00");
		checkAt(TODAY + "T11:59:59");
		checkAt(TODAY + "T12:03:00");

		assertThat(events(TODAY)).isEmpty();
	}

	@Test
	@DisplayName("관리자가 그날의 캠페인을 미리 만들었으면 기본값으로 만들지 않고 그 캠페인을 연다")
	void keepsCampaignCreatedByAdmin() {
		moveToKoreanTime(TODAY + "T09:00:00");
		change(TURN_ON);
		long special = create(eventBody("2027-01-01").put("total_quantity", 500));

		checkAt("2027-01-01T00:03:00");

		assertThat(ids(getDailyCoupons("?from=2027-01-01&to=2027-01-01"), "id")).containsExactly(special);
		assertThat(listedEvent("2027-01-01").get("id").asLong()).isEqualTo(special);
		assertThat(listedEvent("2027-01-01").get("total_quantity").asInt()).isEqualTo(500);
	}

	@Test
	@DisplayName("비활성으로 만들어 둔 날은 쉬고, 다음 날의 캠페인은 기본값으로 만든다")
	void restsOnDayWithInactiveCampaign() {
		moveToKoreanTime(TODAY + "T09:00:00");
		change(TURN_ON);
		createEvent(TOMORROW, false);

		for (String time : List.of("T00:03:00", "T11:30:00", "T12:03:00")) {
			checkAt(TOMORROW + time);
			assertThat(listedEvent(TOMORROW).isMissingNode()).isTrue();
		}
		assertThat(events(TOMORROW)).hasSize(1);

		checkAt("2026-12-30T00:03:00");
		assertThat(listedEvent("2026-12-30").get("total_quantity").asInt()).isEqualTo(100);
	}

	@Test
	@DisplayName("준비한 오늘 캠페인을 시작 전에 비활성으로 바꾸면 다시 확인해도 공개하거나 새로 만들지 않는다")
	void keepsDeactivatedCampaignHidden() {
		long couponId = openToday();

		assertThat(update(couponId, "{\"is_active\":false}").status()).isEqualTo(200);
		check();

		assertThat(listedEvent(TODAY).isMissingNode()).isTrue();
		assertThat(ids(getDailyCoupons(period(TODAY)), "id")).containsExactly(couponId);
	}

	@Test
	@DisplayName("켜진 채 오늘 캠페인을 지우면 다음 확인에서 그때의 기본값으로 다시 만든다")
	void recreatesDeletedCampaignWithCurrentDefaults() {
		long deleted = openToday();

		change("{\"total_quantity\":200}");
		assertThat(delete(deleted).status()).isEqualTo(200);
		check();

		JsonNode campaign = listedEvent(TODAY);
		assertThat(campaign.get("id").asLong()).isNotEqualTo(deleted);
		assertThat(campaign.get("total_quantity").asInt()).isEqualTo(200);
	}

	@Test
	@DisplayName("지운 캠페인의 발급 시작 전이어도 기본값의 발급 시작이 지났으면 다시 만들지 않는다")
	void doesNotRecreateDeletedCampaignAfterDefaultIssueStart() {
		moveToKoreanTime(TODAY + "T09:00:00");
		change(TURN_ON);
		long couponId = create(eventCampaign(TODAY, TODAY + "T15:00:00+09:00"));

		moveToKoreanTime(TODAY + "T13:00:00");
		assertThat(delete(couponId).status()).isEqualTo(200);
		check();

		assertThat(events(TODAY)).isEmpty();
	}

	@Test
	@DisplayName("이벤트를 끄고 오늘 캠페인을 지우면 다시 만들지 않는다")
	void doesNotRecreateDeletedCampaignWhileTurnedOff() {
		long couponId = openToday();
		change(TURN_OFF);

		assertThat(delete(couponId).status()).isEqualTo(200);
		check();

		assertThat(events(TODAY)).isEmpty();
	}

	@Test
	@DisplayName("바꾼 기본값은 이미 만든 오늘 캠페인을 바꾸지 않고 다음 날의 캠페인부터 적용한다")
	void appliesChangedDefaultsFromNextCampaign() {
		openToday();

		change("{\"total_quantity\":200}");
		check();
		assertThat(listedEvent(TODAY).get("total_quantity").asInt()).isEqualTo(100);

		checkAt(TOMORROW + "T00:03:00");
		assertThat(listedEvent(TOMORROW).get("total_quantity").asInt()).isEqualTo(200);
	}

	@Test
	@DisplayName("앱 두 대가 동시에 확인해도 오늘의 캠페인은 하나이고 준비돼 있다")
	void createsOneCampaignWhenTwoApplicationsCheckTogether() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		AtomicBoolean secondFinished = new AtomicBoolean();
		CountDownLatch firstLocked = holdFirstPolicyReader(secondFinished::get);

		CompletableFuture<Void> first = CompletableFuture.runAsync(this::check);
		awaitLatch(firstLocked);
		CompletableFuture<Void> second = CompletableFuture.runAsync(this::check)
			.whenComplete((result, failure) -> secondFinished.set(true));
		CompletableFuture.allOf(first, second).orTimeout(20, TimeUnit.SECONDS).join();

		assertThat(events(TODAY)).hasSize(1);
		assertThat(event(TODAY).get("stock_prepared").asBoolean()).isTrue();
	}

	@Test
	@DisplayName("앱이 오늘 캠페인이 없는 것을 본 뒤 관리자가 먼저 만들면 관리자는 201이고, 앱은 그 캠페인을 준비한다")
	void preparesCampaignThatAdminCreatesFirst() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		AtomicReference<Response> creation = new AtomicReference<>();
		willAnswer(call -> {
			Object found = call.callRealMethod();
			if (creation.get() == null) {
				// 확인하는 트랜잭션에 참여하지 않도록 다른 스레드에서 요청
				creation.set(CompletableFuture.supplyAsync(() -> requestCreation(eventBody(TODAY)))
					.orTimeout(10, TimeUnit.SECONDS).join());
			}
			return found;
		}).given(couponReader).findEventCampaign(any());

		check();

		assertThat(creation.get().outcome()).isEqualTo("201/");
		assertThat(ids(getDailyCoupons(period(TODAY)), "id"))
			.containsExactly(creation.get().data().get("id").asLong());
		assertThat(listedEvent(TODAY).get("issuance_status").asString()).isEqualTo("UPCOMING");
	}

	@Test
	@DisplayName("앱이 만든 캠페인을 커밋하기 전에 관리자가 같은 날짜로 만들면 관리자는 409(CP019)이고 캠페인은 하나다")
	void rejectsAdminCreationWhileApplicationCreates() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		AtomicReference<CompletableFuture<Response>> creation = new AtomicReference<>();
		willAnswer(call -> {
			Object created = call.callRealMethod();
			if (creation.get() == null) {
				creation.set(new CompletableFuture<>());
				CompletableFuture<Response> request = CompletableFuture
					.supplyAsync(() -> requestCreation(eventBody(TODAY)));
				creation.set(request);
				await().atMost(Duration.ofSeconds(10)).until(() -> request.isDone() || SharedContainers.hasLockWaits());
			}
			return created;
		}).given(couponWriter).create(any());

		check();

		assertThat(creation.get().orTimeout(20, TimeUnit.SECONDS).join().outcome()).isEqualTo("409/CP019");
		assertThat(events(TODAY)).hasSize(1);
		assertThat(listedEvent(TODAY).get("total_quantity").asInt()).isEqualTo(100);
	}

	@Test
	@DisplayName("끄기가 200으로 끝난 순간 오늘 캠페인이 없으면, 겹쳐 돌던 확인도 그 뒤에 만들지 않는다")
	void createsNothingAfterTurningOffCompletes() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		AtomicBoolean turnedOff = new AtomicBoolean();
		CountDownLatch checkLocked = holdFirstPolicyReader(turnedOff::get);

		CompletableFuture<Void> checking = CompletableFuture.runAsync(this::check);
		awaitLatch(checkLocked);
		int campaignsWhenTurnedOff = CompletableFuture.supplyAsync(() -> {
			change(TURN_OFF);
			int campaigns = events(TODAY).size();
			turnedOff.set(true);
			return campaigns;
		}).orTimeout(20, TimeUnit.SECONDS).join();
		checking.orTimeout(20, TimeUnit.SECONDS).join();
		check();

		assertThat(events(TODAY)).hasSize(campaignsWhenTurnedOff);
	}

	@Test
	@DisplayName("발급 중에 이벤트를 꺼도 오늘의 캠페인은 계속 발급하고, 다음 날의 캠페인은 만들지 않는다")
	void keepsIssuingTodayAfterTurningOff() {
		long couponId = openToday();
		moveToKoreanTime(TODAY + "T12:00:00");

		change(TURN_OFF);
		check();
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		checkAt(TOMORROW + "T00:03:00");
		assertThat(events(TOMORROW)).isEmpty();
	}

	@Test
	@DisplayName("이벤트가 꺼져 있어도 미리 만든 활성 캠페인은 그날이 된 뒤 확인에서 UPCOMING으로 나온다")
	void opensPreparedAheadCampaignOnItsDay() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long couponId = createEvent(TOMORROW, true);

		check();
		assertThat(listedEvent(TOMORROW).isMissingNode()).isTrue();

		checkAt(TOMORROW + "T00:03:00");
		assertThat(listedEvent(TOMORROW).get("id").asLong()).isEqualTo(couponId);
		assertThat(listedEvent(TOMORROW).get("issuance_status").asString()).isEqualTo("UPCOMING");
	}

	@Test
	@DisplayName("쉬기로 한 날의 캠페인을 발급 시작 전에 활성으로 바꾸면 다음 확인에서 준비해 공개한다")
	void opensRestDayAgain() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long couponId = createEvent(TODAY, false);
		check();
		assertThat(listedEvent(TODAY).isMissingNode()).isTrue();

		assertThat(update(couponId, "{\"is_active\":true}").status()).isEqualTo(200);
		check();

		assertThat(listedEvent(TODAY).get("issuance_status").asString()).isEqualTo("UPCOMING");
	}

	@Test
	@DisplayName("관리자가 먼저 준비한 캠페인을 확인해도 재고가 늘지 않아 총수량까지만 발급한다")
	void keepsStockPreparedByAdmin() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long couponId = createEvent(TODAY, true);
		assertThat(prepare(couponId).status()).isEqualTo(200);

		check();

		moveToKoreanTime(TODAY + "T12:00:00");
		List<String> outcomes = insertMembers(11).stream().map(member -> issue(member, couponId).outcome()).toList();
		assertThat(outcomes).filteredOn("201/"::equals).hasSize(10);
		assertThat(outcomes).filteredOn("409/CP002"::equals).hasSize(1);
	}

	@Test
	@DisplayName("발급 저장소가 계속 멈춰 있으면 시작 1시간 전이 지난 첫 확인에서 알림이 하나 남고 더 늘지 않는다")
	void alertsOnceWhilePreparationKeepsFailing() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		stopStore();

		checkAt(TODAY + "T10:59:00");
		assertThat(alerts()).isEmpty();

		checkAt(TODAY + "T11:04:00");
		assertThat(alerts()).containsExactly("DAILY_COUPON_NOT_PREPARED/DAILY_COUPON_NOT_PREPARED");

		checkAt(TODAY + "T11:09:00");
		assertThat(alerts()).hasSize(1);

		checkAt(TOMORROW + "T11:04:00");
		assertThat(alerts()).as("the next event date").hasSize(2);
	}

	@ParameterizedTest(name = "{0}에 확인하면 알림 {1}개")
	@CsvSource({"10:59:59, 0", "11:00:00, 1", "11:59:59, 1", "12:00:00, 0"})
	@DisplayName("준비하지 못한 채 확인해도 발급 시작 1시간 전부터 시작 전까지만 알린다")
	void alertsOnlyWithinLastHour(String time, int expected) {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		stopStore();
		check();

		checkAt(TODAY + "T" + time);

		assertThat(alerts()).hasSize(expected);
	}

	@Test
	@DisplayName("알릴 때를 정하는 발급 시작은 기본값이 아니라 오늘 캠페인의 것이다")
	void alertsByIssueStartOfTodayCampaign() {
		moveToKoreanTime(TODAY + "T09:00:00");
		change(TURN_ON);
		create(eventCampaign(TODAY, TODAY + "T15:00:00+09:00"));
		stopStore();

		checkAt(TODAY + "T11:30:00");
		assertThat(alerts()).isEmpty();

		checkAt(TODAY + "T14:00:00");
		assertThat(alerts()).hasSize(1);
	}

	@Test
	@DisplayName("만들기가 실패해 오늘 캠페인이 없어도 기본값의 발급 시작 1시간 전부터 알림이 하나 남는다")
	void alertsOnceWhenCampaignCannotBeCreated() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		failCreation();

		checkAt(TODAY + "T10:59:59");
		assertThat(alerts()).isEmpty();

		checkAt(TODAY + "T11:00:00");
		checkAt(TODAY + "T11:05:00");
		assertThat(events(TODAY)).isEmpty();
		assertThat(alerts()).hasSize(1);
	}

	@Test
	@DisplayName("발급 시작 시각이 되면 오늘 캠페인이 없는 채 확인이 실패해도 알리지 않는다")
	void doesNotAlertAfterIssueStart() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		failCreation();

		checkAt(TODAY + "T12:00:00");

		assertThat(alerts()).isEmpty();
	}

	@Test
	@DisplayName("제때 준비됐으면 발급 시작 1시간 전이 지난 확인이 실패해도 알리지 않는다")
	void doesNotAlertPreparedCampaign() {
		openToday();
		failCreation();

		checkAt(TODAY + "T11:04:00");

		assertThat(alerts()).isEmpty();
	}

	@Test
	@DisplayName("오늘 캠페인이 비활성인 쉬는 날에는 알리지 않는다")
	void doesNotAlertOnRestDay() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		createEvent(TODAY, false);
		failCreation();

		checkAt(TODAY + "T11:04:00");

		assertThat(alerts()).isEmpty();
	}

	@Test
	@DisplayName("이벤트가 꺼져 있고 오늘 캠페인이 없으면 알리지 않는다")
	void doesNotAlertWhileTurnedOff() {
		failCreation();

		checkAt(TODAY + "T11:04:00");

		assertThat(alerts()).isEmpty();
	}

	@Test
	@DisplayName("발급 시작 30분 전에 켜도 다음 확인에서 만들어 준비하므로 알리지 않는다")
	void doesNotAlertEventTurnedOnBeforeStart() {
		checkAt(TODAY + "T11:30:00");
		change(TURN_ON);

		checkAt(TODAY + "T11:33:00");

		assertThat(listedEvent(TODAY).get("issuance_status").asString()).isEqualTo("UPCOMING");
		assertThat(alerts()).isEmpty();
	}

	@Test
	@DisplayName("어제의 이벤트 쿠폰을 받은 회원도 오늘 한 장을 받고, 같은 날 다시 요청하면 409(CP003)이다")
	void issuesOneCouponPerEventDate() {
		long today = openToday();
		moveToKoreanTime(TODAY + "T12:00:00");
		assertThat(issue(MEMBER, today).status()).isEqualTo(201);

		checkAt(TOMORROW + "T00:03:00");
		long tomorrow = event(TOMORROW).get("id").asLong();
		moveToKoreanTime(TOMORROW + "T12:00:00");

		assertThat(issue(MEMBER, tomorrow).status()).isEqualTo(201);
		assertThat(issue(MEMBER, tomorrow).outcome()).isEqualTo("409/CP003");
		assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactlyInAnyOrder(today, tomorrow);
	}

	@Test
	@DisplayName("받은 쿠폰은 그날 하는 한 달 뒤 숙박의 예약에 쓸 수 있고, 23시 59분 59초부터는 EXPIRED이며 견적이 409(CP008)이다")
	void usesCouponForReservationsMadeOnEventDate() {
		long couponId = openToday();
		moveToKoreanTime(TODAY + "T12:00:00");
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		long accommodationId = publishAccommodation(50_000L);

		moveToKoreanTime(TODAY + "T20:00:00");
		Response quote = requestQuote(accommodationId, couponId);
		assertThat(quote.outcome()).isEqualTo("201/");
		assertThat(quote.data().get("subtotal").asLong()).isEqualTo(100_000L);
		assertThat(quote.data().get("discount_amount").asLong()).isEqualTo(10_000L);

		moveToKoreanTime(TODAY + "T23:59:58");
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("AVAILABLE");
		moveToKoreanTime(TODAY + "T23:59:59");
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("EXPIRED");
		assertThat(requestQuote(accommodationId, couponId).outcome()).isEqualTo("409/CP008");
	}

	private void check() {
		scheduler.openTodayEvent();
	}

	private void checkAt(String koreanTime) {
		moveToKoreanTime(koreanTime);
		check();
	}

	private void moveToKoreanTime(String koreanTime) {
		moveTo(OffsetDateTime.parse(koreanTime + "+09:00").toInstant());
	}

	/** 이벤트를 켜고 오늘 0시가 지난 첫 확인을 마친 뒤, 준비된 오늘 캠페인의 ID */
	private long openToday() {
		moveToKoreanTime(TODAY + "T00:03:00");
		change(TURN_ON);
		check();
		JsonNode campaign = listedEvent(TODAY);
		if (campaign.isMissingNode()) {
			throw new AssertionError("The event campaign of today is not listed");
		}
		return campaign.get("id").asLong();
	}

	private void change(String body) {
		Response response = updatePolicy(body);
		if (response.status() != 200) {
			throw new AssertionError("Policy update failed: " + response);
		}
	}

	/** 그 날짜의 한국 시간 낮 12시에 발급을 시작하는 총수량 10의 이벤트 캠페인 */
	private long createEvent(String eventDate, boolean active) {
		return create(eventBody(eventDate).put("is_active", active));
	}

	private ObjectNode eventBody(String eventDate) {
		return eventCampaign(eventDate, eventDate + "T12:00:00+09:00");
	}

	private String period(String eventDate) {
		return "?from=" + eventDate + "&to=" + eventDate;
	}

	/** 관리자 조회에 나오는 그 날짜의 이벤트 캠페인 */
	private List<JsonNode> events(String eventDate) {
		return StreamSupport.stream(getDailyCoupons(period(eventDate)).data().get("infos").spliterator(), false)
			.toList();
	}

	private JsonNode event(String eventDate) {
		List<JsonNode> events = events(eventDate);
		if (events.size() != 1) {
			throw new AssertionError("Expected one event campaign on " + eventDate + ": " + events);
		}
		return events.getFirst();
	}

	/** 회원의 캠페인 목록에 나오는 그 날짜의 이벤트 캠페인, 없으면 missing 노드 */
	private JsonNode listedEvent(String eventDate) {
		return StreamSupport.stream(getCampaigns(MEMBER, "?size=50").data().get("infos").spliterator(), false)
			.filter(campaign -> eventDate.equals(campaign.get("event_date").asString()))
			.findFirst()
			.orElse(mapper.missingNode());
	}

	/** 남은 이벤트 알림의 종류와 요약 코드 */
	private List<String> alerts() {
		return jdbc.queryForList("""
			SELECT CONCAT(payload ->> '$.payload.kind', '/', payload ->> '$.payload.summary_code') FROM outbox
			WHERE payload ->> '$.payload.kind' LIKE 'DAILY_COUPON%'
			""", String.class);
	}

	/** 재고 준비가 쿠폰 Redis의 거절로 실패하는 상태, 실제로 멈춘 Redis는 DailyCouponEventOutageIntegrationTest가 확인 */
	private void stopStore() {
		willThrow(new CouponRedisRejectedException("stopped", new IllegalStateException("stopped")))
			.given(store).close(any());
	}

	/** 만들기 단계가 기본값 행을 읽다 실패하는 상태, 기본값 수정도 실패하므로 이벤트를 켠 뒤 부름 */
	private void failCreation() {
		willThrow(new IllegalStateException("The policy row is not readable")).given(policyReader).readForUpdate();
	}

	/** 기본값 행을 먼저 읽은 쪽을, 다른 쪽이 끝나거나 행 잠금을 기다릴 때까지 읽은 자리에서 붙잡음 */
	private CountDownLatch holdFirstPolicyReader(BooleanSupplier otherFinished) {
		CountDownLatch held = new CountDownLatch(1);
		willAnswer(call -> {
			Object policy = call.callRealMethod();
			if (held.getCount() > 0) {
				held.countDown();
				await().atMost(Duration.ofSeconds(10))
					.until(() -> otherFinished.getAsBoolean() || SharedContainers.hasLockWaits());
			}
			return policy;
		}).given(policyReader).readForUpdate();
		return held;
	}

	private void awaitLatch(CountDownLatch latch) {
		await().atMost(Duration.ofSeconds(10)).until(() -> latch.getCount() == 0);
	}

	/** 1박 요금이 basePrice이고 체크인 2027년 1월의 재고가 있는 공개 숙소 */
	private long publishAccommodation(long basePrice) {
		insertMember(HOST, "MEMBER");
		Accommodation accommodation = accommodationRepository.save(Accommodation.builder()
			.name("이벤트 쿠폰 숙소")
			.basePrice(basePrice)
			.currency("KRW")
			.address(Address.builder().city("서울").street("양화로").postalCode("04000").latitude(37.5665).longitude(126.978)
				.country("KR").build())
			.occupancyPolicy(OccupancyPolicy.builder().infantOccupancy(0).petOccupancy(0).maxOccupancy(4).build())
			.member(memberRepository.getReferenceById(HOST))
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.timeZoneId("Asia/Seoul")
			.status(AccommodationStatus.PUBLISHED)
			.description("설명")
			.type("HOUSE")
			.build());
		inventoryManager.seed(accommodation.getId(), LocalDate.of(2026, 12, 28), LocalDate.of(2027, 3, 1));
		return accommodation.getId();
	}

	/** 2027년 1월 28일 체크인, 2박의 견적 */
	private Response requestQuote(long accommodationId, long couponId) {
		return call(MEMBER, json(MockMvcRequestBuilders.post("/api/v1/reservation-quotes"), """
			{"accommodation_id":%d,"check_in_date":"2027-01-28","check_out_date":"2027-01-30","guest_count":2,
			"coupon_id":%d}""".formatted(accommodationId, couponId)));
	}

	/** 예약 기간과 체크인 마감을 정하는 시계, 쿠폰은 이 시계를 쓰지 않으므로 이벤트 날짜의 저녁으로 고정 */
	@TestConfiguration(proxyBeanMethods = false)
	static class ReservationClockConfiguration {

		@Bean
		@Primary
		Clock reservationClock() {
			return Clock.fixed(Instant.parse("2026-12-28T11:00:00Z"), ZoneOffset.UTC);
		}
	}
}
