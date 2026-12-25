package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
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

/** 기본값 행은 마이그레이션이 넣은 하나뿐이라, 테스트마다 처음 값을 기억했다가 되돌림 */
@DisplayName("매일 여는 쿠폰 이벤트 기본값 명세의 HTTP·MySQL 계약")
class DailyCouponPolicyApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final String POLICY = DAILY_COUPONS + "/policy";

	// 한국 시간으로 12월 28일 9시, 처음 기본값의 발급 시작(12시) 전
	private static final Instant MORNING = Instant.parse("2026-12-28T00:00:00Z");

	private Map<String, Object> migratedRow;

	@BeforeEach
	void rememberMigratedPolicy() {
		migratedRow = jdbc.queryForMap("SELECT * FROM daily_coupon_policy");
		moveTo(MORNING);
	}

	@AfterEach
	void restoreMigratedPolicy() {
		jdbc.update("REPLACE INTO daily_coupon_policy VALUES ("
			+ String.join(", ", Collections.nCopies(migratedRow.size(), "?")) + ")", migratedRow.values().toArray());
	}

	@Test
	@DisplayName("기본값을 고친 적이 없으면 이벤트는 꺼져 있고 정해진 기본값이 나온다")
	void showsInitialDefaults() {
		Response response = getPolicy();

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data()).isEqualTo(mapper.readTree("""
			{"enabled":false,"name":"고객 감사 선착순 쿠폰","discount_type":"PERCENTAGE","discount_value":10,
			"max_discount_amount":20000,"min_payment_price":50000,"total_quantity":100,
			"issue_start_time":"12:00:00","issue_end_time":"23:59:59","applies_from":"2026-12-28"}"""));
	}

	@Test
	@DisplayName("켜기만 보내면 나머지는 그대로이고, 조회와 같은 모양의 응답에 적용이 시작되는 날짜가 나오며 바꾼 관리자가 남는다")
	void turnsEventOn() {
		ObjectNode expected = ((ObjectNode)getPolicy().data()).put("enabled", true);

		Response response = updatePolicy("{\"enabled\":true}");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data()).isEqualTo(expected);
		assertThat(response.data().get("applies_from").asString()).isEqualTo("2026-12-28");
		assertThat(getPolicy().data()).isEqualTo(expected);
		assertThat(jdbc.queryForObject("SELECT updated_by FROM daily_coupon_policy", Long.class)).isEqualTo(ADMIN);
	}

	@Test
	@DisplayName("모든 필드를 보내면 모두 바뀐다")
	void changesEveryField() {
		Response response = updatePolicy("""
			{"enabled":true,"name":"새해 쿠폰","discount_type":"FIXED_AMOUNT","discount_value":5000,
			"max_discount_amount":7000,"min_payment_price":30000,"total_quantity":50,
			"issue_start_time":"10:00:30","issue_end_time":"18:00"}""");

		assertThat(response.status()).isEqualTo(200);
		assertThat(getPolicy().data()).isEqualTo(mapper.readTree("""
			{"enabled":true,"name":"새해 쿠폰","discount_type":"FIXED_AMOUNT","discount_value":5000,
			"max_discount_amount":7000,"min_payment_price":30000,"total_quantity":50,
			"issue_start_time":"10:00:30","issue_end_time":"18:00:00","applies_from":"2026-12-28"}"""));
	}

	@Test
	@DisplayName("null로 보낸 필드는 기존 값을 유지한다")
	void keepsFieldsSentAsNull() {
		assertThat(updatePolicy("{\"max_discount_amount\":null,\"total_quantity\":200}").status()).isEqualTo(200);

		assertThat(getPolicy().data().get("max_discount_amount").asInt()).isEqualTo(20000);
		assertThat(getPolicy().data().get("total_quantity").asInt()).isEqualTo(200);
	}

	@Test
	@DisplayName("두 관리자가 서로 다른 필드를 동시에 고치면 두 변경이 모두 남는다")
	void keepsBothConcurrentChanges() {
		List<Response> responses = callTogether(() -> updatePolicy("{\"total_quantity\":200}"),
			() -> updatePolicy("{\"name\":\"새해 쿠폰\"}"));

		assertThat(responses).extracting(Response::status).containsOnly(200);
		assertThat(getPolicy().data().get("total_quantity").asInt()).isEqualTo(200);
		assertThat(getPolicy().data().get("name").asString()).isEqualTo("새해 쿠폰");
	}

	@Test
	@DisplayName("이름은 247자까지, 최소 결제 금액은 0부터 받는다")
	void acceptsBoundaryValues() {
		String longest = "쿠".repeat(247);

		assertThat(updatePolicy("{\"name\":\"" + longest + "\"}").data().get("name").asString()).isEqualTo(longest);
		assertThat(updatePolicy("{\"min_payment_price\":0}").data().get("min_payment_price").asInt()).isZero();
	}

	static Stream<Arguments> outOfRangeFields() {
		return Stream.of(
			Arguments.of("name", "\"" + "쿠".repeat(248) + "\""),
			Arguments.of("name", "\"   \""),
			Arguments.of("discount_value", "0"),
			Arguments.of("total_quantity", "0"),
			Arguments.of("max_discount_amount", "0"),
			Arguments.of("min_payment_price", "-1"));
	}

	@ParameterizedTest(name = "[{index}] {0}")
	@MethodSource("outOfRangeFields")
	@DisplayName("필드가 범위를 벗어나면 400(C001)이고 error.data에 그 필드가 담기며 함께 보낸 값도 바뀌지 않는다")
	void rejectsOutOfRangeField(String field, String value) {
		JsonNode before = getPolicy().data();

		Response response = updatePolicy("{\"enabled\":true,\"%s\":%s}".formatted(field, value));

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly(field);
		assertThat(getPolicy().data()).isEqualTo(before);
	}

	@Test
	@DisplayName("발급 시각은 초를 생략해 보낼 수 있고 응답은 초까지 나온다")
	void acceptsIssueTimeWithoutSeconds() {
		assertThat(updatePolicy("{\"issue_start_time\":\"13:00\"}").status()).isEqualTo(200);

		assertThat(getPolicy().data().get("issue_start_time").asString()).isEqualTo("13:00:00");
	}

	@ParameterizedTest
	@ValueSource(strings = {"\"24:00\"", "\"9:00\"", "\"13:00:00.5\"", "\"13:00+09:00\"", "\"2026-12-28T13:00:00Z\"",
		"\"\"", "46800"})
	@DisplayName("HH:mm이나 HH:mm:ss가 아닌 발급 시각은 400(C004)이고 error.data에 그 필드가 담기며 기존 값은 그대로다")
	void rejectsUnreadableIssueTime(String value) {
		Response response = updatePolicy("{\"issue_end_time\":" + value + "}");

		assertThat(response.outcome()).isEqualTo("400/C004");
		assertThat(response.errorFields()).containsExactly("issue_end_time");
		assertThat(getPolicy().data().get("issue_end_time").asString()).isEqualTo("23:59:59");
	}

	@Test
	@DisplayName("정액 할인을 종류만 정률로 바꿔 할인 값이 100을 넘으면 400(CP013)이고 함께 보낸 이름도 바뀌지 않는다")
	void rejectsPercentageAboveHundred() {
		assertThat(updatePolicy("{\"discount_type\":\"FIXED_AMOUNT\",\"discount_value\":5000}").status())
			.isEqualTo(200);
		JsonNode before = getPolicy().data();

		Response response = updatePolicy("{\"name\":\"새 이름\",\"discount_type\":\"PERCENTAGE\"}");

		assertThat(response.outcome()).isEqualTo("400/CP013");
		assertThat(getPolicy().data()).isEqualTo(before);
	}

	@Test
	@DisplayName("발급 시작은 01:00:00부터, 정률 할인은 100%까지 받는다")
	void acceptsEarliestIssueStartAndFullDiscount() {
		assertThat(updatePolicy("{\"issue_start_time\":\"01:00:00\"}").status()).isEqualTo(200);
		assertThat(updatePolicy("{\"discount_value\":100}").status()).isEqualTo(200);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"issue_start_time\":\"00:59:59\"}", "{\"issue_end_time\":\"12:00:00\"}",
		"{\"issue_end_time\":\"11:59:59\"}", "{\"discount_value\":101}"})
	@DisplayName("발급 시작이 01시보다 이르거나 종료와 같거나 늦거나, 정률이 100%를 넘으면 400(CP013)이고 아무것도 바뀌지 않는다")
	void rejectsPolicyThatCannotOpen(String body) {
		JsonNode before = getPolicy().data();

		assertThat(updatePolicy(body).outcome()).isEqualTo("400/CP013");
		assertThat(getPolicy().data()).isEqualTo(before);
	}

	// 배열은 계약에 없지만 받는 표기, 소수 초까지 담을 수 있어 초 단위 열에 저장하면 반올림
	@ParameterizedTest
	@ValueSource(strings = {"{\"issue_end_time\":[23,59,59,900000000]}", "{\"issue_end_time\":[12,0,0,100000000]}",
		"{\"issue_start_time\":[12,0,0,600000000]}"})
	@DisplayName("발급 시각에 소수 초가 있으면 반올림해 저장하지 않고 400(CP013)으로 거절해 기본값을 계속 읽을 수 있다")
	void rejectsFractionalSeconds(String body) {
		JsonNode before = getPolicy().data();

		assertThat(updatePolicy(body).outcome()).isEqualTo("400/CP013");
		assertThat(getPolicy().data()).isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}, 이벤트 캠페인 {1} → {2}")
	@CsvSource({
		"2026-12-28T09:00:00+09:00, 2026-12-28, 2026-12-29",
		"2026-12-28T09:00:00+09:00, 2026-12-28/2026-12-29, 2026-12-30",
		"2026-12-28T09:00:00+09:00, 2026-12-29, 2026-12-28",
		"2026-12-28T09:00:00+09:00, 2026-12-28/2026-12-30, 2026-12-29",
		"2026-12-28T11:59:59+09:00, '', 2026-12-28",
		"2026-12-28T12:00:00+09:00, '', 2026-12-29",
		"2026-12-28T12:00:00+09:00, 2026-12-29, 2026-12-30",
		"2026-12-28T00:00:00+09:00, '', 2026-12-28"
	})
	@DisplayName("적용이 시작되는 날짜는 오늘부터 이벤트 캠페인이 없는 첫 한국 날짜이고, 발급 시작 시각이 됐으면 오늘을 건너뛴다")
	void showsFirstDateToApply(OffsetDateTime now, String eventDates, String expected) {
		moveTo(MORNING.minus(Duration.ofDays(1)));
		Stream.of(eventDates.split("/")).filter(date -> !date.isEmpty())
			.forEach(date -> create(eventCampaign(date, date + "T12:00:00+09:00")));
		create(campaign());
		moveTo(now.toInstant());

		assertThat(getPolicy().data().get("applies_from").asString()).isEqualTo(expected);
	}

	@Test
	@DisplayName("발급 시작을 지금보다 뒤로 옮기면 수정 응답의 적용 날짜도 새 발급 시작으로 정한다")
	void appliesNewIssueStartToFirstDate() {
		moveTo(Instant.parse("2026-12-28T03:30:00Z"));
		assertThat(getPolicy().data().get("applies_from").asString()).isEqualTo("2026-12-29");

		Response response = updatePolicy("{\"issue_start_time\":\"13:00\"}");

		assertThat(response.data().get("applies_from").asString()).isEqualTo("2026-12-28");
	}

	@Test
	@DisplayName("로그인하지 않으면 이벤트 기본값 조회·수정과 이벤트 캠페인 조회 모두 401(M004)이다")
	void rejectsAnonymous() {
		assertThat(call(null, MockMvcRequestBuilders.get(POLICY)).outcome()).isEqualTo("401/M004");
		assertThat(call(null, json(MockMvcRequestBuilders.patch(POLICY), "{\"total_quantity\":0}")).outcome())
			.isEqualTo("401/M004");
		assertThat(call(null, MockMvcRequestBuilders.get(DAILY_COUPONS + "?to=2027-01-31")).outcome())
			.isEqualTo("401/M004");
	}

	@Test
	@DisplayName("일반 회원은 세 API 모두 입력 검사보다 먼저 403(M006)이고 이벤트는 꺼진 그대로다")
	void rejectsMemberBeforeInputCheck() {
		assertThat(call(MEMBER, MockMvcRequestBuilders.get(POLICY)).outcome()).isEqualTo("403/M006");
		assertThat(call(MEMBER, json(MockMvcRequestBuilders.patch(POLICY),
			"{\"enabled\":true,\"total_quantity\":0}")).outcome()).isEqualTo("403/M006");
		assertThat(call(MEMBER, MockMvcRequestBuilders.get(DAILY_COUPONS + "?to=2027-01-31")).outcome())
			.isEqualTo("403/M006");

		assertThat(getPolicy().data().get("enabled").asBoolean()).isFalse();
	}

	private Response getPolicy() {
		return call(ADMIN, MockMvcRequestBuilders.get(POLICY));
	}

	private Response updatePolicy(String body) {
		return call(ADMIN, json(MockMvcRequestBuilders.patch(POLICY), body));
	}
}
