package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@DisplayName("매일 여는 쿠폰 이벤트 명세의 HTTP·MySQL 계약")
class DailyCouponApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	// 한국 시간으로 12월 28일 0시, UTC로는 아직 27일
	private static final Instant TODAY = Instant.parse("2026-12-27T15:00:00Z");

	@Test
	@DisplayName("기간을 생략하면 오늘의 한국 날짜부터 이벤트 캠페인이 준비·활성 여부와 함께 날짜 순서로 나오고 일반 캠페인은 나오지 않는다")
	void findsCampaignsFromToday() {
		moveTo(TODAY);
		long tenDaysLater = createEvent("2027-01-07", true);
		long fiveDaysLater = createEvent("2027-01-02", false);
		long today = createEvent("2026-12-28", true);
		assertThat(prepare(today).status()).isEqualTo(200);
		createPrepared(campaign());

		Response response = getDailyCoupons("");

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
		createEvent("2026-12-27", true);
		createEvent("2026-12-28", true);
		createEvent("2027-01-27", true);
		createEvent("2027-01-28", true);
		moveTo(TODAY);

		assertThat(texts(getDailyCoupons(""), "event_date")).containsExactly("2026-12-28", "2027-01-27");
	}

	@Test
	@DisplayName("to만 생략하면 from부터 30일 뒤까지 나온다")
	void limitsPeriodFromStartDate() {
		moveTo(TODAY);
		createEvent("2026-12-31", true);
		createEvent("2027-01-01", true);
		createEvent("2027-01-31", true);
		createEvent("2027-02-01", true);

		assertThat(texts(getDailyCoupons("?from=2027-01-01"), "event_date"))
			.containsExactly("2027-01-01", "2027-01-31");
	}

	@Test
	@DisplayName("발급이 끝난 이벤트 캠페인도 그 날짜로 조회하면 설정과 함께 나온다")
	void showsEndedCampaignWithItsSettings() {
		moveTo(TODAY);
		long couponId = create(eventCampaign("2026-12-28", "2026-12-28T12:00:00+09:00")
			.put("description", "안내").put("issue_end_at", "2026-12-28T14:59:59Z").put("min_payment_price", 50000));
		moveTo(Instant.parse("2027-01-10T00:00:00Z"));

		assertThat(getDailyCoupons("?from=2026-12-28&to=2026-12-28").data().get("infos").get(0))
			.isEqualTo(mapper.readTree(
				"""
					{"id":%d,"event_date":"2026-12-28","name":"겨울 여행 할인","description":"안내",
					"discount_type":"FIXED_AMOUNT","discount_value":1000,"min_payment_price":50000,"max_discount_amount":null,
					"issue_start_at":"2026-12-28T03:00:00Z","issue_end_at":"2026-12-28T14:59:59Z",
					"usable_from":"2027-01-05T00:00:00Z","usable_until":"2027-01-31T00:00:00Z","total_quantity":10,
					"is_active":true,"stock_prepared":false}"""
					.formatted(couponId)));
	}

	@Test
	@DisplayName("이벤트 캠페인이 없는 기간은 200과 빈 목록이다")
	void returnsEmptyListForPeriodWithoutCampaigns() {
		moveTo(TODAY);
		createEvent("2026-12-28", true);

		Response response = getDailyCoupons("?from=2027-03-01&to=2027-03-31");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data().get("infos").isArray()).isTrue();
		assertThat(response.data().get("infos").isEmpty()).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {"?from=2027-01-01&to=2027-01-31", "?from=2027-01-01&to=2027-01-01", "?from=9999-12-31"})
	@DisplayName("두 날을 포함해 31일까지와 저장할 수 있는 마지막 날짜는 조회할 수 있다")
	void acceptsPeriodUpToThirtyOneDays(String query) {
		assertThat(getDailyCoupons(query).outcome()).isEqualTo("200/");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"?from=2027-01-01&to=2027-02-01 | from,to",
		"?from=2027-01-02&to=2027-01-01 | from,to",
		"?to=2027-01-31 | from"
	})
	@DisplayName("31일을 넘거나 시작이 끝보다 늦거나 끝만 보내면 400(C001)이고 error.data에 그 매개변수가 담긴다")
	void rejectsInvalidPeriod(String query, String fields) {
		Response response = getDailyCoupons(query);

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
		Response response = getDailyCoupons(query);

		assertThat(response.outcome()).isEqualTo("400/C004");
		assertThat(response.errorFields()).containsExactly(field);
	}

	@ParameterizedTest
	@ValueSource(strings = {"+10000-01-01", "+999999999-12-31"})
	@DisplayName("저장할 수 있는 마지막 날짜보다 늦은 날짜로 조회하면 400(C001)이고 error.data에 그 매개변수가 담긴다")
	void rejectsDateBeyondStorableYear(String date) {
		Response response = call(ADMIN, MockMvcRequestBuilders.get(DAILY_COUPONS).param("from", date));

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly("from");
	}

	@Test
	@DisplayName("이벤트 캠페인 조회는 로그인하지 않으면 401(M004), 일반 회원이면 403(M006)으로 기간 검사보다 먼저 거절한다")
	void rejectsNonAdminBeforePeriodCheck() {
		assertThat(call(null, MockMvcRequestBuilders.get(DAILY_COUPONS + "?to=2027-01-31")).outcome())
			.isEqualTo("401/M004");
		assertThat(call(MEMBER, MockMvcRequestBuilders.get(DAILY_COUPONS + "?to=2027-01-31")).outcome())
			.isEqualTo("403/M006");
	}

	/** 그 날짜의 한국 시간 낮 12시에 발급을 시작하는 이벤트 캠페인 */
	private long createEvent(String eventDate, boolean active) {
		return create(eventCampaign(eventDate, eventDate + "T12:00:00+09:00").put("is_active", active)
			.put("issue_end_at", "2027-02-28T00:00:00Z").put("usable_until", "2027-02-28T00:00:00Z"));
	}

	private List<String> texts(Response response, String field) {
		return StreamSupport.stream(response.data().get("infos").spliterator(), false)
			.map(item -> item.get(field).asString()).toList();
	}
}
