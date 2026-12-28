package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 관리자의 이벤트 만들기·조회·수정과 관리 API 전체의 권한 시나리오
 * 이미지와 켜기는 PromotionImageApiIntegrationTest가, 삭제는 PromotionDeletionApiIntegrationTest가 확인
 */
@DisplayName("이벤트 관리 API")
class PromotionManagementApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final long MISSING_PROMOTION_ID = 999_999L;

	@Test
	@DisplayName("모든 값을 보내 만들면 201과 ID를 받고, 상세는 보낸 값 그대로 꺼져 있고 이미지가 없으며 만든 관리자가 남는다")
	void createsInactivePromotion() {
		Response response = requestPromotion(promotion().put("description", "매일 정오에 100장").put("end_date", "2026-12-31")
			.put("display_order", 3).put("max_discount_amount", 20000).put("min_payment_price", 50000)
			.put("usable_days", 7));

		assertThat(response.status()).isEqualTo(201);
		assertThat(response.data().propertyNames()).containsExactly("id");
		assertThat(response.data().get("id").isNumber()).isTrue();
		long id = response.data().get("id").asLong();
		Response detail = getPromotion(id);
		assertThat(detail.status()).isEqualTo(200);
		assertThat(detail.data()).isEqualTo(mapper.readTree("""
			{"id":%d,"name":"매일 정오 쿠폰","coupon_name":"고객 감사 쿠폰","description":"매일 정오에 100장",
			"image_url":null,"start_date":"2026-12-25","end_date":"2026-12-31","is_active":false,"display_order":3,
			"discount_type":"PERCENTAGE","discount_value":10,"max_discount_amount":20000,"min_payment_price":50000,
			"total_quantity":100,"issue_start_time":"12:00:00","issue_end_time":"23:59:59","usable_days":7,
			"applies_from":null}"""
			.formatted(id)));
		assertThat(jdbc.queryForObject("SELECT created_by FROM promotion", Long.class)).isEqualTo(ADMIN);
	}

	@Test
	@DisplayName("만들면서 켜려고 하면 400(C001)이고 error.data에 is_active가 담기며 만들어지지 않는다")
	void rejectsActivationOnCreation() {
		Response response = requestPromotion(promotion().put("is_active", true));

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly("is_active");
		assertThat(countPromotions()).isZero();
	}

	@ParameterizedTest
	@ValueSource(strings = {"name", "coupon_name", "start_date", "discount_type", "discount_value", "total_quantity",
		"issue_start_time", "issue_end_time", "usable_days"})
	@DisplayName("필수 필드를 빼거나 null로 보내면 400(C001)이고 error.data에 그 필드가 담기며 만들어지지 않는다")
	void rejectsMissingField(String field) {
		ObjectNode omitted = promotion();
		omitted.remove(field);

		for (Response response : List.of(requestPromotion(omitted), requestPromotion(promotion().putNull(field)))) {
			assertThat(response.outcome()).isEqualTo("400/C001");
			assertThat(response.errorFields()).containsExactly(field);
		}
		assertThat(countPromotions()).isZero();
	}

	@Test
	@DisplayName("선택 필드를 모두 빼면 설명과 금액 조건은 null이고 종료일은 9999-12-31이다")
	void createsWithoutOptionalFields() {
		JsonNode detail = getPromotion(createPromotion(promotion())).data();

		assertThat(detail.get("description").isNull()).isTrue();
		assertThat(detail.get("min_payment_price").isNull()).isTrue();
		assertThat(detail.get("max_discount_amount").isNull()).isTrue();
		assertThat(detail.get("end_date").asString()).isEqualTo("9999-12-31");
	}

	static Stream<Arguments> outOfRangeFields() {
		return Stream.of(
			Arguments.of("name", "\"" + "쿠".repeat(256) + "\""),
			Arguments.of("name", "\"   \""),
			Arguments.of("coupon_name", "\"" + "쿠".repeat(256) + "\""),
			Arguments.of("coupon_name", "\"\""),
			Arguments.of("description", "\"" + "쿠".repeat(1001) + "\""),
			Arguments.of("display_order", "-1"),
			Arguments.of("discount_value", "0"),
			Arguments.of("max_discount_amount", "0"),
			Arguments.of("min_payment_price", "-1"),
			Arguments.of("total_quantity", "0"),
			Arguments.of("usable_days", "0"),
			Arguments.of("usable_days", "366"));
	}

	@ParameterizedTest(name = "[{index}] {0}")
	@MethodSource("outOfRangeFields")
	@DisplayName("필드가 범위를 벗어나면 만들기와 수정 모두 400(C001)이고 error.data에 그 필드가 담기며 아무것도 바뀌지 않는다")
	void rejectsOutOfRangeField(String field, String value) {
		long id = createPromotion(promotion());
		JsonNode before = getPromotion(id).data();
		ObjectNode body = promotion();
		body.set(field, mapper.readTree(value));

		Response creation = requestPromotion(body);
		Response update = updatePromotion(id,
			"{\"issue_end_time\":\"18:00\",\"%s\":%s}".formatted(field, value));

		assertThat(List.of(creation, update)).allSatisfy(response -> {
			assertThat(response.outcome()).isEqualTo("400/C001");
			assertThat(response.errorFields()).containsOnly(field);
		});
		assertThat(countPromotions()).isOne();
		assertThat(getPromotion(id).data()).isEqualTo(before);
	}

	@Test
	@DisplayName("각 필드는 범위의 끝 값까지 받는다")
	void acceptsBoundaryValues() {
		String longest = "쿠".repeat(255);
		String description = "쿠".repeat(1000);

		JsonNode smallest = getPromotion(createPromotion(promotion().put("name", longest).put("coupon_name", longest)
			.put("description", description).put("display_order", 0).put("discount_value", 1)
			.put("max_discount_amount", 1).put("min_payment_price", 0).put("total_quantity", 1)
			.put("usable_days", 1))).data();

		assertThat(smallest.get("name").asString()).isEqualTo(longest);
		assertThat(smallest.get("coupon_name").asString()).isEqualTo(longest);
		assertThat(smallest.get("description").asString()).isEqualTo(description);
		assertThat(smallest.get("display_order").asInt()).isZero();
		assertThat(smallest.get("min_payment_price").asInt()).isZero();
		assertThat(requestPromotion(promotion().put("discount_value", 100).put("usable_days", 365)).status())
			.isEqualTo(201);
	}

	// 배열은 계약에 없지만 받는 표기, 소수 초까지 담을 수 있어 초 단위 열에 저장하면 반올림
	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"issue_start_time | \"00:59:59\"",
		"issue_end_time   | \"12:00:00\"",
		"issue_end_time   | \"11:59:59\"",
		"issue_end_time   | [23,59,59,900000000]",
		"discount_value   | 101",
		"end_date         | \"2026-12-24\"",
		"end_date         | \"+10000-01-01\"",
		"start_date       | \"0999-12-31\"",
		"start_date       | \"-0001-01-01\""
	})
	@DisplayName("회차를 열 수 없는 값은 만들기와 수정 모두 400(CP013)이고 아무것도 바뀌지 않는다")
	void rejectsPromotionThatCannotOpen(String field, String value) {
		long id = createPromotion(promotion());
		JsonNode before = getPromotion(id).data();
		ObjectNode body = promotion();
		body.set(field, mapper.readTree(value));

		assertThat(requestPromotion(body).outcome()).isEqualTo("400/CP013");
		assertThat(updatePromotion(id, "{\"name\":\"새 이름\",\"%s\":%s}".formatted(field, value)).outcome())
			.isEqualTo("400/CP013");
		assertThat(countPromotions()).isOne();
		assertThat(getPromotion(id).data()).isEqualTo(before);
	}

	@Test
	@DisplayName("발급 시작은 01:00:00부터 받고, 시작일과 종료일이 같은 하루짜리 이벤트도 만든다")
	void createsOneDayPromotionFromEarliestIssueStart() {
		JsonNode detail = getPromotion(createPromotion(promotion().put("issue_start_time", "01:00:00")
			.put("start_date", "2026-12-25").put("end_date", "2026-12-25"))).data();

		assertThat(detail.get("issue_start_time").asString()).isEqualTo("01:00:00");
		assertThat(detail.get("start_date").asString()).isEqualTo("2026-12-25");
		assertThat(detail.get("end_date").asString()).isEqualTo("2026-12-25");
	}

	@Test
	@DisplayName("정액 할인을 종류만 정률로 바꿔 할인 값이 100을 넘으면 400(CP013)이고 함께 보낸 이름도 바뀌지 않는다")
	void rejectsPercentageAboveHundredAfterMerge() {
		long id = createPromotion(promotion().put("discount_type", "FIXED_AMOUNT").put("discount_value", 5000));
		JsonNode before = getPromotion(id).data();

		Response response = updatePromotion(id, "{\"name\":\"새 이름\",\"discount_type\":\"PERCENTAGE\"}");

		assertThat(response.outcome()).isEqualTo("400/CP013");
		assertThat(getPromotion(id).data()).isEqualTo(before);
	}

	@Test
	@DisplayName("발급 시각은 초를 생략해 보낼 수 있고 응답은 초까지 나온다")
	void acceptsIssueTimeWithoutSeconds() {
		long id = createPromotion(promotion().put("issue_end_time", "18:00"));
		assertThat(getPromotion(id).data().get("issue_end_time").asString()).isEqualTo("18:00:00");

		assertThat(updatePromotion(id, "{\"issue_start_time\":\"13:00\"}").status()).isEqualTo(200);
		assertThat(getPromotion(id).data().get("issue_start_time").asString()).isEqualTo("13:00:00");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"issue_end_time   | \"24:00\"",
		"issue_end_time   | \"2026-12-28T13:00:00Z\"",
		"issue_start_time | \"9:00\"",
		"end_date         | \"2027-02-30\"",
		"end_date         | \"2026-12-31T15:00:00Z\"",
		"end_date         | \"\"",
		"start_date       | \"20261225\"",
		"start_date       | 20000"
	})
	@DisplayName("날짜와 발급 시각을 정해진 형식으로 읽지 못하면 만들기와 수정 모두 400(C004)이고 error.data에 그 필드가 담긴다")
	void rejectsUnreadableDateOrTime(String field, String value) {
		long id = createPromotion(promotion());
		JsonNode before = getPromotion(id).data();
		ObjectNode body = promotion();
		body.set(field, mapper.readTree(value));

		assertThat(List.of(requestPromotion(body), updatePromotion(id, "{\"%s\":%s}".formatted(field, value))))
			.allSatisfy(response -> {
				assertThat(response.outcome()).isEqualTo("400/C004");
				assertThat(response.errorFields()).containsExactly(field);
			});
		assertThat(countPromotions()).isOne();
		assertThat(getPromotion(id).data()).isEqualTo(before);
	}

	@Test
	@DisplayName("종료일을 null로 보내 만들면 상시 이벤트이고, 종료일을 정했다가 9999-12-31로 되돌릴 수 있다")
	void returnsToPerpetualPromotion() {
		long id = createPromotion(promotion().putNull("end_date"));
		assertThat(getPromotion(id).data().get("end_date").asString()).isEqualTo("9999-12-31");

		assertThat(updatePromotion(id, "{\"end_date\":\"2026-12-31\"}").data().get("end_date").asString())
			.isEqualTo("2026-12-31");
		assertThat(updatePromotion(id, "{\"end_date\":\"9999-12-31\"}").data().get("end_date").asString())
			.isEqualTo("9999-12-31");
	}

	@Test
	@DisplayName("노출 순서를 생략하면 가장 큰 값보다 1 큰 값을 가지고, 이벤트가 없으면 1이다")
	void placesNewPromotionLast() {
		long first = createPromotion(promotion());
		createPromotion(promotion().put("display_order", 5));
		long last = createPromotion(promotion());

		assertThat(getPromotion(first).data().get("display_order").asInt()).isEqualTo(1);
		assertThat(getPromotion(last).data().get("display_order").asInt()).isEqualTo(6);
	}

	@Test
	@DisplayName("가장 큰 노출 순서 뒤에는 자리가 없어, 순서를 생략하면 400(CP013)이고 순서를 정하면 만든다")
	void rejectsOmittedOrderAfterLargestValue() {
		createPromotion(promotion().put("display_order", Integer.MAX_VALUE));

		assertThat(requestPromotion(promotion()).outcome()).isEqualTo("400/CP013");
		assertThat(requestPromotion(promotion().put("display_order", 1)).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("이미 있는 노출 순서로 바꿀 수 있다")
	void allowsSameDisplayOrder() {
		long first = createPromotion(promotion().put("display_order", 1));
		long second = createPromotion(promotion().put("display_order", 5));

		assertThat(updatePromotion(second, "{\"display_order\":1}").status()).isEqualTo(200);

		assertThat(getPromotion(first).data().get("display_order").asInt()).isEqualTo(1);
		assertThat(getPromotion(second).data().get("display_order").asInt()).isEqualTo(1);
	}

	@Test
	@DisplayName("목록에는 켜진, 꺼진, 끝난 이벤트가 노출 순서대로 모두 나오고 순서가 같으면 나중에 만든 이벤트가 먼저다")
	void listsEveryPromotionInDisplayOrder() {
		long active = createActivePromotion(promotion().put("display_order", 2));
		long inactive = createPromotion(promotion().put("display_order", 2));
		long ended = createPromotion(promotion().put("display_order", 1).put("start_date", "2026-12-01")
			.put("end_date", "2026-12-31"));

		Response response = call(ADMIN, MockMvcRequestBuilders.get(ADMIN_PROMOTIONS));

		assertThat(response.status()).isEqualTo(200);
		assertThat(ids(response, "id")).containsExactly(ended, inactive, active);
		assertThat(response.data().get("infos").get(0))
			.isEqualTo(((ObjectNode)getPromotion(ended).data()).without("applies_from"));
		assertThat(response.data().get("infos").get(1).get("is_active").asBoolean()).isFalse();
		assertThat(response.data().get("infos").get(2).get("is_active").asBoolean()).isTrue();
	}

	@Test
	@DisplayName("없는 이벤트의 상세 조회와 수정은 404(CP020)다")
	void rejectsMissingPromotion() {
		assertThat(getPromotion(MISSING_PROMOTION_ID).outcome()).isEqualTo("404/CP020");
		assertThat(updatePromotion(MISSING_PROMOTION_ID, "{\"name\":\"새 이름\"}").outcome()).isEqualTo("404/CP020");
	}

	@Test
	@DisplayName("보낸 필드만 바뀌고 null로 보낸 필드는 유지되며, 응답은 상세와 같고 바꾼 관리자가 남는다")
	void changesOnlySentFields() {
		long id = createPromotion(promotion().put("end_date", "2026-12-31"));
		ObjectNode expected = ((ObjectNode)getPromotion(id).data()).put("total_quantity", 200);
		jdbc.update("UPDATE promotion SET updated_by = NULL");

		Response response = updatePromotion(id, "{\"end_date\":null,\"total_quantity\":200}");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data()).isEqualTo(expected);
		assertThat(getPromotion(id).data()).isEqualTo(expected);
		assertThat(jdbc.queryForObject("SELECT updated_by FROM promotion", Long.class)).isEqualTo(ADMIN);
	}

	@Test
	@DisplayName("켜짐 여부를 뺀 모든 필드를 보내면 모두 바뀐다")
	void changesEveryField() {
		long id = createPromotion(promotion());

		Response response = updatePromotion(id, """
			{"name":"새해 이벤트","coupon_name":"새해 쿠폰","description":"새해 이틀","start_date":"2027-01-01",
			"end_date":"2027-01-02","display_order":9,"discount_type":"FIXED_AMOUNT","discount_value":5000,
			"max_discount_amount":7000,"min_payment_price":30000,"total_quantity":50,"issue_start_time":"10:00:30",
			"issue_end_time":"18:00","usable_days":7}""");

		assertThat(response.status()).isEqualTo(200);
		assertThat(getPromotion(id).data()).isEqualTo(mapper.readTree("""
			{"id":%d,"name":"새해 이벤트","coupon_name":"새해 쿠폰","description":"새해 이틀","image_url":null,
			"start_date":"2027-01-01","end_date":"2027-01-02","is_active":false,"display_order":9,
			"discount_type":"FIXED_AMOUNT","discount_value":5000,"max_discount_amount":7000,"min_payment_price":30000,
			"total_quantity":50,"issue_start_time":"10:00:30","issue_end_time":"18:00:00","usable_days":7,
			"applies_from":"2027-01-01"}"""
			.formatted(id)));
	}

	@Test
	@DisplayName("두 관리자가 서로 다른 필드를 동시에 고치면 두 변경이 모두 남는다")
	void keepsBothConcurrentChanges() {
		long id = createPromotion(promotion());

		List<Response> responses = callWhilePromotionLocked(id, () -> updatePromotion(id, "{\"total_quantity\":200}"),
			() -> updatePromotion(id, "{\"name\":\"새 이름\"}"));

		assertThat(responses).extracting(Response::status).containsExactly(200, 200);
		assertThat(getPromotion(id).data().get("total_quantity").asInt()).isEqualTo(200);
		assertThat(getPromotion(id).data().get("name").asString()).isEqualTo("새 이름");
	}

	@Test
	@DisplayName("오늘과 내일의 회차가 있으면 상세의 applies_from은 모레이고, 꺼진 이벤트도 같으며 다른 이벤트의 회차는 보지 않는다")
	void appliesFromFirstDateWithoutCoupon() {
		moveToKoreanTime("2026-12-28T09:00:00");
		long active = createActivePromotion(promotion());
		long inactive = createPromotion(promotion());
		for (String date : List.of("2026-12-28", "2026-12-29", "2026-12-31")) {
			createCoupon(active, couponOn(date));
			createCoupon(inactive, couponOn(date).put("is_active", false));
		}
		long withoutCoupons = createPromotion(promotion());

		assertThat(appliesFrom(active)).isEqualTo("2026-12-30");
		assertThat(appliesFrom(inactive)).isEqualTo("2026-12-30");
		assertThat(appliesFrom(withoutCoupons)).isEqualTo("2026-12-28");
	}

	@ParameterizedTest(name = "{0}이면 {1}")
	@CsvSource({"2026-12-28T00:00:00, 2026-12-28", "2026-12-28T11:59:59, 2026-12-28",
		"2026-12-28T12:00:00, 2026-12-29", "2026-12-28T23:59:59, 2026-12-29"})
	@DisplayName("오늘 회차가 없으면 이벤트의 발급 시작 전까지 오늘이고 시작 시각부터 내일이다")
	void appliesFromTomorrowSinceIssueStart(String koreanTime, String expected) {
		moveToKoreanTime(koreanTime);

		assertThat(appliesFrom(createPromotion(promotion()))).isEqualTo(expected);
	}

	@Test
	@DisplayName("시작 전인 이벤트의 applies_from은 시작일이고, 마지막 날의 회차가 있거나 마지막 날의 발급이 시작된 이벤트는 null이다")
	void appliesOnlyWithinPeriod() {
		moveToKoreanTime("2026-12-28T09:00:00");
		long upcoming = createPromotion(promotion().put("start_date", "2027-01-01").put("end_date", "2027-01-03"));
		long lastDayCreated = createPromotion(promotion().put("end_date", "2026-12-28"));
		createCoupon(lastDayCreated, couponOn("2026-12-28"));
		long lastDay = createPromotion(promotion().put("end_date", "2026-12-28"));

		assertThat(appliesFrom(upcoming)).isEqualTo("2027-01-01");
		assertThat(getPromotion(lastDayCreated).data().get("applies_from").isNull()).isTrue();
		assertThat(appliesFrom(lastDay)).isEqualTo("2026-12-28");

		moveToKoreanTime("2026-12-28T12:00:00");
		assertThat(getPromotion(lastDay).data().get("applies_from").isNull()).isTrue();
	}

	@Test
	@DisplayName("수정 응답의 applies_from은 바꾼 발급 시작과 기간으로 정한다")
	void returnsAppliesFromOfChangedPromotion() {
		moveToKoreanTime("2026-12-28T12:00:00");
		long id = createPromotion(promotion());

		assertThat(updatePromotion(id, "{\"issue_start_time\":\"13:00\"}").data().get("applies_from").asString())
			.isEqualTo("2026-12-28");
		assertThat(updatePromotion(id, "{\"start_date\":\"2027-01-01\"}").data().get("applies_from").asString())
			.isEqualTo("2027-01-01");
	}

	@Test
	@DisplayName("오늘까지의 회차만 있는 이벤트의 종료일을 어제로 바꾸면 409(CP022)이고 아무것도 바뀌지 않으며, 오늘로 바꾸면 200이다")
	void endsPromotionToday() {
		moveToKoreanTime("2026-12-28T09:00:00");
		long id = createPromotion(promotion());
		createCoupon(id, couponOn("2026-12-28"));
		JsonNode before = getPromotion(id).data();

		assertThat(updatePromotion(id, "{\"name\":\"새 이름\",\"end_date\":\"2026-12-27\"}").outcome())
			.isEqualTo("409/CP022");
		assertThat(getPromotion(id).data()).isEqualTo(before);

		Response response = updatePromotion(id, "{\"end_date\":\"2026-12-28\"}");
		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data().get("end_date").asString()).isEqualTo("2026-12-28");
	}

	@Test
	@DisplayName("미리 만든 회차보다 앞에서 끝내면 409(CP022)이고, 그 회차를 지우면 끝낼 수 있다")
	void endsPromotionAfterDeletingLaterCoupon() {
		long id = createPromotion(promotion());
		long couponId = createCoupon(id, couponOn("2027-01-01"));

		assertThat(updatePromotion(id, "{\"end_date\":\"2026-12-31\"}").outcome()).isEqualTo("409/CP022");

		assertThat(delete(couponId).status()).isEqualTo(200);
		assertThat(updatePromotion(id, "{\"end_date\":\"2026-12-31\"}").status()).isEqualTo(200);
	}

	@Test
	@DisplayName("시작일은 첫 회차의 날짜까지만 늦출 수 있고, 다른 이벤트의 회차는 막지 않는다")
	void keepsFirstCouponWithinPeriod() {
		long id = createPromotion(promotion());
		createCoupon(id, couponOn("2027-01-02"));
		createCoupon(createPromotion(promotion()), couponOn("2027-01-01"));

		assertThat(updatePromotion(id, "{\"start_date\":\"2027-01-03\"}").outcome()).isEqualTo("409/CP022");
		assertThat(updatePromotion(id, "{\"start_date\":\"2027-01-02\",\"end_date\":\"2027-01-02\"}").status())
			.isEqualTo(200);
	}

	@Test
	@DisplayName("아홉 API 모두 로그인하지 않으면 401(M004), 일반 회원이면 403(M006)으로 입력·대상 검사보다 먼저 거절하고 이벤트는 그대로다")
	void rejectsNonAdminBeforeOtherChecks() {
		long id = createPromotion(promotion());
		JsonNode before = getPromotion(id).data();
		List<Supplier<AbstractMockHttpServletRequestBuilder<?>>> requests = List.of(
			() -> json(MockMvcRequestBuilders.post(ADMIN_PROMOTIONS), "{}"),
			() -> MockMvcRequestBuilders.get(ADMIN_PROMOTIONS),
			() -> MockMvcRequestBuilders.get(ADMIN_PROMOTIONS + "/{id}", MISSING_PROMOTION_ID),
			() -> json(MockMvcRequestBuilders.patch(ADMIN_PROMOTIONS + "/{id}", id),
				"{\"name\":\"새 이름\",\"total_quantity\":0}"),
			() -> MockMvcRequestBuilders.delete(ADMIN_PROMOTIONS + "/{id}", id),
			() -> MockMvcRequestBuilders.delete(ADMIN_PROMOTIONS + "/{id}", MISSING_PROMOTION_ID),
			() -> json(MockMvcRequestBuilders.post(ADMIN_PROMOTIONS + "/{id}/image/uploads", id), "{}"),
			() -> json(MockMvcRequestBuilders.post(ADMIN_PROMOTIONS + "/{id}/image", id), "{}"),
			() -> MockMvcRequestBuilders.get(PROMOTION_COUPONS + "?to=2027-01-31", MISSING_PROMOTION_ID),
			() -> json(MockMvcRequestBuilders.post(PROMOTION_COUPONS, id), "{}"));

		assertThat(requests).allSatisfy(request -> {
			assertThat(call(null, request.get()).outcome()).isEqualTo("401/M004");
			assertThat(call(MEMBER, request.get()).outcome()).isEqualTo("403/M006");
		});
		assertThat(countPromotions()).isOne();
		assertThat(getPromotion(id).data()).isEqualTo(before);
	}

	private String appliesFrom(long promotionId) {
		return getPromotion(promotionId).data().get("applies_from").asString();
	}

	private long countPromotions() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM promotion", Long.class);
	}
}
