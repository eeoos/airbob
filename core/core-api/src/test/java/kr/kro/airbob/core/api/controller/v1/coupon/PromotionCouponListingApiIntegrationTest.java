package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.core.domain.coupon.promotion.PromotionCouponService;

/** 관리자가 이벤트의 회차를 날짜로 조회하는 시나리오 */
@DisplayName("회차 조회 API")
class PromotionCouponListingApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	// 한국 시간으로 12월 28일 0시, UTC로는 아직 27일
	private static final Instant TODAY = Instant.parse("2026-12-27T15:00:00Z");

	@Autowired
	private PromotionCouponService promotionCouponService;

	private long promotionId;

	@BeforeEach
	void createPromotionBeforeToday() {
		promotionId = createActivePromotion(promotion());
		moveTo(TODAY);
	}

	@Test
	@DisplayName("기간을 생략하면 오늘의 한국 날짜부터 이 이벤트의 회차가 준비·활성 여부와 함께 날짜 순서로 나오고 다른 이벤트의 회차는 나오지 않는다")
	void findsCouponsFromToday() {
		long tenDaysLater = createOn("2027-01-07", true);
		long fiveDaysLater = createOn("2027-01-02", false);
		long today = createOn("2026-12-28", true);
		assertThat(prepare(today).status()).isEqualTo(200);
		createCoupon(createPromotion(promotion()), couponOn("2026-12-28"));

		Response response = getCoupons(promotionId, "");

		assertThat(response.status()).isEqualTo(200);
		assertThat(ids(response, "id")).containsExactly(today, fiveDaysLater, tenDaysLater);
		assertThat(texts(response, "event_date")).containsExactly("2026-12-28", "2027-01-02", "2027-01-07");
		assertThat(texts(response, "is_active")).containsExactly("true", "false", "true");
		assertThat(texts(response, "stock_prepared")).containsExactly("true", "false", "false");
	}

	@Test
	@DisplayName("기간을 생략하면 오늘과 30일 뒤까지 나오고, 어제와 31일 뒤는 나오지 않는다")
	void limitsDefaultPeriodToThirtyDaysLater() {
		moveTo(TODAY.minus(Duration.ofDays(1)));
		createOn("2026-12-27", true);
		createOn("2026-12-28", true);
		createOn("2027-01-27", true);
		createOn("2027-01-28", true);
		moveTo(TODAY);

		assertThat(texts(getCoupons(promotionId, ""), "event_date")).containsExactly("2026-12-28", "2027-01-27");
	}

	@Test
	@DisplayName("to만 생략하면 from부터 30일 뒤까지 나온다")
	void limitsPeriodFromStartDate() {
		createOn("2026-12-31", true);
		createOn("2027-01-01", true);
		createOn("2027-01-31", true);
		createOn("2027-02-01", true);

		assertThat(texts(getCoupons(promotionId, "?from=2027-01-01"), "event_date"))
			.containsExactly("2027-01-01", "2027-01-31");
	}

	@Test
	@DisplayName("공백뿐인 기간은 생략한 것과 같다")
	void treatsBlankPeriodAsOmitted() {
		long today = createOn("2026-12-28", true);

		assertThat(ids(getCoupons(promotionId, "?from=&to= "), "id")).containsExactly(today);
	}

	@Test
	@DisplayName("총수량이 100인 회차에 저장된 발급이 100건, 30건, 없음이면 saved_count는 100, 30, 0이고 total_quantity는 모두 100이다")
	void showsSavedCountOfEachCoupon() {
		moveToKoreanTime("2026-12-27T09:00:00");
		long yesterday = createOn("2026-12-27", true);
		long today = createOn("2026-12-28", true);
		createOn("2026-12-29", true);
		assertThat(List.of(prepare(yesterday), prepare(today))).extracting(Response::status).containsOnly(200);
		moveToKoreanTime("2026-12-27T13:00:00");
		issueToNewMembers(yesterday, 100);
		moveToKoreanTime("2026-12-28T13:00:00");
		issueToNewMembers(today, 30);

		Response response = getCoupons(promotionId, "?from=2026-12-27&to=2026-12-29");

		assertThat(response.status()).isEqualTo(200);
		assertThat(texts(response, "event_date")).containsExactly("2026-12-27", "2026-12-28", "2026-12-29");
		assertThat(texts(response, "saved_count")).containsExactly("100", "30", "0");
		assertThat(texts(response, "total_quantity")).containsOnly("100");
	}

	@Test
	@DisplayName("두 회원이 201을 받았어도 한 건만 저장됐으면 saved_count는 1이고, 나머지가 저장되면 2다")
	void countsOnlySavedIssues() {
		acknowledgeWithoutSaving();
		long today = createOn("2026-12-28", true);
		assertThat(prepare(today).status()).isEqualTo(200);
		moveToKoreanTime("2026-12-28T13:00:00");
		assertThat(List.of(issue(MEMBER, today), issue(OTHER, today))).extracting(Response::status).containsOnly(201);

		saveWaiting(MEMBER);
		Response oneSaved = getCoupons(promotionId, "");
		saveWaiting(OTHER);
		Response allSaved = getCoupons(promotionId, "");

		assertThat(List.of(oneSaved, allSaved)).extracting(Response::status).containsOnly(200);
		assertThat(texts(oneSaved, "saved_count")).containsExactly("1");
		assertThat(texts(allSaved, "saved_count")).containsExactly("2");
	}

	@Test
	@DisplayName("기간을 보낸 조회의 SQL은 회차가 하나든 서른하나든 이벤트, 회차, 저장된 발급 수를 한 번씩 읽는 세 번이다")
	void readsSavedCountsOnce() {
		LocalDate from = LocalDate.parse("2026-12-28");
		LocalDate to = LocalDate.parse("2027-01-27");
		from.datesUntil(to.plusDays(1)).forEach(date -> createOn(date.toString(), true));
		long oneCoupon = createActivePromotion(promotion());
		createCoupon(oneCoupon, couponOn("2026-12-28"));

		assertThat(countSql(() -> assertThat(promotionCouponService.getCoupons(oneCoupon, from, to)).hasSize(1)))
			.isEqualTo(3);
		assertThat(countSql(() -> assertThat(promotionCouponService.getCoupons(promotionId, from, to)).hasSize(31)))
			.isEqualTo(3);
	}

	@Test
	@DisplayName("발급이 끝난 회차도 그 날짜로 조회하면 고친 설정과 함께 나온다")
	void showsEndedCouponWithItsSettings() {
		long couponId = createOn("2026-12-28", true);
		assertThat(update(couponId, "{\"description\":\"안내\",\"min_payment_price\":50000}").status()).isEqualTo(200);
		moveTo(Instant.parse("2027-01-10T00:00:00Z"));

		assertThat(getCoupons(promotionId, "?from=2026-12-28&to=2026-12-28").data().get("infos").get(0))
			.isEqualTo(mapper.readTree(
				"""
					{"id":%d,"event_date":"2026-12-28","name":"고객 감사 쿠폰","description":"안내",
					"discount_type":"PERCENTAGE","discount_value":10,"min_payment_price":50000,"max_discount_amount":null,
					"issue_start_at":"2026-12-28T03:00:00Z","issue_end_at":"2026-12-28T14:59:59Z",
					"usable_from":"2026-12-28T03:00:00Z","usable_until":"2026-12-28T14:59:59Z","total_quantity":100,
					"saved_count":0,"is_active":true,"stock_prepared":false}"""
					.formatted(couponId)));
	}

	@Test
	@DisplayName("회차가 없는 기간은 200과 빈 목록이고, 없는 이벤트는 404(CP020)다")
	void distinguishesEmptyPeriodFromMissingPromotion() {
		createOn("2026-12-28", true);

		Response response = getCoupons(promotionId, "?from=2027-03-01&to=2027-03-31");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data().get("infos").isArray()).isTrue();
		assertThat(response.data().get("infos").isEmpty()).isTrue();
		assertThat(getCoupons(999_999L, "").outcome()).isEqualTo("404/CP020");
	}

	@ParameterizedTest
	@ValueSource(strings = {"?from=2027-01-01&to=2027-01-31", "?from=2027-01-01&to=2027-01-01", "?from=9999-12-31"})
	@DisplayName("두 날을 포함해 31일까지와 저장할 수 있는 마지막 날짜는 조회할 수 있다")
	void acceptsPeriodUpToThirtyOneDays(String query) {
		assertThat(getCoupons(promotionId, query).outcome()).isEqualTo("200/");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"?from=2027-01-01&to=2027-02-01 | from,to",
		"?from=2027-01-02&to=2027-01-01 | from,to",
		"?to=2027-01-31 | from"
	})
	@DisplayName("31일을 넘거나 시작이 끝보다 늦거나 끝만 보내면 400(C001)이고 error.data에 그 매개변수가 담긴다")
	void rejectsInvalidPeriod(String query, String fields) {
		Response response = getCoupons(promotionId, query);

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly(fields.split(","));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"?from=2027-02-30 | from",
		"?from=2027-02-30&to=2027-03-01 | from",
		"?from=2027-01-01&to=20270131 | to",
		"?from=2027-01-01T00:00:00Z | from"
	})
	@DisplayName("YYYY-MM-DD 날짜로 읽을 수 없으면 400(C004)이고 error.data에 그 매개변수가 담긴다")
	void rejectsUnreadableDate(String query, String field) {
		Response response = getCoupons(promotionId, query);

		assertThat(response.outcome()).isEqualTo("400/C004");
		assertThat(response.errorFields()).containsExactly(field);
	}

	@ParameterizedTest
	@ValueSource(strings = {"+10000-01-01", "+999999999-12-31"})
	@DisplayName("저장할 수 있는 마지막 날짜보다 늦은 날짜로 조회하면 400(C001)이고 error.data에 그 매개변수가 담긴다")
	void rejectsDateBeyondStorableYear(String date) {
		Response response = call(ADMIN, MockMvcRequestBuilders.get(PROMOTION_COUPONS, promotionId).param("from", date));

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly("from");
	}

	/** 그 날짜의 회차, 활성 여부를 뺀 값은 이벤트 값 */
	private long createOn(String eventDate, boolean active) {
		return createCoupon(promotionId, couponOn(eventDate).put("is_active", active));
	}

	/** 쿠폰을 받은 적 없는 새 회원 count명에게 발급하고 저장 */
	private void issueToNewMembers(long couponId, int count) {
		assertThat(insertMembers(count).stream().map(memberId -> issue(memberId, couponId).outcome()))
			.containsOnly("201/");
	}

	private List<String> texts(Response response, String field) {
		return StreamSupport.stream(response.data().get("infos").spliterator(), false)
			.map(item -> item.get(field).asString()).toList();
	}
}
