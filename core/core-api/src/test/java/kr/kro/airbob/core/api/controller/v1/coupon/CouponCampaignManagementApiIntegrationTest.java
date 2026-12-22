package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import tools.jackson.databind.node.ObjectNode;

@DisplayName("쿠폰 캠페인 관리 명세의 HTTP·MySQL 계약")
class CouponCampaignManagementApiIntegrationTest extends CouponApiScenarioSupport {

	@ParameterizedTest
	@CsvSource({"PERCENTAGE, 10", "FIXED_AMOUNT, 1000"})
	@DisplayName("최대 할인액 0은 할인 종류와 관계없이 400(C001)이고 캠페인을 만들거나 바꾸지 않으며, 1은 받는다")
	void rejectsZeroMaxDiscountAmount(String discountType, int discountValue) {
		ObjectNode request = campaign().put("discount_type", discountType).put("discount_value", discountValue);

		Response rejected = requestCreation(request.deepCopy().put("max_discount_amount", 0));

		assertThat(rejected.outcome()).isEqualTo("400/C001");
		assertThat(rejected.errorFields()).containsExactly("max_discount_amount");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Long.class)).isZero();

		long couponId = createPrepared(request.deepCopy().put("max_discount_amount", 1));
		Response rejectedUpdate = update(couponId, "{\"name\":\"새 이름\",\"max_discount_amount\":0}");

		assertThat(rejectedUpdate.outcome()).isEqualTo("400/C001");
		assertThat(rejectedUpdate.errorFields()).containsExactly("max_discount_amount");
		assertThat(listed(couponId).get("max_discount_amount").asInt()).isEqualTo(1);
		assertThat(listed(couponId).get("name").asString()).isEqualTo("겨울 여행 할인");

		assertThat(update(couponId, "{\"max_discount_amount\":2}").outcome()).isEqualTo("200/");
		assertThat(update(couponId, "{\"max_discount_amount\":1}").outcome()).isEqualTo("200/");
		assertThat(listed(couponId).get("max_discount_amount").asInt()).isEqualTo(1);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"{\"discount_type\":\"FIXED_AMOUNT\"}",
		"{\"discount_type\":\"FIXED_AMOUNT\",\"discount_value\":50000}",
		"{\"discount_value\":3}",
		"{\"max_discount_amount\":9999}",
		"{\"min_payment_price\":50001}",
		"{\"usable_from\":\"2027-01-05T00:00:01Z\"}",
		"{\"usable_until\":\"2027-01-25T00:00:00Z\"}",
		"{\"name\":\"새 이름\",\"discount_value\":40,\"max_discount_amount\":5000}"
	})
	@DisplayName("발급이 시작된 캠페인에 회원에게 불리한 변경이 하나라도 있으면 409(CP014)이고 함께 보낸 유리한 값도 바뀌지 않는다")
	void rejectsUnfavorableChangeAfterStart(String body) {
		long couponId = createOpen(percentageCampaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		Map<String, Object> before = row(couponId);

		assertThat(update(couponId, body).outcome()).isEqualTo("409/CP014");

		assertThat(row(couponId)).isEqualTo(before);
		assertThat(owned(MEMBER, couponId).get("discount_value").asInt()).isEqualTo(30);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"max_discount_amount\":5000}", "{\"min_payment_price\":1}",
		"{\"discount_value\":40,\"max_discount_amount\":5000}"})
	@DisplayName("발급이 시작된 캠페인에 없던 최대 할인액이나 최소 결제 금액을 두면 409(CP014)이고 아무것도 바뀌지 않는다")
	void rejectsNewLimitAfterStart(String body) {
		long couponId = createOpen(campaign().put("discount_type", "PERCENTAGE").put("discount_value", 30));
		Map<String, Object> before = row(couponId);

		assertThat(update(couponId, body).outcome()).isEqualTo("409/CP014");

		assertThat(row(couponId)).isEqualTo(before);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"discount_value | 31",
		"max_discount_amount | 10001",
		"min_payment_price | 49999",
		"min_payment_price | 0",
		"usable_from | \"2027-01-04T00:00:00Z\"",
		"usable_until | \"2027-02-28T00:00:00Z\""
	})
	@DisplayName("발급이 시작된 캠페인도 회원에게 유리하기만 한 변경은 받고, 이미 받은 회원의 쿠폰함에 바뀐 값이 보인다")
	void acceptsFavorableChangeAfterStart(String field, String value) {
		long couponId = createOpen(percentageCampaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		assertThat(update(couponId, "{\"" + field + "\":" + value + "}").outcome()).isEqualTo("200/");

		assertThat(owned(MEMBER, couponId).get(field)).isEqualTo(mapper.readTree(value));
	}

	@Test
	@DisplayName("발급이 시작된 캠페인의 할인 조건과 사용 기간에 기존과 같은 값을 보내면 변경으로 보지 않는다")
	void acceptsSameDiscountConditionsAfterStart() {
		long couponId = createOpen(percentageCampaign());

		ObjectNode request = percentageCampaign().put("name", "새 이름");

		assertThat(update(couponId, request.toString()).outcome()).isEqualTo("200/");
		assertThat(listed(couponId).get("name").asString()).isEqualTo("새 이름");
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"{\"name\":\"새 이름\",\"is_active\":false}",
		"{\"name\":\"새 이름\",\"issue_start_at\":\"2027-01-04T00:00:00Z\"}",
		"{\"name\":\"새 이름\",\"issue_start_at\":\"2027-01-11T00:00:00Z\"}",
		"{\"name\":\"새 이름\",\"issue_end_at\":\"2027-01-21T00:00:00Z\"}",
		"{\"name\":\"새 이름\",\"total_quantity\":20}",
		"{\"name\":\"새 이름\",\"total_quantity\":5}"
	})
	@DisplayName("발급이 시작된 캠페인의 활성 여부·발급 시작·총수량을 바꾸거나 발급 종료를 늦추면 409(CP014)이고 발급은 계속된다")
	void rejectsIssuanceChangeAfterStart(String body) {
		long couponId = createOpen(campaign());
		Map<String, Object> before = row(couponId);

		assertThat(update(couponId, body).outcome()).isEqualTo("409/CP014");

		assertThat(row(couponId)).isEqualTo(before);
		assertThat(listed(couponId).isMissingNode()).isFalse();
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
	}

	@ParameterizedTest
	@ValueSource(strings = {"\"is_active\":true", "\"issue_start_at\":\"2027-01-05T00:00:00Z\"",
		"\"issue_start_at\":\"2027-01-05T09:00:00.0000004+09:00\"", "\"issue_end_at\":\"2027-01-20T00:00:00Z\"",
		"\"total_quantity\":10"})
	@DisplayName("발급이 시작된 캠페인에 기존과 같은 활성 여부·발급 기간·총수량을 새 이름과 함께 보내면 이름만 바뀐다")
	void ignoresSameIssuanceValueAfterStart(String sameValue) {
		long couponId = createOpen(campaign());
		Map<String, Object> expected = row(couponId);
		expected.put("name", "새 이름");

		assertThat(update(couponId, "{\"name\":\"새 이름\"," + sameValue + "}").outcome()).isEqualTo("200/");

		Map<String, Object> actual = row(couponId);
		expected.put("updated_at", actual.get("updated_at"));
		assertThat(actual).isEqualTo(expected);
	}

	@Test
	@DisplayName("발급 중에 발급 종료를 방금 지난 시각으로 앞당기면 새 발급은 404(CP001)이고 목록에서 빠지며, 이미 받은 쿠폰은 쓸 수 있는 상태로 남는다")
	void stopsIssuanceByMovingIssueEndEarlier() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		Response response = update(couponId, "{\"issue_end_at\":\"" + DURING_ISSUE.minusSeconds(1) + "\"}");

		assertThat(response.outcome()).isEqualTo("200/");
		assertThat(issue(OTHER, couponId).outcome()).isEqualTo("404/CP001");
		assertThat(listed(couponId).isMissingNode()).isTrue();
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("AVAILABLE");
	}

	@Test
	@DisplayName("발급 종료를 아직 오지 않은 시각으로 앞당기면 그 1마이크로초 전까지 발급하고, 정각부터 404(CP001)이며 목록에서 빠진다")
	void issuesUntilEarlierIssueEnd() {
		long couponId = createOpen(campaign());
		Instant earlierEnd = DURING_ISSUE.plus(1, ChronoUnit.DAYS);

		assertThat(update(couponId, "{\"issue_end_at\":\"" + earlierEnd + "\"}").outcome()).isEqualTo("200/");

		moveTo(earlierEnd.minusNanos(1000));
		assertThat(listed(couponId).get("issue_end_at").asString()).isEqualTo(earlierEnd.toString());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		moveTo(earlierEnd);
		assertThat(listed(couponId).isMissingNode()).isTrue();
		assertThat(issue(OTHER, couponId).outcome()).isEqualTo("404/CP001");
	}

	@Test
	@DisplayName("발급 내역이 있으면 시각이 발급 시작 전이어도 불리한 수정·수량 변경·삭제는 409(CP014)이고, 같은 수량은 200이다")
	void locksCampaignWithIssuedCouponBeforeStart() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		moveTo(BEFORE_START);
		Map<String, Object> before = row(couponId);

		assertThat(List.of(update(couponId, "{\"discount_value\":999}"),
			changeQuantity(couponId, "{\"total_quantity\":20}"), delete(couponId)))
			.extracting(Response::outcome).containsOnly("409/CP014");
		assertThat(changeQuantity(couponId, "{\"total_quantity\":10}").outcome()).isEqualTo("200/");

		assertThat(row(couponId)).isEqualTo(before);
	}

	@Test
	@DisplayName("발급 종료를 발급 시작과 같은 시각까지 앞당기면 400(CP013)이고 발급은 계속된다")
	void rejectsIssueEndMovedToIssueStart() {
		long couponId = createOpen(campaign());

		assertThat(update(couponId, "{\"issue_end_at\":\"" + ISSUE_START + "\"}").outcome()).isEqualTo("400/CP013");

		assertThat(listed(couponId).get("issue_end_at").asString()).isEqualTo(ISSUE_END.toString());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("발급 시작 시각 정각부터 다른 수량으로 바꾸면 409(CP014)이고 총수량은 그대로다")
	void rejectsQuantityChangeAtIssueStart() {
		long couponId = createPrepared(campaign());
		moveTo(ISSUE_START);

		assertThat(changeQuantity(couponId, "{\"total_quantity\":20}").outcome()).isEqualTo("409/CP014");

		assertThat(listed(couponId).get("total_quantity").asInt()).isEqualTo(10);
	}

	@Test
	@DisplayName("발급 중에 지금과 같은 수량으로 바꾸면 200이고 총수량과 남은 재고가 그대로여서 발급이 계속된다")
	void acceptsSameQuantityAfterStart() {
		long couponId = createOpen(campaign().put("total_quantity", 2));
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		Map<String, Object> before = row(couponId);

		assertThat(changeQuantity(couponId, "{\"total_quantity\":2}").outcome()).isEqualTo("200/");

		assertThat(row(couponId)).isEqualTo(before);
		assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
		assertThat(issue(insertMembers(1).getFirst(), couponId).outcome()).isEqualTo("409/CP002");
	}

	@Test
	@DisplayName("관리자가 아닌 회원은 없는 캠페인에 잘못된 수량을 보내도 400이나 404보다 먼저 403(M006)을 받는다")
	void rejectsMemberBeforeInputAndExistence() {
		Response response = call(MEMBER, json(
			MockMvcRequestBuilders.patch(ADMIN_COUPONS + "/{id}/quantity", MISSING_COUPON_ID),
			"{\"total_quantity\":0}"));

		assertThat(response.outcome()).isEqualTo("403/M006");
	}

	@Test
	@DisplayName("ADMIN 역할을 잃은 회원은 이전 세션으로 삭제를 요청해도 403(M006)이고 캠페인은 그대로 있다")
	void rejectsFormerAdminWithRemainingSession() {
		long couponId = createPrepared(campaign());
		jdbc.update("UPDATE member SET role = 'MEMBER' WHERE id = ?", ADMIN);

		assertThat(delete(couponId).outcome()).isEqualTo("403/M006");

		assertThat(listed(couponId).isMissingNode()).isFalse();
	}

	@Test
	@DisplayName("비활성으로 만든 캠페인은 201이지만 재고 준비는 409(CP010)이고 목록에 나오지 않는다")
	void createsInactiveCampaignThatCannotBePrepared() {
		long couponId = create(campaign().put("is_active", false));

		assertThat(prepare(couponId).outcome()).isEqualTo("409/CP010");

		assertThat(listed(couponId).isMissingNode()).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"min_payment_price\":0}", "{\"discount_type\":\"PERCENTAGE\",\"discount_value\":100}",
		"{\"usable_until\":\"2027-01-20T00:00:00Z\"}"})
	@DisplayName("최소 결제 금액 0, 할인율 100, 발급 종료와 같은 사용 종료는 경계값으로 받는다")
	void acceptsBoundaryValuesOnCreation(String fields) {
		assertThat(requestCreation(campaignWith(fields)).status()).isEqualTo(201);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"issue_start_at\":\"2027-01-01T00:00:00Z\"}",
		"{\"issue_end_at\":\"2027-01-05T00:00:00Z\"}", "{\"usable_from\":\"2027-01-31T00:00:00Z\"}",
		"{\"usable_until\":\"2027-01-19T23:59:59Z\"}"})
	@DisplayName("발급 시작이 현재와 같거나, 발급·사용 기간의 시작과 종료가 같거나, 사용 종료가 발급 종료보다 이르면 400(CP013)이고 만들지 않는다")
	void rejectsInvalidPeriodOnCreation(String fields) {
		assertThat(requestCreation(campaignWith(fields)).outcome()).isEqualTo("400/CP013");

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Long.class)).isZero();
	}

	@Test
	@DisplayName("시작 전 캠페인의 발급 시작을 현재 시각으로 바꾸면 400(CP013)이고 발급 시작은 그대로다")
	void rejectsIssueStartMovedToNow() {
		long couponId = createPrepared(campaign());

		assertThat(update(couponId, "{\"issue_start_at\":\"" + BEFORE_START + "\"}").outcome())
			.isEqualTo("400/CP013");

		assertThat(listed(couponId).get("issue_start_at").asString()).isEqualTo(ISSUE_START.toString());
	}

	@ParameterizedTest
	@CsvSource({"2027-01-05T00:30:00+09:00, 2027-01-04T15:30:00Z",
		"2027-01-05T00:00:00.1234567Z, 2027-01-05T00:00:00.123457Z"})
	@DisplayName("오프셋이 붙거나 마이크로초보다 세밀한 발급 시작은 마이크로초로 반올림한 UTC 시각으로 목록에 나온다")
	void showsIssueStartInRoundedUtc(String sent, String shown) {
		long couponId = createPrepared(campaign().put("issue_start_at", sent));

		assertThat(listed(couponId).get("issue_start_at").asString()).isEqualTo(shown);
	}

	@Test
	@DisplayName("없는 캠페인의 수정·수량 변경·삭제·재고 준비는 모두 404(CP001)이고, 잘못된 수량은 그보다 먼저 400(C001)이다")
	void rejectsManagementOfMissingCampaign() {
		assertThat(List.of(update(MISSING_COUPON_ID, "{\"name\":\"새 이름\"}"),
			changeQuantity(MISSING_COUPON_ID, "{\"total_quantity\":5}"), delete(MISSING_COUPON_ID),
			prepare(MISSING_COUPON_ID)))
			.extracting(Response::outcome).containsOnly("404/CP001");

		assertThat(changeQuantity(MISSING_COUPON_ID, "{\"total_quantity\":0}").outcome()).isEqualTo("400/C001");
	}

	@Test
	@DisplayName("시작 전 캠페인에 이름만 보내면 이름만 바뀌고 나머지 설정은 그대로다")
	void updatesOnlySentField() {
		long couponId = createPrepared(percentageCampaign().put("description", "안내"));
		ObjectNode expected = ((ObjectNode)listed(couponId)).put("name", "새 이름");

		assertThat(update(couponId, "{\"name\":\"새 이름\"}").outcome()).isEqualTo("200/");

		assertThat(listed(couponId)).isEqualTo(expected);
	}

	@Test
	@DisplayName("기존 값과 합친 설정이 조건을 어기면 400(CP013)이고 함께 보낸 이름도 바뀌지 않는다")
	void rejectsInvalidMergedConfiguration() {
		long couponId = createPrepared(campaign().put("discount_value", 5000));
		Map<String, Object> before = row(couponId);

		assertThat(update(couponId, "{\"name\":\"새 이름\",\"discount_type\":\"PERCENTAGE\"}").outcome())
			.isEqualTo("400/CP013");

		assertThat(row(couponId)).isEqualTo(before);
	}

	@Test
	@DisplayName("발급 중에 고친 이름과 설명은 캠페인 목록과 이미 받은 회원의 쿠폰함에 보인다")
	void showsRenamedCampaignToOwner() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		assertThat(update(couponId, "{\"name\":\"새 이름\",\"description\":\"새 안내\"}").outcome())
			.isEqualTo("200/");

		assertThat(List.of(listed(couponId), owned(MEMBER, couponId))).allSatisfy(coupon -> {
			assertThat(coupon.get("name").asString()).isEqualTo("새 이름");
			assertThat(coupon.get("description").asString()).isEqualTo("새 안내");
		});
	}

	@ParameterizedTest
	@CsvSource({"/quantity, true, 6", "/quantity, true, 2", "/quantity, false, 2", "'', true, 2"})
	@DisplayName("시작 전에 수량 변경이나 설정 수정으로 총수량을 바꾸면 준비 여부와 관계없이 바꾼 수량만큼만 발급한다")
	void issuesExactlyChangedQuantity(String path, boolean preparedFirst, int target) {
		long couponId = preparedFirst ? createPrepared(campaign().put("total_quantity", 4))
			: create(campaign().put("total_quantity", 4));

		assertThat(call(ADMIN, json(MockMvcRequestBuilders.patch(ADMIN_COUPONS + "/{id}" + path, couponId),
			"{\"total_quantity\":" + target + "}")).outcome()).isEqualTo("200/");

		if (!preparedFirst) {
			assertThat(listed(couponId).isMissingNode()).isTrue();
			assertThat(prepare(couponId).status()).isEqualTo(200);
		}
		assertThat(listed(couponId).get("total_quantity").asInt()).isEqualTo(target);
		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, target);
	}

	@Test
	@DisplayName("재고를 준비한 캠페인은 시작 1마이크로초 전까지 UPCOMING이고, 시작 시각 정각부터 총수량만큼 발급한다")
	void opensPreparedCampaignAtIssueStart() {
		long couponId = create(campaign().put("total_quantity", 3));

		assertThat(prepare(couponId).outcome()).isEqualTo("200/");

		moveTo(ISSUE_START.minusNanos(1000));
		assertThat(listed(couponId).get("issuance_status").asString()).isEqualTo("UPCOMING");
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP005");
		moveTo(ISSUE_START);
		assertThat(listed(couponId).get("issuance_status").asString()).isEqualTo("OPEN");
		assertIssuesExactly(couponId, 3);
	}

	@Test
	@DisplayName("재고를 다시 준비하면 시작 전이든 매진된 뒤든 409(CP009)이고 발급할 수 있는 수량은 늘지 않는다")
	void keepsStockWhenPreparedAgain() {
		long couponId = createPrepared(campaign().put("total_quantity", 2));

		assertThat(prepare(couponId).outcome()).isEqualTo("409/CP009");
		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, 2);
		assertThat(prepare(couponId).outcome()).isEqualTo("409/CP009");

		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP002");
	}

	@Test
	@DisplayName("발급 시작 시각 정각에 재고를 준비하면 409(CP010)이고 캠페인은 목록에 나오지 않는다")
	void rejectsPreparationAtIssueStart() {
		long couponId = create(campaign());
		moveTo(ISSUE_START);

		assertThat(prepare(couponId).outcome()).isEqualTo("409/CP010");

		assertThat(listed(couponId).isMissingNode()).isTrue();
	}

	@Test
	@DisplayName("발급 시작을 늦추면 원래 시작 시각에는 409(CP005)이고 새 시작 시각부터 발급한다")
	void opensAtPostponedIssueStart() {
		long couponId = createPrepared(campaign());
		Instant postponed = ISSUE_START.plus(1, ChronoUnit.DAYS);

		assertThat(update(couponId, "{\"issue_start_at\":\"" + postponed + "\"}").outcome()).isEqualTo("200/");

		moveTo(ISSUE_START);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP005");
		moveTo(postponed);
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("시작 전에 비활성으로 바꾸면 목록에서 빠지고, 다시 활성으로 바꾸면 재고 준비를 다시 부르지 않아도 총수량만큼 발급한다")
	void keepsPreparedStockAcrossDeactivation() {
		long couponId = createPrepared(campaign().put("total_quantity", 2));

		assertThat(update(couponId, "{\"is_active\":false}").outcome()).isEqualTo("200/");
		assertThat(listed(couponId).isMissingNode()).isTrue();
		assertThat(update(couponId, "{\"is_active\":true}").outcome()).isEqualTo("200/");

		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, 2);
	}

	@Test
	@DisplayName("준비된 캠페인을 시작 전에 지우면 목록에서 빠지고, 그 뒤의 발급과 삭제는 404(CP001)다")
	void deletesPreparedCampaignBeforeStart() {
		long couponId = createPrepared(campaign());

		assertThat(delete(couponId).outcome()).isEqualTo("200/");

		assertThat(listed(couponId).isMissingNode()).isTrue();
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
		assertThat(delete(couponId).outcome()).isEqualTo("404/CP001");
	}

	@Test
	@DisplayName("발급이 없어도 발급 시작 시각 정각부터 삭제는 409(CP014)이고 캠페인은 목록에 그대로 나온다")
	void rejectsDeletionAtIssueStart() {
		long couponId = createPrepared(campaign());
		moveTo(ISSUE_START);

		assertThat(delete(couponId).outcome()).isEqualTo("409/CP014");

		assertThat(listed(couponId).isMissingNode()).isFalse();
	}

	@Test
	@DisplayName("재고 준비를 겹쳐 요청하면 하나는 200, 다른 하나는 409(CP009)이고 총수량만큼만 발급한다")
	void preparesOnceWhenRequestedTogether() {
		long couponId = create(campaign().put("total_quantity", 3));

		assertThat(callTogether(() -> prepare(couponId), () -> prepare(couponId)))
			.extracting(Response::outcome).containsExactlyInAnyOrder("200/", "409/CP009");

		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, 3);
	}

	@Test
	@DisplayName("서로 다른 필드를 겹쳐 고치면 둘 다 200이고 두 변경이 모두 남는다")
	void keepsBothConcurrentUpdatesOfDifferentFields() {
		long couponId = createPrepared(campaign());

		assertThat(callTogether(() -> update(couponId, "{\"name\":\"새 이름\"}"),
			() -> update(couponId, "{\"description\":\"새 안내\"}")))
			.extracting(Response::outcome).containsOnly("200/");

		assertThat(listed(couponId).get("name").asString()).isEqualTo("새 이름");
		assertThat(listed(couponId).get("description").asString()).isEqualTo("새 안내");
	}

	@Test
	@DisplayName("합치면 조건을 어기는 두 수정을 겹쳐 보내면 하나만 200이고 다른 하나는 400(CP013)이며, 200을 받은 변경만 남는다")
	void rejectsOneOfConflictingConcurrentUpdates() {
		long couponId = createPrepared(campaign().put("discount_value", 50));

		List<Response> responses = callTogether(() -> update(couponId, "{\"discount_type\":\"PERCENTAGE\"}"),
			() -> update(couponId, "{\"discount_value\":5000}"));

		assertThat(responses).extracting(Response::outcome).containsExactlyInAnyOrder("200/", "400/CP013");
		var campaign = listed(couponId);
		assertThat(campaign.get("discount_type").asString() + " " + campaign.get("discount_value").asInt())
			.isEqualTo(responses.get(0).status() == 200 ? "PERCENTAGE 50" : "FIXED_AMOUNT 5000");
	}

	@Test
	@DisplayName("재고 준비와 수량 변경이 겹치면 둘 다 200이고 바뀐 총수량만큼만 발급한다")
	void issuesChangedQuantityWhenPreparedTogether() {
		long couponId = create(campaign().put("total_quantity", 4));

		assertThat(callTogether(() -> prepare(couponId), () -> changeQuantity(couponId, "{\"total_quantity\":2}")))
			.extracting(Response::outcome).containsOnly("200/");

		assertThat(listed(couponId).get("total_quantity").asInt()).isEqualTo(2);
		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, 2);
	}

	@Test
	@DisplayName("재고 준비와 삭제가 겹쳐도 삭제가 200이면 캠페인은 목록에 없고 발급은 404(CP001)다")
	void hidesCampaignDeletedWhilePreparing() {
		long couponId = create(campaign());

		List<Response> responses = callTogether(() -> prepare(couponId), () -> delete(couponId));

		assertThat(responses.get(0).outcome()).isIn("200/", "404/CP001");
		assertThat(responses.get(1).outcome()).isEqualTo("200/");
		assertThat(listed(couponId).isMissingNode()).isTrue();
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
	}

	// 새 회원 quantity + 1명이 차례로 요청해 quantity명만 받고 마지막 회원은 매진
	private void assertIssuesExactly(long couponId, int quantity) {
		List<String> outcomes = insertMembers(quantity + 1).stream()
			.map(memberId -> issue(memberId, couponId).outcome()).toList();
		assertThat(outcomes.subList(0, quantity)).containsOnly("201/");
		assertThat(outcomes.getLast()).isEqualTo("409/CP002");
	}

	private ObjectNode campaignWith(String fields) {
		return campaign().setAll((ObjectNode)mapper.readTree(fields));
	}

	// 유리·불리를 모두 만들 수 있게 최대 할인액과 최소 결제 금액을 둔 정률 캠페인
	private ObjectNode percentageCampaign() {
		return campaign().put("discount_type", "PERCENTAGE").put("discount_value", 30)
			.put("max_discount_amount", 10000).put("min_payment_price", 50000);
	}

	private Map<String, Object> row(long couponId) {
		return jdbc.queryForMap("SELECT * FROM coupon WHERE id = ?", couponId);
	}
}
