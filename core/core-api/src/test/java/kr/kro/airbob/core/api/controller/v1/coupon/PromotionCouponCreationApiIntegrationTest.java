package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 관리자가 특정 날짜의 회차를 이벤트 값과 다르게 미리 만드는 시나리오 */
@DisplayName("회차 미리 만들기 API")
class PromotionCouponCreationApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final long MISSING_PROMOTION_ID = 999_999L;
	private static final String NEW_YEAR = "2027-01-01";

	// 한국 시간으로 12월 28일 13시, 이벤트의 발급 시작(12시)이 지난 오후
	private static final Instant AFTERNOON = Instant.parse("2026-12-28T04:00:00Z");

	@BeforeEach
	void moveToAfternoon() {
		moveTo(AFTERNOON);
	}

	@Test
	@DisplayName("꺼진 이벤트에 날짜와 수량만 보내 만들면 201과 ID를 받고, 수량만 다르고 나머지는 이벤트 값인 활성 회차가 조회된다")
	void createsCouponWithOnlyQuantityChanged() {
		long promotionId = createPromotion(promotion().put("min_payment_price", 50000)
			.put("max_discount_amount", 20000).put("usable_days", 7));

		Response response = requestCoupon(promotionId, body(NEW_YEAR).put("total_quantity", 500));

		assertThat(response.status()).isEqualTo(201);
		assertThat(response.data().propertyNames()).containsExactly("id");
		assertThat(coupon(promotionId, NEW_YEAR)).isEqualTo(mapper.readTree("""
			{"id":%d,"event_date":"2027-01-01","name":"고객 감사 쿠폰","description":null,
			"discount_type":"PERCENTAGE","discount_value":10,"min_payment_price":50000,"max_discount_amount":20000,
			"issue_start_at":"2027-01-01T03:00:00Z","issue_end_at":"2027-01-01T14:59:59Z",
			"usable_from":"2027-01-01T03:00:00Z","usable_until":"2027-01-07T14:59:59Z","total_quantity":500,
			"is_active":true,"stock_prepared":false}""".formatted(response.data().get("id").asLong())));
		assertThat(jdbc.queryForObject("SELECT created_by FROM coupon", Long.class)).isEqualTo(ADMIN);
	}

	@Test
	@DisplayName("모든 값을 보내면 이벤트 값 대신 보낸 값으로 만든다")
	void createsCouponWithEveryValueChanged() {
		long promotionId = createPromotion(promotion().put("min_payment_price", 50000)
			.put("max_discount_amount", 20000));

		long couponId = createCoupon(promotionId, body(NEW_YEAR).put("name", "새해 쿠폰")
			.put("discount_type", "FIXED_AMOUNT").put("discount_value", 5000).put("max_discount_amount", 7000)
			.put("min_payment_price", 0).put("total_quantity", 50).put("issue_start_time", "10:00:30")
			.put("issue_end_time", "18:00").put("usable_days", 3).put("is_active", false));

		assertThat(coupon(promotionId, NEW_YEAR)).isEqualTo(mapper.readTree("""
			{"id":%d,"event_date":"2027-01-01","name":"새해 쿠폰","description":null,
			"discount_type":"FIXED_AMOUNT","discount_value":5000,"min_payment_price":0,"max_discount_amount":7000,
			"issue_start_at":"2027-01-01T01:00:30Z","issue_end_at":"2027-01-01T09:00:00Z",
			"usable_from":"2027-01-01T01:00:30Z","usable_until":"2027-01-03T14:59:59Z","total_quantity":50,
			"is_active":false,"stock_prepared":false}""".formatted(couponId)));
	}

	@Test
	@DisplayName("날짜가 아닌 값을 모두 null로 보내면 생략한 것과 같다")
	void treatsNullAsOmitted() {
		long promotionId = createPromotion(promotion());
		ObjectNode nulls = body(NEW_YEAR);
		Stream
			.of("name", "discount_type", "discount_value", "max_discount_amount", "min_payment_price", "total_quantity",
				"issue_start_time", "issue_end_time", "usable_days", "is_active")
			.forEach(nulls::putNull);

		createCoupon(promotionId, nulls);
		createCoupon(promotionId, body("2027-01-02"));

		JsonNode coupon = coupon(promotionId, NEW_YEAR);
		for (String field : List.of("name", "discount_type", "discount_value", "max_discount_amount",
			"min_payment_price", "total_quantity", "is_active")) {
			assertThat(coupon.get(field)).as(field).isEqualTo(coupon(promotionId, "2027-01-02").get(field));
		}
		assertThat(coupon.get("issue_start_at").asString()).isEqualTo("2027-01-01T03:00:00Z");
		assertThat(coupon.get("usable_until").asString()).isEqualTo("2027-01-01T14:59:59Z");
	}

	// 배열은 계약에 없지만 받는 표기, 소수 초까지 담을 수 있음
	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"discount_type    | \"PERCENTAGE\"",
		"issue_start_time | \"00:59:59\"",
		"issue_start_time | \"18:00:00\"",
		"issue_end_time   | \"11:59:59\"",
		"issue_end_time   | [17,59,59,900000000]"
	})
	@DisplayName("이벤트 값과 합친 회차가 조건을 어기면 400(CP013)이고 만들지 않는다")
	void rejectsInvalidMergedCoupon(String field, String value) {
		long promotionId = createPromotion(promotion().put("discount_type", "FIXED_AMOUNT").put("discount_value", 5000)
			.put("issue_end_time", "18:00"));
		ObjectNode request = body(NEW_YEAR);
		request.set(field, mapper.readTree(value));

		assertThat(requestCoupon(promotionId, request).outcome()).isEqualTo("400/CP013");

		assertThat(countCoupons()).isZero();
	}

	static Stream<Arguments> outOfRangeFields() {
		return Stream.of(
			Arguments.of("name", "\"" + "쿠".repeat(256) + "\""),
			Arguments.of("name", "\"" + "😀".repeat(128) + "\""),
			Arguments.of("name", "\"   \""),
			Arguments.of("discount_value", "0"),
			Arguments.of("max_discount_amount", "0"),
			Arguments.of("min_payment_price", "-1"),
			Arguments.of("total_quantity", "0"),
			Arguments.of("usable_days", "0"),
			Arguments.of("usable_days", "366"));
	}

	@ParameterizedTest(name = "[{index}] {0}")
	@MethodSource("outOfRangeFields")
	@DisplayName("보낸 값이 이벤트와 같은 필드 범위를 벗어나면 400(C001)이고 error.data에 그 필드가 담기며 만들지 않는다")
	void rejectsOutOfRangeField(String field, String value) {
		long promotionId = createPromotion(promotion());
		ObjectNode request = body(NEW_YEAR);
		request.set(field, mapper.readTree(value));

		Response response = requestCoupon(promotionId, request);

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsOnly(field);
		assertThat(countCoupons()).isZero();
	}

	@Test
	@DisplayName("각 필드는 범위의 끝 값까지 받고, 이름의 길이는 UTF-16 코드 단위로 센다")
	void acceptsBoundaryValues() {
		long promotionId = createPromotion(promotion());
		String longest = "😀".repeat(127) + "쿠";

		createCoupon(promotionId, body(NEW_YEAR).put("name", longest).put("discount_value", 100)
			.put("max_discount_amount", 1).put("min_payment_price", 0).put("total_quantity", 1)
			.put("issue_start_time", "01:00:00").put("issue_end_time", "01:00:01").put("usable_days", 365));

		assertThat(coupon(promotionId, NEW_YEAR).get("name").asString()).isEqualTo(longest);
		assertThat(coupon(promotionId, NEW_YEAR).get("usable_until").asString()).isEqualTo("2027-12-31T14:59:59Z");
	}

	@Test
	@DisplayName("없는 이벤트에 만들면 404(CP020)이다")
	void rejectsMissingPromotion() {
		assertThat(requestCoupon(MISSING_PROMOTION_ID, body(NEW_YEAR)).outcome()).isEqualTo("404/CP020");
	}

	@Test
	@DisplayName("이벤트 날짜를 빼거나 null로 보내면 400(C001)이고 error.data에 event_date가 담긴다")
	void rejectsMissingEventDate() {
		long promotionId = createPromotion(promotion());

		assertThat(List.of(requestCoupon(promotionId, mapper.createObjectNode().put("total_quantity", 500)),
			requestCoupon(promotionId, mapper.createObjectNode().putNull("event_date")))).allSatisfy(response -> {
				assertThat(response.outcome()).isEqualTo("400/C001");
				assertThat(response.errorFields()).containsExactly("event_date");
			});
		assertThat(countCoupons()).isZero();
	}

	@ParameterizedTest
	@ValueSource(strings = {"2027-02-30", "2027-1-1", "2027-01-01T00:00:00Z", ""})
	@DisplayName("이벤트 날짜를 YYYY-MM-DD 날짜로 읽을 수 없으면 400(C004)과 그 필드이고 만들지 않는다")
	void rejectsUnreadableEventDate(String eventDate) {
		Response response = requestCoupon(createPromotion(promotion()), body(eventDate));

		assertThat(response.outcome()).isEqualTo("400/C004");
		assertThat(response.errorFields()).containsExactly("event_date");
		assertThat(countCoupons()).isZero();
	}

	@ParameterizedTest
	@CsvSource({"2026-12-29, 400/CP013", "2026-12-30, 201/", "2026-12-31, 201/", "2027-01-01, 400/CP013"})
	@DisplayName("이벤트의 시작일부터 종료일까지는 만들고, 그 전날과 다음 날은 400(CP013)이다")
	void createsOnlyWithinPromotionPeriod(String eventDate, String outcome) {
		long promotionId = createPromotion(promotion().put("start_date", "2026-12-30").put("end_date", "2026-12-31"));

		assertThat(requestCoupon(promotionId, body(eventDate)).outcome()).isEqualTo(outcome);
	}

	@Test
	@DisplayName("상시 이벤트는 저장할 수 있는 마지막 날의 회차도 만들지만, 사용 종료나 이벤트 날짜가 그날을 넘으면 400(CP013)이다")
	void createsCouponOnLastStorableDate() {
		long promotionId = createPromotion(promotion());

		assertThat(requestCoupon(promotionId, body("9999-12-31").put("usable_days", 2)).outcome())
			.isEqualTo("400/CP013");
		assertThat(requestCoupon(promotionId, body("+10000-01-01")).outcome()).isEqualTo("400/CP013");
		assertThat(requestCoupon(promotionId, body("9999-12-31")).outcome()).isEqualTo("201/");
	}

	@Test
	@DisplayName("비활성 회차라도 그 이벤트에 이미 있는 날짜로 만들면 409(CP019)이고 처음 것만 남으며, 다른 이벤트에는 만들 수 있다")
	void rejectsDuplicateEventDateOnlyInSamePromotion() {
		long promotionId = createPromotion(promotion());
		long couponId = createCoupon(promotionId, body(NEW_YEAR).put("is_active", false));

		assertThat(requestCoupon(promotionId, body(NEW_YEAR)).outcome()).isEqualTo("409/CP019");

		assertThat(coupon(promotionId, NEW_YEAR).get("id").asLong()).isEqualTo(couponId);
		assertThat(requestCoupon(createPromotion(promotion()), body(NEW_YEAR)).outcome()).isEqualTo("201/");
	}

	@Test
	@DisplayName("두 관리자가 같은 이벤트의 같은 날짜로 동시에 만들면 한 명은 201, 다른 한 명은 409(CP019)다")
	void createsOneCouponWhenRequestedTogether() {
		long promotionId = createPromotion(promotion());

		assertThat(callWhilePromotionLocked(promotionId, () -> requestCoupon(promotionId, body(NEW_YEAR)),
			() -> requestCoupon(promotionId, body(NEW_YEAR))))
			.extracting(Response::outcome).containsExactlyInAnyOrder("201/", "409/CP019");

		assertThat(countCoupons()).isOne();
	}

	@Test
	@DisplayName("회차를 시작 전에 지우면 같은 날짜로 다시 만들 수 있다")
	void createsAgainAfterDeletion() {
		long promotionId = createPromotion(promotion());
		long deleted = createCoupon(promotionId, body(NEW_YEAR));
		assertThat(delete(deleted).outcome()).isEqualTo("200/");

		long couponId = createCoupon(promotionId, body(NEW_YEAR));

		assertThat(coupon(promotionId, NEW_YEAR).get("id").asLong()).isEqualTo(couponId).isNotEqualTo(deleted);
	}

	@Test
	@DisplayName("오늘의 발급 시작이 지났으면 날짜만 보낸 만들기는 400(CP013)이고, 시작을 늦춰 보내면 201이다")
	void createsTodayCouponWithPostponedIssueStart() {
		long promotionId = createPromotion(promotion());

		assertThat(requestCoupon(promotionId, body("2026-12-28")).outcome()).isEqualTo("400/CP013");
		assertThat(countCoupons()).isZero();

		assertThat(requestCoupon(promotionId, body("2026-12-28").put("issue_start_time", "15:00")).outcome())
			.isEqualTo("201/");
	}

	@Test
	@DisplayName("발급 시작이 현재와 같으면 400(CP013)이고, 1마이크로초 뒤면 201이다")
	void rejectsIssueStartAtNow() {
		long promotionId = createPromotion(promotion());
		moveTo(Instant.parse("2026-12-28T03:00:00Z"));
		assertThat(requestCoupon(promotionId, body("2026-12-28")).outcome()).isEqualTo("400/CP013");

		moveTo(Instant.parse("2026-12-28T02:59:59.999999Z"));
		assertThat(requestCoupon(promotionId, body("2026-12-28")).outcome()).isEqualTo("201/");
	}

	@Test
	@DisplayName("이벤트 없이 쿠폰을 만들던 주소는 없는 주소와 같은 오류이고 쿠폰을 만들지 않는다")
	void rejectsCreationWithoutPromotion() {
		String request = """
			{"name":"겨울 여행 할인","discount_type":"FIXED_AMOUNT","discount_value":1000,"is_active":true,
			"issue_start_at":"2027-01-05T00:00:00Z","issue_end_at":"2027-01-20T00:00:00Z",
			"usable_from":"2027-01-05T00:00:00Z","usable_until":"2027-01-31T00:00:00Z","total_quantity":10}""";

		Response response = call(ADMIN, json(MockMvcRequestBuilders.post(ADMIN_COUPONS), request));

		assertThat(response)
			.isEqualTo(call(ADMIN, json(MockMvcRequestBuilders.post("/api/v1/admin/missing"), request)));
		assertThat(response.status()).isEqualTo(404);
		assertThat(countCoupons()).isZero();
	}

	/** 이벤트 날짜만 정한 만들기 본문 */
	private ObjectNode body(String eventDate) {
		return mapper.createObjectNode().put("event_date", eventDate);
	}

	/** 관리자 조회에 나오는 그 날짜의 회차 */
	private JsonNode coupon(long promotionId, String eventDate) {
		return getCoupons(promotionId, "?from=" + eventDate + "&to=" + eventDate).data().at("/infos/0");
	}

	private long countCoupons() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Long.class);
	}
}
