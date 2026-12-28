package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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
import kr.kro.airbob.core.domain.coupon.promotion.PromotionCouponScheduler;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionReader;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.testsupport.SharedContainers;
import tools.jackson.databind.JsonNode;

/**
 * 앱의 확인 한 번(PromotionCouponScheduler.openTodayCoupons)을 직접 불러 그날 회차의 생성·준비·알림을 확인
 * test 프로필에서는 주기 작업이 돌지 않음
 */
@DisplayName("이벤트의 오늘 회차를 만들고 준비하는 주기 작업")
@Import(PromotionCouponOpeningIntegrationTest.ReservationClockConfiguration.class)
class PromotionCouponOpeningIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final String YESTERDAY = "2026-12-27";
	private static final String TODAY = "2026-12-28";
	private static final String TOMORROW = "2026-12-29";
	private static final String TURN_ON = "{\"is_active\":true}";
	private static final String TURN_OFF = "{\"is_active\":false}";
	private static final long HOST = 30L;

	@Autowired
	private PromotionCouponScheduler scheduler;
	@MockitoSpyBean
	private PromotionReader promotionReader;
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
	@DisplayName("한국 날짜가 바뀐 뒤 첫 확인에서 켜진 이벤트의 오늘 회차를 이벤트 값으로 만들어 UPCOMING으로 공개한다")
	void opensCouponWithPromotionValuesAfterMidnight() {
		moveToKoreanTime(YESTERDAY + "T13:00:00");
		long promotionId = createActivePromotion(promotion().put("min_payment_price", 50000)
			.put("max_discount_amount", 20000));

		checkAt(TODAY + "T00:03:00");

		JsonNode coupon = coupon(promotionId, TODAY);
		assertThat(coupon).isEqualTo(mapper.readTree("""
			{"id":%d,"event_date":"2026-12-28","name":"고객 감사 쿠폰","description":null,
			"discount_type":"PERCENTAGE","discount_value":10,"min_payment_price":50000,"max_discount_amount":20000,
			"issue_start_at":"2026-12-28T03:00:00Z","issue_end_at":"2026-12-28T14:59:59Z",
			"usable_from":"2026-12-28T03:00:00Z","usable_until":"2026-12-28T14:59:59Z","total_quantity":100,
			"saved_count":0,"is_active":true,"stock_prepared":true}""".formatted(coupon.get("id").asLong())));
		assertUpcoming(coupon);
	}

	@Test
	@DisplayName("발급을 그날 일찍 끝내는 이벤트여도 쿠폰은 그날 23:59:59까지 쓸 수 있다")
	void keepsCouponUsableUntilEndOfDay() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion().put("issue_start_time", "01:00")
			.put("issue_end_time", "18:00"));

		check();

		JsonNode coupon = coupon(promotionId, TODAY);
		assertThat(coupon.get("issue_start_at").asString()).isEqualTo("2026-12-27T16:00:00Z");
		assertThat(coupon.get("issue_end_at").asString()).isEqualTo("2026-12-28T09:00:00Z");
		assertThat(coupon.get("usable_from").asString()).isEqualTo("2026-12-27T16:00:00Z");
		assertThat(coupon.get("usable_until").asString()).isEqualTo("2026-12-28T14:59:59Z");
	}

	@Test
	@DisplayName("한국 날짜가 바뀌기 직전의 확인은 다음 날의 회차를 만들지 않는다")
	void doesNotCreateTomorrowJustBeforeMidnight() {
		moveToKoreanTime(YESTERDAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());
		check();

		moveTo(Instant.parse("2026-12-27T14:59:59Z"));
		check();
		assertThat(eventDates(promotionId)).containsExactly(YESTERDAY);

		moveTo(Instant.parse("2026-12-27T15:00:00Z"));
		check();
		assertThat(eventDates(promotionId)).containsExactly(YESTERDAY, TODAY);
	}

	@Test
	@DisplayName("켜진 이벤트마다 오늘 회차를 하나씩 만들고 꺼진 이벤트에는 만들지 않는다")
	void createsCouponForEachActivePromotion() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long first = createActivePromotion(promotion());
		long second = createActivePromotion(promotion().put("coupon_name", "다른 쿠폰"));
		long turnedOff = createPromotion(promotion());

		check();

		assertUpcoming(coupon(first, TODAY));
		assertUpcoming(coupon(second, TODAY));
		assertThat(coupon(second, TODAY).get("name").asString()).isEqualTo("다른 쿠폰");
		assertThat(eventDates(turnedOff)).isEmpty();
	}

	@ParameterizedTest(name = "{0}에 켜면 오늘의 회차 {1}개")
	@CsvSource({"09:00:00, 1", "11:59:59, 1", "12:00:00, 0", "14:00:00, 0"})
	@DisplayName("오늘 켜면 발급 시작 전일 때만 오늘의 회차를 만들고, 지났으면 다음 날부터 만든다")
	void createsTodayOnlyBeforeIssueStart(String time, int todayCoupons) {
		moveToKoreanTime(TODAY + "T" + time);
		long promotionId = createActivePromotion(promotion());

		check();
		assertThat(eventDates(promotionId)).hasSize(todayCoupons);

		checkAt(TOMORROW + "T00:03:00");
		assertUpcoming(coupon(promotionId, TOMORROW));
	}

	@Test
	@DisplayName("발급 시작이 지난 뒤 켠 이벤트가 오늘 끝나면 회차를 하나도 만들지 않는다")
	void createsNothingWhenTurnedOnAfterLastIssueStart() {
		moveToKoreanTime(TODAY + "T14:00:00");
		long promotionId = createActivePromotion(promotion().put("end_date", TODAY));

		check();
		checkAt(TOMORROW + "T00:03:00");

		assertThat(eventDates(promotionId)).isEmpty();
	}

	@Test
	@DisplayName("만드는 사이 발급 시작 시각이 되면 회차를 남기지 않아, 관리자가 같은 날짜에 더 늦게 시작하는 회차를 열 수 있다")
	void discardsCouponWhenIssueStartPassesWhileCreating() {
		moveToKoreanTime(TODAY + "T11:59:59");
		long promotionId = createActivePromotion(promotion());
		willAnswer(call -> {
			Object created = call.callRealMethod();
			moveToKoreanTime(TODAY + "T12:00:00");
			return created;
		}).given(couponWriter).create(any());

		check();
		assertThat(eventDates(promotionId)).isEmpty();

		long couponId = createCoupon(promotionId, couponOn(TODAY).put("issue_start_time", "13:00"));
		check();
		assertThat(coupon(promotionId, TODAY).get("id").asLong()).isEqualTo(couponId);
		assertUpcoming(coupon(promotionId, TODAY));
	}

	@Test
	@DisplayName("7일 동안 여는 이벤트는 시작일부터 종료일까지 날마다 총수량이 같은 회차를 만들고 그 앞뒤 날에는 만들지 않는다")
	void createsCouponEveryDayWithinPeriod() {
		moveToKoreanTime("2026-12-24T00:03:00");
		long promotionId = createActivePromotion(promotion().put("start_date", "2026-12-25")
			.put("end_date", "2026-12-31"));

		LocalDate.of(2026, 12, 24).datesUntil(LocalDate.of(2027, 1, 2)).forEach(date -> checkAt(date + "T00:03:00"));

		assertThat(eventDates(promotionId)).containsExactly("2026-12-25", "2026-12-26", "2026-12-27", "2026-12-28",
			"2026-12-29", "2026-12-30", "2026-12-31");
		assertThat(getCoupons(promotionId, "?from=2026-12-24&to=2027-01-01").data().get("infos"))
			.allSatisfy(coupon -> assertThat(coupon.get("total_quantity").asInt()).isEqualTo(100));
	}

	@Test
	@DisplayName("시작일과 종료일이 같은 이벤트는 그날 회차 하나만 만든다")
	void createsOneCouponForOneDayPromotion() {
		moveToKoreanTime("2026-12-25T00:03:00");
		long promotionId = createActivePromotion(promotion().put("start_date", "2026-12-25")
			.put("end_date", "2026-12-25"));

		check();
		checkAt("2026-12-26T00:03:00");

		assertThat(eventDates(promotionId)).containsExactly("2026-12-25");
	}

	@Test
	@DisplayName("관리자가 그날의 회차를 미리 만들었으면 이벤트 값으로 만들지 않고 그 회차를 연다")
	void keepsCouponCreatedByAdmin() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long promotionId = createActivePromotion(promotion());
		long special = createCoupon(promotionId, couponOn("2027-01-01").put("total_quantity", 500));

		check();
		assertUpcoming(coupon(promotionId, TODAY));
		assertThat(coupon(promotionId, "2027-01-01").get("stock_prepared").asBoolean()).isFalse();

		checkAt("2027-01-01T00:03:00");
		assertThat(coupon(promotionId, "2027-01-01").get("id").asLong()).isEqualTo(special);
		assertUpcoming(coupon(promotionId, "2027-01-01"));
		assertThat(todayCoupon(promotionId).get("total_quantity").asInt()).isEqualTo(500);
	}

	@Test
	@DisplayName("비활성으로 만들어 둔 날은 쉬고, 다음 날의 회차는 이벤트 값으로 만든다")
	void restsOnDayWithInactiveCoupon() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long promotionId = createActivePromotion(promotion());
		long resting = createCoupon(promotionId, couponOn(TOMORROW).put("is_active", false));

		for (String time : List.of("T00:03:00", "T11:30:00", "T12:03:00")) {
			checkAt(TOMORROW + time);
			assertThat(todayCoupon(promotionId).isNull()).isTrue();
		}
		assertThat(coupon(promotionId, TOMORROW).get("id").asLong()).isEqualTo(resting);

		checkAt("2026-12-30T00:03:00");
		assertThat(coupon(promotionId, "2026-12-30").get("total_quantity").asInt()).isEqualTo(100);
		assertUpcoming(coupon(promotionId, "2026-12-30"));
	}

	@Test
	@DisplayName("준비한 오늘 회차를 시작 전에 비활성으로 바꾸면 다시 확인해도 공개하거나 새로 만들지 않는다")
	void keepsDeactivatedCouponHidden() {
		long promotionId = openToday();
		long couponId = coupon(promotionId, TODAY).get("id").asLong();

		assertThat(update(couponId, TURN_OFF).status()).isEqualTo(200);
		check();

		assertThat(todayCoupon(promotionId).isNull()).isTrue();
		assertThat(coupon(promotionId, TODAY).get("id").asLong()).isEqualTo(couponId);
	}

	@Test
	@DisplayName("켜진 이벤트의 오늘 회차를 지우면 다음 확인에서 그때의 이벤트 값으로 다시 만든다")
	void recreatesDeletedCouponWithCurrentValues() {
		long promotionId = openToday();
		long deleted = coupon(promotionId, TODAY).get("id").asLong();

		changePromotion(promotionId, "{\"total_quantity\":200}");
		assertThat(delete(deleted).status()).isEqualTo(200);
		check();

		JsonNode coupon = coupon(promotionId, TODAY);
		assertThat(coupon.get("id").asLong()).isNotEqualTo(deleted);
		assertThat(coupon.get("total_quantity").asInt()).isEqualTo(200);
		assertUpcoming(coupon);
	}

	@Test
	@DisplayName("지운 회차의 발급 시작 전이어도 이벤트의 발급 시작이 지났으면 다시 만들지 않는다")
	void doesNotRecreateDeletedCouponAfterPromotionIssueStart() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long promotionId = createActivePromotion(promotion());
		long couponId = createCoupon(promotionId, couponOn(TODAY).put("issue_start_time", "15:00"));

		moveToKoreanTime(TODAY + "T13:00:00");
		assertThat(delete(couponId).status()).isEqualTo(200);
		check();

		assertThat(eventDates(promotionId)).isEmpty();
	}

	@Test
	@DisplayName("이벤트를 끄고 오늘 회차를 지우면 다시 만들지 않고, 다음 날의 회차도 만들지 않는다")
	void createsNothingAfterTurningOff() {
		long promotionId = openToday();
		changePromotion(promotionId, TURN_OFF);

		assertThat(delete(coupon(promotionId, TODAY).get("id").asLong()).status()).isEqualTo(200);
		check();
		checkAt(TOMORROW + "T00:03:00");

		assertThat(eventDates(promotionId)).isEmpty();
	}

	@Test
	@DisplayName("바꾼 이벤트 이름은 바로 회원 목록에, 1초 뒤 상세에 나오고, 회차의 값은 이미 만든 오늘 회차를 바꾸지 않고 다음 날의 회차부터 적용한다")
	void appliesChangedValuesFromNextCoupon() {
		long promotionId = openToday();
		JsonNode today = coupon(promotionId, TODAY);

		changePromotion(promotionId,
			"""
				{"name":"새 이벤트","coupon_name":"새 쿠폰","discount_type":"FIXED_AMOUNT","discount_value":5000,"max_discount_amount":7000,
				"min_payment_price":30000,"total_quantity":200,"issue_start_time":"10:00","issue_end_time":"18:00",
				"usable_days":7}""");
		check();
		assertThat(coupon(promotionId, TODAY)).isEqualTo(today);
		assertThat(viewPromotions(MEMBER).data().at("/infos/0/name").asString()).isEqualTo("새 이벤트");
		assertThat(viewPromotion(MEMBER, promotionId).data().get("name").asString()).isEqualTo("새 이벤트");
		assertThat(todayCoupon(promotionId).get("total_quantity").asInt()).isEqualTo(100);

		checkAt(TOMORROW + "T00:03:00");
		JsonNode tomorrow = coupon(promotionId, TOMORROW);
		assertThat(tomorrow).isEqualTo(mapper.readTree("""
			{"id":%d,"event_date":"2026-12-29","name":"새 쿠폰","description":null,
			"discount_type":"FIXED_AMOUNT","discount_value":5000,"min_payment_price":30000,"max_discount_amount":7000,
			"issue_start_at":"2026-12-29T01:00:00Z","issue_end_at":"2026-12-29T09:00:00Z",
			"usable_from":"2026-12-29T01:00:00Z","usable_until":"2027-01-04T14:59:59Z","total_quantity":200,
			"saved_count":0,"is_active":true,"stock_prepared":true}""".formatted(tomorrow.get("id").asLong())));
	}

	@Test
	@DisplayName("앱 두 대가 동시에 확인해도 뒤의 앱은 먼저 만든 회차를 보고 넘어가, 오늘의 회차는 하나이고 준비돼 있다")
	void createsOneCouponWhenTwoApplicationsCheckTogether() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());

		overlap(this::check, this::check);

		then(couponWriter).should().create(any());
		assertUpcoming(coupon(promotionId, TODAY));
	}

	@Test
	@DisplayName("관리자가 이벤트 행을 먼저 잠가 오늘 회차를 만들면 관리자는 201이고, 겹쳐 돌던 확인은 그 회차를 준비한다")
	void preparesCouponThatAdminCreatesFirst() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());
		AtomicReference<Response> creation = new AtomicReference<>();

		overlap(() -> creation.set(requestCoupon(promotionId, couponOn(TODAY).put("total_quantity", 500))),
			this::check);

		assertThat(creation.get().outcome()).isEqualTo("201/");
		assertThat(coupon(promotionId, TODAY).get("id")).isEqualTo(creation.get().data().get("id"));
		assertThat(coupon(promotionId, TODAY).get("total_quantity").asInt()).isEqualTo(500);
		assertUpcoming(coupon(promotionId, TODAY));
	}

	@Test
	@DisplayName("앱이 이벤트 행을 먼저 잠가 오늘 회차를 만들면, 겹친 관리자의 같은 날짜 만들기는 409(CP019)이고 회차는 하나다")
	void rejectsAdminCreationWhileApplicationCreates() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());
		AtomicReference<Response> creation = new AtomicReference<>();

		overlap(this::check,
			() -> creation.set(requestCoupon(promotionId, couponOn(TODAY).put("total_quantity", 500))));

		assertThat(creation.get().outcome()).isEqualTo("409/CP019");
		assertThat(coupon(promotionId, TODAY).get("total_quantity").asInt()).isEqualTo(100);
		assertUpcoming(coupon(promotionId, TODAY));
	}

	@Test
	@DisplayName("관리자가 내일 회차를 만드는 사이 이벤트를 오늘까지로 줄이면, 수정은 회차가 저장된 뒤에 409(CP022)를 받아 기간 밖에 회차가 남지 않는다")
	void rejectsShorterPeriodWhileCouponIsCreated() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());
		AtomicReference<Response> creation = new AtomicReference<>();
		AtomicReference<Response> update = new AtomicReference<>();

		overlap(() -> creation.set(requestCoupon(promotionId, couponOn(TOMORROW))),
			() -> update.set(updatePromotion(promotionId, "{\"end_date\":\"" + TODAY + "\"}")));

		assertThat(creation.get().outcome()).isEqualTo("201/");
		assertThat(update.get().outcome()).isEqualTo("409/CP022");
		assertThat(getPromotion(promotionId).data().get("end_date").asString()).isEqualTo("9999-12-31");
	}

	@Test
	@DisplayName("확인이 이벤트 행을 먼저 잠그면 끄기는 만들기가 끝난 뒤에 끝나고, 그 뒤에는 새로 만들지 않으며 회원 상세는 404(CP020)다")
	void createsNothingAfterTurningOffCompletes() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());
		AtomicReference<List<String>> datesWhenTurnedOff = new AtomicReference<>();

		overlap(this::check, () -> {
			changePromotion(promotionId, TURN_OFF);
			datesWhenTurnedOff.set(eventDates(promotionId));
		});
		check();

		assertThat(eventDates(promotionId)).isEqualTo(datesWhenTurnedOff.get());
		assertThat(viewPromotion(MEMBER, promotionId).outcome()).isEqualTo("404/CP020");
	}

	@Test
	@DisplayName("끄기가 이벤트 행을 먼저 잠그면 기다리던 확인은 회차를 만들지 않는다")
	void createsNothingWhenTurnedOffFirst() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());

		overlap(() -> changePromotion(promotionId, TURN_OFF), this::check);

		assertThat(eventDates(promotionId)).isEmpty();
	}

	@Test
	@DisplayName("꺼진 이벤트에 미리 만든 오늘 회차는 준비하지 않고, 발급 시작 전에 이벤트를 켜면 다음 확인에서 준비해 공개한다")
	void preparesCouponOnlyAfterPromotionIsTurnedOn() {
		moveToKoreanTime(YESTERDAY + "T09:00:00");
		long promotionId = createPromotion(promotion());
		uploadPromotionImage(promotionId, promotionImage());
		createCoupon(promotionId, couponOn(TODAY));

		checkAt(TODAY + "T00:03:00");
		assertThat(coupon(promotionId, TODAY).get("stock_prepared").asBoolean()).isFalse();

		changePromotion(promotionId, TURN_ON);
		check();
		assertUpcoming(coupon(promotionId, TODAY));
	}

	@Test
	@DisplayName("쉬기로 한 날의 회차를 발급 시작 전에 활성으로 바꾸면 다음 확인에서 준비해 공개한다")
	void opensRestDayAgain() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long promotionId = createActivePromotion(promotion());
		long couponId = createCoupon(promotionId, couponOn(TODAY).put("is_active", false));
		check();
		assertThat(todayCoupon(promotionId).isNull()).isTrue();

		assertThat(update(couponId, TURN_ON).status()).isEqualTo(200);
		check();

		assertUpcoming(coupon(promotionId, TODAY));
	}

	@Test
	@DisplayName("관리자가 먼저 준비한 회차를 확인해도 재고가 늘지 않아 총수량까지만 발급한다")
	void keepsStockPreparedByAdmin() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long promotionId = createActivePromotion(promotion());
		long couponId = createCoupon(promotionId, couponOn(TODAY).put("total_quantity", 10));
		assertThat(prepare(couponId).status()).isEqualTo(200);

		check();

		moveToKoreanTime(TODAY + "T12:00:00");
		List<String> outcomes = insertMembers(11).stream().map(member -> issue(member, couponId).outcome()).toList();
		assertThat(outcomes).filteredOn("201/"::equals).hasSize(10);
		assertThat(outcomes).filteredOn("409/CP002"::equals).hasSize(1);
	}

	@Test
	@DisplayName("같은 이벤트의 어제 회차와 다른 이벤트의 오늘 회차를 받은 회원도 오늘 회차는 201로 받고, 다시 요청하면 409(CP003)이다")
	void issuesOneCouponPerDayAndPromotion() {
		moveToKoreanTime(YESTERDAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());
		check();
		moveToKoreanTime(YESTERDAY + "T12:00:00");
		assertThat(issue(MEMBER, coupon(promotionId, YESTERDAY).get("id").asLong()).status()).isEqualTo(201);
		long other = createActivePromotion(promotion());
		checkAt(TODAY + "T00:03:00");
		moveToKoreanTime(TODAY + "T12:00:00");
		assertThat(issue(MEMBER, coupon(other, TODAY).get("id").asLong()).status()).isEqualTo(201);

		long today = coupon(promotionId, TODAY).get("id").asLong();
		assertThat(issue(MEMBER, today).outcome()).isEqualTo("201/");
		assertThat(issue(MEMBER, today).outcome()).isEqualTo("409/CP003");
	}

	@Test
	@DisplayName("한 이벤트의 만들기가 거듭 실패해도 다른 이벤트의 오늘 회차는 만들고 준비한다")
	void opensOtherPromotionsWhenOneFails() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long failing = createActivePromotion(promotion());
		long other = createActivePromotion(promotion());
		failCreation(failing);

		check();
		check();

		assertThat(eventDates(failing)).isEmpty();
		assertUpcoming(coupon(other, TODAY));
	}

	@Test
	@DisplayName("발급 저장소가 계속 멈춰 있으면 시작 1시간 전이 지난 첫 확인에서 이벤트마다 ID와 날짜를 담은 알림이 하나씩 남고 더 늘지 않는다")
	void alertsOncePerPromotionWhilePreparationKeepsFailing() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long first = createActivePromotion(promotion());
		long second = createActivePromotion(promotion());
		stopStore();

		checkAt(TODAY + "T10:59:00");
		assertThat(alerts()).isEmpty();

		checkAt(TODAY + "T11:04:00");
		assertThat(alerts()).containsExactlyInAnyOrder(alert(first, TODAY), alert(second, TODAY));

		checkAt(TODAY + "T11:09:00");
		assertThat(alerts()).hasSize(2);

		checkAt(TOMORROW + "T11:04:00");
		assertThat(alerts()).containsExactlyInAnyOrder(alert(first, TODAY), alert(second, TODAY),
			alert(first, TOMORROW), alert(second, TOMORROW));
	}

	@ParameterizedTest(name = "{0}에 확인하면 알림 {1}개")
	@CsvSource({"10:59:59, 0", "11:00:00, 1", "11:59:59, 1", "12:00:00, 0"})
	@DisplayName("준비하지 못한 채 확인해도 발급 시작 1시간 전부터 시작 전까지만 알린다")
	void alertsOnlyWithinLastHour(String time, int expected) {
		moveToKoreanTime(TODAY + "T00:03:00");
		createActivePromotion(promotion());
		stopStore();
		check();

		checkAt(TODAY + "T" + time);

		assertThat(alerts()).hasSize(expected);
	}

	@Test
	@DisplayName("알릴 때를 정하는 발급 시작은 이벤트가 아니라 오늘 회차의 것이다")
	void alertsByIssueStartOfTodayCoupon() {
		moveToKoreanTime(TODAY + "T09:00:00");
		long promotionId = createActivePromotion(promotion());
		createCoupon(promotionId, couponOn(TODAY).put("issue_start_time", "15:00"));
		stopStore();

		checkAt(TODAY + "T11:30:00");
		assertThat(alerts()).isEmpty();

		checkAt(TODAY + "T14:00:00");
		assertThat(alerts()).hasSize(1);
	}

	@Test
	@DisplayName("만들기가 실패해 오늘 회차가 없어도 이벤트의 발급 시작 1시간 전부터 시작 전까지 알림이 하나 남는다")
	void alertsOnceWhenCouponCannotBeCreated() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());
		failCreation(promotionId);

		checkAt(TODAY + "T10:59:59");
		assertThat(alerts()).isEmpty();

		checkAt(TODAY + "T11:00:00");
		checkAt(TODAY + "T11:05:00");
		assertThat(eventDates(promotionId)).isEmpty();
		assertThat(alerts()).hasSize(1);
	}

	@Test
	@DisplayName("발급 시작 시각이 되면 오늘 회차가 없는 채 확인이 실패해도 알리지 않는다")
	void doesNotAlertAfterIssueStart() {
		moveToKoreanTime(TODAY + "T00:03:00");
		failCreation(createActivePromotion(promotion()));

		checkAt(TODAY + "T12:00:00");

		assertThat(alerts()).isEmpty();
	}

	@Test
	@DisplayName("제때 준비된 이벤트, 오늘 쉬는 이벤트, 꺼진 이벤트, 어제 끝난 이벤트는 확인이 실패해도 알리지 않는다")
	void doesNotAlertPromotionsThatDoNotOpen() {
		long prepared = openToday();
		long resting = createActivePromotion(promotion());
		createCoupon(resting, couponOn(TODAY).put("is_active", false));
		long turnedOff = createPromotion(promotion());
		createCoupon(turnedOff, couponOn(TODAY));
		long ended = createActivePromotion(promotion().put("end_date", YESTERDAY));
		List.of(prepared, resting, turnedOff, ended).forEach(this::failCreation);
		stopStore();

		checkAt(TODAY + "T11:04:00");

		assertThat(alerts()).isEmpty();
	}

	@Test
	@DisplayName("발급 시작 30분 전에 켜도 다음 확인에서 만들어 준비하므로 알리지 않는다")
	void doesNotAlertPromotionTurnedOnBeforeStart() {
		moveToKoreanTime(TODAY + "T11:30:00");
		long promotionId = createActivePromotion(promotion());

		checkAt(TODAY + "T11:33:00");

		assertUpcoming(coupon(promotionId, TODAY));
		assertThat(alerts()).isEmpty();
	}

	@Test
	@DisplayName("사용 일수가 1이면 그날 하는 한 달 뒤 숙박의 예약에 쓸 수 있고, 23시 59분 59초부터는 EXPIRED이며 견적이 409(CP008)이다")
	void usesCouponForReservationsMadeOnEventDate() {
		long couponId = coupon(openToday(), TODAY).get("id").asLong();
		moveToKoreanTime(TODAY + "T12:00:00");
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		long accommodationId = publishAccommodation(50_000L);

		moveToKoreanTime(TODAY + "T20:00:00");
		assertDiscounted(requestQuote(accommodationId, couponId));

		moveToKoreanTime(TODAY + "T23:59:58");
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("AVAILABLE");
		moveToKoreanTime(TODAY + "T23:59:59");
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("EXPIRED");
		assertThat(requestQuote(accommodationId, couponId).outcome()).isEqualTo("409/CP008");
	}

	@Test
	@DisplayName("사용 일수가 7이면 받은 날을 포함해 일곱째 날까지 쓸 수 있고, 여덟째 날 0시의 견적은 409(CP008)이다")
	void usesCouponForSevenDays() {
		moveToKoreanTime("2026-12-25T00:03:00");
		long promotionId = createActivePromotion(promotion().put("usable_days", 7));
		check();
		long couponId = coupon(promotionId, "2026-12-25").get("id").asLong();
		moveToKoreanTime("2026-12-25T12:00:00");
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		long accommodationId = publishAccommodation(50_000L);
		assertThat(owned(MEMBER, couponId).get("usable_until").asString()).isEqualTo("2026-12-31T14:59:59Z");

		moveToKoreanTime("2026-12-31T20:00:00");
		assertDiscounted(requestQuote(accommodationId, couponId));

		moveToKoreanTime("2027-01-01T00:00:00");
		assertThat(requestQuote(accommodationId, couponId).outcome()).isEqualTo("409/CP008");
	}

	@Test
	@DisplayName("사용 일수가 7인 이벤트의 이틀 회차를 모두 받으면 둘 다 AVAILABLE이고 사용 종료는 하루 차이다")
	void keepsCouponsOfSeveralDaysAvailable() {
		moveToKoreanTime("2026-12-25T00:03:00");
		long promotionId = createActivePromotion(promotion().put("usable_days", 7));
		for (String date : List.of("2026-12-25", "2026-12-26")) {
			checkAt(date + "T00:03:00");
			moveToKoreanTime(date + "T12:00:00");
			assertThat(issue(MEMBER, coupon(promotionId, date).get("id").asLong()).status()).isEqualTo(201);
		}

		JsonNode first = owned(MEMBER, coupon(promotionId, "2026-12-25").get("id").asLong());
		JsonNode second = owned(MEMBER, coupon(promotionId, "2026-12-26").get("id").asLong());
		assertThat(List.of(first, second))
			.allSatisfy(coupon -> assertThat(coupon.get("status").asString()).isEqualTo("AVAILABLE"));
		assertThat(first.get("usable_until").asString()).isEqualTo("2026-12-31T14:59:59Z");
		assertThat(second.get("usable_until").asString()).isEqualTo("2027-01-01T14:59:59Z");
	}

	@Test
	@DisplayName("받은 뒤 이벤트를 꺼도 쿠폰은 AVAILABLE이고, 최소 결제 금액을 채운 견적에서 할인된다")
	void usesCouponAfterPromotionIsTurnedOff() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion().put("min_payment_price", 100_000));
		check();
		long couponId = coupon(promotionId, TODAY).get("id").asLong();
		moveToKoreanTime(TODAY + "T12:00:00");
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		long accommodationId = publishAccommodation(50_000L);

		changePromotion(promotionId, TURN_OFF);

		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("AVAILABLE");
		assertDiscounted(requestQuote(accommodationId, couponId));
	}

	private void check() {
		scheduler.openTodayCoupons();
	}

	private void checkAt(String koreanTime) {
		moveToKoreanTime(koreanTime);
		check();
	}

	/** 켠 뒤 오늘 0시가 지난 첫 확인으로 오늘 회차가 준비된 이벤트 */
	private long openToday() {
		moveToKoreanTime(TODAY + "T00:03:00");
		long promotionId = createActivePromotion(promotion());
		check();
		assertUpcoming(coupon(promotionId, TODAY));
		return promotionId;
	}

	/** 관리자 조회에 나오는 그 날짜의 회차 */
	private JsonNode coupon(long promotionId, String eventDate) {
		JsonNode coupons = getCoupons(promotionId, "?from=" + eventDate + "&to=" + eventDate).data().get("infos");
		if (coupons.size() != 1) {
			throw new AssertionError("Expected one coupon on " + eventDate + ": " + coupons);
		}
		return coupons.get(0);
	}

	/** 12월 24일부터 31일 동안 있는 회차의 날짜 */
	private List<String> eventDates(long promotionId) {
		return StreamSupport
			.stream(getCoupons(promotionId, "?from=2026-12-24").data().get("infos").spliterator(), false)
			.map(coupon -> coupon.get("event_date").asString())
			.toList();
	}

	/** 재고가 준비돼 회원의 이벤트 상세에 시작 전인 오늘 회차로 나옴 */
	private void assertUpcoming(JsonNode coupon) {
		assertThat(coupon.get("stock_prepared").asBoolean()).isTrue();
		long couponId = coupon.get("id").asLong();
		JsonNode shown = todayCoupon(promotionOf(couponId));
		assertThat(shown.at("/id").asLong()).isEqualTo(couponId);
		assertThat(shown.at("/issuance_status").asString()).isEqualTo("UPCOMING");
	}

	/** 2박 10만 원에서 10% 할인된 견적 */
	private void assertDiscounted(Response quote) {
		assertThat(quote.outcome()).isEqualTo("201/");
		assertThat(quote.data().get("subtotal").asLong()).isEqualTo(100_000L);
		assertThat(quote.data().get("discount_amount").asLong()).isEqualTo(10_000L);
	}

	/** 남은 회차 알림의 종류, 이벤트 ID, 이벤트 날짜 */
	private List<String> alerts() {
		return jdbc.queryForList("""
			SELECT CONCAT_WS('/', payload ->> '$.payload.kind', payload ->> '$.payload.promotion_id',
				payload ->> '$.payload.event_date') FROM outbox
			WHERE payload ->> '$.payload.kind' LIKE 'DAILY_COUPON%'
			""", String.class);
	}

	private static String alert(long promotionId, String eventDate) {
		return "DAILY_COUPON_NOT_PREPARED/" + promotionId + "/" + eventDate;
	}

	/** 재고 준비가 쿠폰 Redis의 거절로 실패하는 상태, 실제로 멈춘 Redis는 PromotionCouponOpeningOutageIntegrationTest가 확인 */
	private void stopStore() {
		willThrow(new CouponRedisRejectedException("stopped", new IllegalStateException("stopped")))
			.given(store).close(any());
	}

	/** 그 이벤트의 만들기 단계가 이벤트 행을 잠그다 실패하는 상태, 이벤트 수정과 관리자의 만들기도 실패 */
	private void failCreation(long promotionId) {
		willThrow(new IllegalStateException("The promotion row is not readable"))
			.given(promotionReader).readForUpdate(promotionId);
	}

	/** first가 이벤트 행을 잠근 자리에서, 나중에 시작한 second가 그 잠금을 기다리거나 끝날 때까지 붙잡아 두 일을 겹침 */
	private void overlap(Runnable first, Runnable second) {
		CountDownLatch locked = new CountDownLatch(1);
		AtomicBoolean secondFinished = new AtomicBoolean();
		willAnswer(call -> {
			Object promotion = call.callRealMethod();
			if (locked.getCount() > 0) {
				locked.countDown();
				await().atMost(Duration.ofSeconds(10))
					.until(() -> secondFinished.get() || SharedContainers.hasLockWaits());
			}
			return promotion;
		}).given(promotionReader).readForUpdate(any());

		CompletableFuture<Void> firstRun = CompletableFuture.runAsync(first);
		await().atMost(Duration.ofSeconds(10)).until(() -> locked.getCount() == 0);
		CompletableFuture<Void> secondRun = CompletableFuture.runAsync(second)
			.whenComplete((result, failure) -> secondFinished.set(true));
		CompletableFuture.allOf(firstRun, secondRun).orTimeout(20, TimeUnit.SECONDS).join();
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
