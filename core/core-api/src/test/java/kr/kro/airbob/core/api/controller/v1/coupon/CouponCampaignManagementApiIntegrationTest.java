package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willThrow;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import kr.kro.airbob.core.domain.coupon.CouponCampaignReopenService;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@DisplayName("쿠폰 캠페인 관리 명세의 HTTP·MySQL 계약")
class CouponCampaignManagementApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	@MockitoSpyBean
	private CouponIssuanceStore store;
	@Autowired
	private CouponCampaignReopenService reopenService;

	@ParameterizedTest
	@CsvSource({"PERCENTAGE, 10", "FIXED_AMOUNT, 1000"})
	@DisplayName("최대 할인액 0은 할인 종류와 관계없이 400(C001)이고 캠페인을 만들거나 바꾸지 않으며, 1은 받는다")
	void rejectsZeroMaxDiscountAmount(String discountType, int discountValue) {
		ObjectNode request = campaign().put("discount_type", discountType).put("discount_value", discountValue);

		Response rejected = requestCoupon(createPromotion(promotion()),
			request.deepCopy().put("max_discount_amount", 0));

		assertThat(rejected.outcome()).isEqualTo("400/C001");
		assertThat(rejected.errorFields()).containsExactly("max_discount_amount");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Long.class)).isZero();

		long couponId = createPrepared(request.deepCopy().put("max_discount_amount", 1));
		Response rejectedUpdate = update(couponId, "{\"name\":\"새 이름\",\"max_discount_amount\":0}");

		assertThat(rejectedUpdate.outcome()).isEqualTo("400/C001");
		assertThat(rejectedUpdate.errorFields()).containsExactly("max_discount_amount");
		assertThat(managedCoupon(couponId).get("max_discount_amount").asInt()).isEqualTo(1);
		assertThat(managedCoupon(couponId).get("name").asString()).isEqualTo("겨울 여행 할인");

		assertThat(update(couponId, "{\"max_discount_amount\":2}").outcome()).isEqualTo("200/");
		assertThat(update(couponId, "{\"max_discount_amount\":1}").outcome()).isEqualTo("200/");
		assertThat(managedCoupon(couponId).get("max_discount_amount").asInt()).isEqualTo(1);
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

		ObjectNode request = mapper.createObjectNode().put("name", "새 이름").put("discount_type", "PERCENTAGE")
			.put("discount_value", 30).put("max_discount_amount", 10000).put("min_payment_price", 50000)
			.put("usable_from", ISSUE_START.toString()).put("usable_until", USABLE_UNTIL.toString());

		assertThat(update(couponId, request.toString()).outcome()).isEqualTo("200/");
		assertThat(managedCoupon(couponId).get("name").asString()).isEqualTo("새 이름");
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"{\"name\":\"새 이름\",\"is_active\":false}",
		"{\"name\":\"새 이름\",\"issue_start_at\":\"2027-01-04T16:00:00Z\"}",
		"{\"name\":\"새 이름\",\"issue_start_at\":\"2027-01-05T04:00:00Z\"}",
		"{\"name\":\"새 이름\",\"issue_end_at\":\"2027-01-05T14:59:59.999999Z\"}",
		"{\"name\":\"새 이름\",\"total_quantity\":20}",
		"{\"name\":\"새 이름\",\"total_quantity\":5}"
	})
	@DisplayName("발급이 시작된 캠페인의 활성 여부·발급 시작·총수량을 바꾸거나 발급 종료를 늦추면 409(CP014)이고 회원 상세에 그대로 나오며 발급은 계속된다")
	void rejectsIssuanceChangeAfterStart(String body) {
		long couponId = createOpen(campaign());
		Map<String, Object> before = row(couponId);

		assertThat(update(couponId, body).outcome()).isEqualTo("409/CP014");

		assertThat(row(couponId)).isEqualTo(before);
		assertThat(todayCoupon(promotionOf(couponId)).at("/id").asLong()).isEqualTo(couponId);
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
	}

	@ParameterizedTest
	@ValueSource(strings = {"\"is_active\":true", "\"issue_start_at\":\"2027-01-05T00:00:00Z\"",
		"\"issue_start_at\":\"2027-01-05T09:00:00.0000004+09:00\"", "\"issue_end_at\":\"2027-01-05T14:59:59Z\"",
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
	@DisplayName("발급 중에 발급 종료를 방금 지난 시각으로 앞당기면 새 발급은 바로 404(CP001)이고 1초 뒤 회원 상세에서 빠지며, 이미 받은 쿠폰은 저장되기 전이었어도 쓸 수 있는 상태로 나온다")
	void stopsIssuanceByMovingIssueEndEarlier() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		acknowledgeWithoutSaving();
		assertThat(issue(OTHER, couponId).status()).isEqualTo(201);

		Response response = update(couponId, "{\"issue_end_at\":\"" + DURING_ISSUE.minusSeconds(1) + "\"}");

		assertThat(response.outcome()).isEqualTo("200/");
		assertThat(issue(insertMembers(1).getFirst(), couponId).outcome()).isEqualTo("404/CP001");
		assertThat(todayCoupon(promotionOf(couponId)).isNull()).isTrue();
		saveWaiting();
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("AVAILABLE");
		assertThat(owned(OTHER, couponId).get("status").asString()).isEqualTo("AVAILABLE");
	}

	@Test
	@DisplayName("발급 종료를 아직 오지 않은 시각으로 앞당기면 그 1마이크로초 전까지 발급하고, 정각부터 404(CP001)이며 회원 상세에서 빠진다")
	void issuesUntilEarlierIssueEnd() {
		long couponId = createOpen(campaign());
		Instant earlierEnd = DURING_ISSUE.plus(1, ChronoUnit.HOURS);

		assertThat(update(couponId, "{\"issue_end_at\":\"" + earlierEnd + "\"}").outcome()).isEqualTo("200/");

		moveTo(earlierEnd.minusNanos(1000));
		assertThat(todayCoupon(promotionOf(couponId)).at("/issue_end_at").asString()).isEqualTo(earlierEnd.toString());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		moveTo(earlierEnd);
		assertThat(todayCoupon(promotionOf(couponId)).isNull()).isTrue();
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

		assertThat(managedCoupon(couponId).get("issue_end_at").asString()).isEqualTo(ISSUE_END.toString());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("발급 시작 시각 정각부터 다른 수량으로 바꾸면 409(CP014)이고 총수량은 그대로다")
	void rejectsQuantityChangeAtIssueStart() {
		long couponId = createPrepared(campaign());
		moveTo(ISSUE_START);

		assertThat(changeQuantity(couponId, "{\"total_quantity\":20}").outcome()).isEqualTo("409/CP014");

		assertThat(managedCoupon(couponId).get("total_quantity").asInt()).isEqualTo(10);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"total_quantity\":0}", "{}", "{\"total_quantity\":null}"})
	@DisplayName("수량 변경의 총수량이 0이거나 없거나 null이면 400(C001)과 total_quantity이고 총수량은 그대로다")
	void rejectsInvalidTargetQuantity(String body) {
		long couponId = createPrepared(campaign());

		Response response = changeQuantity(couponId, body);

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly("total_quantity");
		assertThat(managedCoupon(couponId).get("total_quantity").asInt()).isEqualTo(10);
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
	@DisplayName("로그인하지 않으면 없는 회차에 잘못된 값을 보내도 네 관리 API 모두 400이나 404보다 먼저 401(M004)을 받는다")
	void rejectsManagementWithoutLogin() {
		List<AbstractMockHttpServletRequestBuilder<?>> requests = List.of(
			json(MockMvcRequestBuilders.patch(ADMIN_COUPONS + "/{id}", MISSING_COUPON_ID), "{\"total_quantity\":0}"),
			json(MockMvcRequestBuilders.patch(ADMIN_COUPONS + "/{id}/quantity", MISSING_COUPON_ID), "{}"),
			MockMvcRequestBuilders.delete(ADMIN_COUPONS + "/{id}", MISSING_COUPON_ID),
			MockMvcRequestBuilders.post(ADMIN_COUPONS + "/{id}/stock/prepare", MISSING_COUPON_ID));

		assertThat(requests).allSatisfy(
			request -> assertThat(call(null, request).outcome()).isEqualTo("401/M004"));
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
		Map<String, Object> before = row(couponId);
		jdbc.update("UPDATE member SET role = 'MEMBER' WHERE id = ?", ADMIN);

		assertThat(delete(couponId).outcome()).isEqualTo("403/M006");

		assertThat(row(couponId)).isEqualTo(before);
	}

	@Test
	@DisplayName("비활성으로 만든 회차는 201이지만 재고 준비는 409(CP010)이고 준비되지 않은 채로 남는다")
	void createsInactiveCampaignThatCannotBePrepared() {
		long couponId = create(campaign().put("is_active", false));

		assertThat(prepare(couponId).outcome()).isEqualTo("409/CP010");

		assertThat(managedCoupon(couponId).get("stock_prepared").asBoolean()).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"min_payment_price\":0}", "{\"discount_type\":\"PERCENTAGE\",\"discount_value\":100}",
		"{\"usable_until\":\"2027-01-05T14:59:59Z\"}"})
	@DisplayName("시작 전 캠페인의 최소 결제 금액 0, 할인율 100, 발급 종료와 같은 사용 종료는 경계값으로 받는다")
	void acceptsBoundaryValuesOnUpdate(String body) {
		assertThat(update(create(campaign()), body).outcome()).isEqualTo("200/");
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"issue_end_at\":\"2027-01-05T00:00:00Z\"}",
		"{\"usable_from\":\"2027-01-31T14:59:59Z\"}", "{\"usable_until\":\"2027-01-05T14:59:58Z\"}"})
	@DisplayName("시작 전 캠페인의 발급·사용 기간의 시작과 종료를 같게 하거나 사용 종료를 발급 종료보다 앞당기면 400(CP013)이고 바뀌지 않는다")
	void rejectsInvalidPeriodOnUpdate(String body) {
		long couponId = create(campaign());
		Map<String, Object> before = row(couponId);

		assertThat(update(couponId, body).outcome()).isEqualTo("400/CP013");

		assertThat(row(couponId)).isEqualTo(before);
	}

	@Test
	@DisplayName("시작 전 캠페인의 발급 시작을 현재 시각으로 바꾸면 400(CP013)이고 발급 시작은 그대로다")
	void rejectsIssueStartMovedToNow() {
		long couponId = createPrepared(campaign());
		Instant anHourBeforeStart = ISSUE_START.minus(1, ChronoUnit.HOURS);
		moveTo(anHourBeforeStart);

		assertThat(update(couponId, "{\"issue_start_at\":\"" + anHourBeforeStart + "\"}").outcome())
			.isEqualTo("400/CP013");

		assertThat(managedCoupon(couponId).get("issue_start_at").asString()).isEqualTo(ISSUE_START.toString());
	}

	@ParameterizedTest
	@CsvSource({"2027-01-05T01:30:00+09:00, 2027-01-04T16:30:00Z",
		"2027-01-05T00:00:00.1234567Z, 2027-01-05T00:00:00.123457Z"})
	@DisplayName("오프셋이 붙거나 마이크로초보다 세밀한 발급 시작은 마이크로초로 반올림한 UTC 시각으로 회차 조회에 나온다")
	void showsIssueStartInRoundedUtc(String sent, String shown) {
		long couponId = createPrepared(campaign());

		assertThat(update(couponId, "{\"issue_start_at\":\"" + sent + "\"}").outcome()).isEqualTo("200/");

		assertThat(managedCoupon(couponId).get("issue_start_at").asString()).isEqualTo(shown);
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
		long couponId = createPrepared(percentageCampaign());
		assertThat(update(couponId, "{\"description\":\"안내\"}").outcome()).isEqualTo("200/");
		ObjectNode expected = ((ObjectNode)managedCoupon(couponId)).put("name", "새 이름");

		assertThat(update(couponId, "{\"name\":\"새 이름\"}").outcome()).isEqualTo("200/");

		assertThat(managedCoupon(couponId)).isEqualTo(expected);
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
	@DisplayName("발급 중에 고친 이름과 설명은 회차 조회와 이미 받은 회원의 쿠폰함에 보이고, 이름은 이벤트 상세에도 보인다")
	void showsRenamedCampaignToOwner() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		assertThat(update(couponId, "{\"name\":\"새 이름\",\"description\":\"새 안내\"}").outcome())
			.isEqualTo("200/");

		assertThat(List.of(managedCoupon(couponId), owned(MEMBER, couponId))).allSatisfy(coupon -> {
			assertThat(coupon.get("name").asString()).isEqualTo("새 이름");
			assertThat(coupon.get("description").asString()).isEqualTo("새 안내");
		});
		assertThat(todayCoupon(promotionOf(couponId)).get("name").asString()).isEqualTo("새 이름");
	}

	@Test
	@DisplayName("발급 중인 캠페인의 이름 수정이 커밋되기 전에 온 발급 요청도 503(CP012)이 아니라 201을 받는다")
	void keepsIssuingWhileRenaming() {
		long couponId = createOpen(campaign());
		// 저장은 수정이 잠근 쿠폰 행을 기다리므로 확정까지만 확인
		acknowledgeWithoutSaving();
		AtomicReference<Response> issuedWhileRenaming = new AtomicReference<>();
		willAnswer(invocation -> {
			Object coupon = invocation.callRealMethod();
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void beforeCommit(boolean readOnly) {
					// 같은 스레드에서 부르면 수정 트랜잭션에 합쳐짐
					issuedWhileRenaming.set(CompletableFuture.supplyAsync(() -> issue(MEMBER, couponId)).join());
				}
			});
			return coupon;
		}).given(couponReader).readForUpdate(couponId);

		assertThat(update(couponId, "{\"name\":\"새 이름\"}").outcome()).isEqualTo("200/");

		assertThat(issuedWhileRenaming.get().outcome()).isEqualTo("201/");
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
			assertThat(managedCoupon(couponId).get("stock_prepared").asBoolean()).isFalse();
			assertThat(prepare(couponId).status()).isEqualTo(200);
		}
		assertThat(managedCoupon(couponId).get("total_quantity").asInt()).isEqualTo(target);
		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, target);
	}

	@Test
	@DisplayName("재고를 준비한 캠페인은 시작 1마이크로초 전까지 UPCOMING이고, 시작 시각 정각부터 총수량만큼 발급한다")
	void opensPreparedCampaignAtIssueStart() {
		long couponId = create(campaign().put("total_quantity", 3));

		assertThat(prepare(couponId).outcome()).isEqualTo("200/");

		moveTo(ISSUE_START.minusNanos(1000));
		assertThat(todayCoupon(promotionOf(couponId)).at("/issuance_status").asString()).isEqualTo("UPCOMING");
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP005");
		moveTo(ISSUE_START);
		assertThat(todayCoupon(promotionOf(couponId)).at("/issuance_status").asString()).isEqualTo("OPEN");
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
	@DisplayName("발급 시작 시각 정각에 재고를 준비하면 409(CP010)이고 회차는 준비되지 않은 채로 남는다")
	void rejectsPreparationAtIssueStart() {
		long couponId = create(campaign());
		moveTo(ISSUE_START);

		assertThat(prepare(couponId).outcome()).isEqualTo("409/CP010");

		assertThat(managedCoupon(couponId).get("stock_prepared").asBoolean()).isFalse();
	}

	@Test
	@DisplayName("꺼진 이벤트의 회차는 재고 준비가 409(CP010)이고, 발급 시작 전에 이벤트를 켜면 200이다")
	void preparesOnlyWhilePromotionIsActive() {
		long promotionId = createPromotion(promotion());
		uploadPromotionImage(promotionId, promotionImage());
		long couponId = createCoupon(promotionId, campaign());

		assertThat(prepare(couponId).outcome()).isEqualTo("409/CP010");

		changePromotion(promotionId, "{\"is_active\":true}");
		assertThat(prepare(couponId).outcome()).isEqualTo("200/");
	}

	@Test
	@DisplayName("발급 시작을 늦추면 원래 시작 시각에는 409(CP005)이고 새 시작 시각부터 발급한다")
	void opensAtPostponedIssueStart() {
		long couponId = createPrepared(campaign());
		Instant postponed = ISSUE_START.plus(1, ChronoUnit.HOURS);

		assertThat(update(couponId, "{\"issue_start_at\":\"" + postponed + "\"}").outcome()).isEqualTo("200/");

		moveTo(ISSUE_START);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP005");
		moveTo(postponed);
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("시작 전에 비활성으로 바꿨다가 다시 활성으로 바꾸면 재고 준비를 다시 부르지 않아도 총수량만큼 발급한다")
	void keepsPreparedStockAcrossDeactivation() {
		long couponId = createPrepared(campaign().put("total_quantity", 2));

		assertThat(update(couponId, "{\"is_active\":false}").outcome()).isEqualTo("200/");
		assertThat(managedCoupon(couponId).get("is_active").asBoolean()).isFalse();
		assertThat(update(couponId, "{\"is_active\":true}").outcome()).isEqualTo("200/");

		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, 2);
	}

	@Test
	@DisplayName("준비된 회차를 시작 전에 지우면 회차 조회에서 바로, 회원 상세에서 1초 뒤 빠지고, 그 뒤의 발급과 삭제는 바로 404(CP001)다")
	void deletesPreparedCampaignBeforeStart() {
		long couponId = createPrepared(campaign());
		long promotionId = promotionOf(couponId);
		moveTo(ISSUE_START.minusNanos(1000));
		assertThat(todayCoupon(promotionId).at("/id").asLong()).isEqualTo(couponId);

		assertThat(delete(couponId).outcome()).isEqualTo("200/");

		assertThat(ids(getCoupons(promotionId, "?from=2027-01-05&to=2027-01-05"), "id")).isEmpty();
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
		assertThat(delete(couponId).outcome()).isEqualTo("404/CP001");
		assertThat(todayCoupon(promotionId).isNull()).isTrue();
	}

	@Test
	@DisplayName("발급이 없어도 발급 시작 시각 정각부터 삭제는 409(CP014)이고 회차는 회원 상세에 그대로 나온다")
	void rejectsDeletionAtIssueStart() {
		long couponId = createPrepared(campaign());
		moveTo(ISSUE_START);

		assertThat(delete(couponId).outcome()).isEqualTo("409/CP014");

		assertThat(todayCoupon(promotionOf(couponId)).at("/id").asLong()).isEqualTo(couponId);
	}

	@Test
	@DisplayName("준비하지 못한 채 시작 시각이 지난 회차는 재고 준비가 409(CP010)이고, 발급 시작을 그날의 미래로 늦추면 준비되어 새 시작 시각부터 총수량만큼 발급한다")
	void opensUnpreparedCouponAtPostponedIssueStart() {
		long couponId = create(campaign());
		moveTo(DURING_ISSUE);
		Instant postponed = DURING_ISSUE.plus(2, ChronoUnit.HOURS);
		assertThat(prepare(couponId).outcome()).isEqualTo("409/CP010");

		assertThat(update(couponId, "{\"issue_start_at\":\"" + postponed + "\"}").outcome()).isEqualTo("200/");
		assertThat(prepare(couponId).outcome()).isEqualTo("200/");

		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP005");
		moveTo(postponed);
		assertIssuesExactly(couponId, 10);
	}

	@Test
	@DisplayName("준비하지 못한 회차는 시작 시각이 되어도 수량을 바꾸고 지울 수 있으며, 지우면 회차 조회에 나오지 않는다")
	void changesQuantityAndDeletesUnpreparedCouponAfterIssueStart() {
		long promotionId = createActivePromotion(promotion());
		long couponId = createCoupon(promotionId, campaign());
		moveTo(ISSUE_START);

		assertThat(changeQuantity(couponId, "{\"total_quantity\":5}").outcome()).isEqualTo("200/");
		assertThat(coupons(promotionId).at("/0/total_quantity").asInt()).isEqualTo(5);
		assertThat(delete(couponId).outcome()).isEqualTo("200/");

		assertThat(coupons(promotionId)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"discount_value\":1}", "{\"is_active\":false}", "{\"total_quantity\":5}",
		"{\"issue_end_at\":\"2027-01-05T14:59:59.999999Z\"}", "{\"usable_until\":\"2027-01-06T00:00:00Z\"}"})
	@DisplayName("준비하지 못한 회차는 시작 시각이 지나도 발급이 시작된 회차에는 막는 설정까지 고칠 수 있다")
	void updatesUnpreparedCouponAfterIssueStart(String body) {
		long promotionId = createActivePromotion(promotion());
		long couponId = createCoupon(promotionId, campaign());
		moveTo(DURING_ISSUE);

		assertThat(update(couponId, body).outcome()).isEqualTo("200/");

		mapper.readTree(body).properties().forEach(changed -> assertThat(coupons(promotionId).get(0)
			.get(changed.getKey())).isEqualTo(changed.getValue()));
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

		assertThat(managedCoupon(couponId).get("name").asString()).isEqualTo("새 이름");
		assertThat(managedCoupon(couponId).get("description").asString()).isEqualTo("새 안내");
	}

	@Test
	@DisplayName("합치면 조건을 어기는 두 수정을 겹쳐 보내면 하나만 200이고 다른 하나는 400(CP013)이며, 200을 받은 변경만 남는다")
	void rejectsOneOfConflictingConcurrentUpdates() {
		long couponId = createPrepared(campaign().put("discount_value", 50));

		List<Response> responses = callTogether(() -> update(couponId, "{\"discount_type\":\"PERCENTAGE\"}"),
			() -> update(couponId, "{\"discount_value\":5000}"));

		assertThat(responses).extracting(Response::outcome).containsExactlyInAnyOrder("200/", "400/CP013");
		var campaign = managedCoupon(couponId);
		assertThat(campaign.get("discount_type").asString() + " " + campaign.get("discount_value").asInt())
			.isEqualTo(responses.get(0).status() == 200 ? "PERCENTAGE 50" : "FIXED_AMOUNT 5000");
	}

	@Test
	@DisplayName("재고 준비와 수량 변경이 겹치면 둘 다 200이고 바뀐 총수량만큼만 발급한다")
	void issuesChangedQuantityWhenPreparedTogether() {
		long couponId = create(campaign().put("total_quantity", 4));

		assertThat(callTogether(() -> prepare(couponId), () -> changeQuantity(couponId, "{\"total_quantity\":2}")))
			.extracting(Response::outcome).containsOnly("200/");

		assertThat(managedCoupon(couponId).get("total_quantity").asInt()).isEqualTo(2);
		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, 2);
	}

	@Test
	@DisplayName("두 수량 변경이 겹치면 둘 다 200이고 마지막에 남은 총수량만큼만 발급한다")
	void issuesLastQuantityWhenChangedTogether() {
		long couponId = createPrepared(campaign().put("total_quantity", 4));

		assertThat(callTogether(() -> changeQuantity(couponId, "{\"total_quantity\":2}"),
			() -> changeQuantity(couponId, "{\"total_quantity\":6}")))
			.extracting(Response::outcome).containsOnly("200/");

		int remaining = managedCoupon(couponId).get("total_quantity").asInt();
		assertThat(remaining).isIn(2, 6);
		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, remaining);
	}

	@Test
	@DisplayName("재고 준비와 삭제가 겹쳐도 삭제가 200이면 회차 조회에 나오지 않고 발급은 404(CP001)다")
	void hidesCampaignDeletedWhilePreparing() {
		long promotionId = createActivePromotion(promotion());
		long couponId = createCoupon(promotionId, campaign());

		List<Response> responses = callTogether(() -> prepare(couponId), () -> delete(couponId));

		assertThat(responses.get(0).outcome()).isIn("200/", "404/CP001");
		assertThat(responses.get(1).outcome()).isEqualTo("200/");
		assertThat(coupons(promotionId)).isEmpty();
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"total_quantity\":5}", "{\"discount_value\":3}"})
	@DisplayName("시작 전에 받은 수정을 처리하는 동안 시작 시각이 지나면 발급은 503(CP012)이고, 200으로 끝난 뒤 바뀐 설정으로 201이다")
	void closesIssuanceWhileUpdating(String body) {
		long couponId = createPrepared(percentageCampaign().put("total_quantity", 10));
		AtomicReference<Response> issuedWhileUpdating = new AtomicReference<>();
		willAnswer(invocation -> {
			Object closing = invocation.callRealMethod();
			moveTo(ISSUE_START);
			// 같은 스레드에서 부르면 수정 트랜잭션에 합쳐짐
			issuedWhileUpdating.set(CompletableFuture.supplyAsync(() -> issue(MEMBER, couponId)).join());
			return closing;
		}).given(store).close(any());

		assertThat(update(couponId, body).outcome()).isEqualTo("200/");

		assertThat(issuedWhileUpdating.get().outcome()).isEqualTo("503/CP012");
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		mapper.readTree(body).properties().forEach(changed -> {
			var shown = "discount_value".equals(changed.getKey()) ? owned(MEMBER, couponId) : managedCoupon(couponId);
			assertThat(shown.get(changed.getKey())).isEqualTo(changed.getValue());
		});
	}

	@Test
	@DisplayName("수량 변경이 새 수량을 저장하기 전에 실패하면 503(CP012)으로 닫힌 채 남고, 저절로 다시 열려 원래 수량만큼 발급한다")
	void reopensWithOldQuantityWhenChangeFailedBeforeSaving() {
		long couponId = createPrepared(campaign());
		failAfterClosing();

		assertThat(changeQuantity(couponId, "{\"total_quantity\":5}").outcome()).isEqualTo("503/CP012");

		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("503/CP012");
		reopenService.reopenClosed();
		assertThat(managedCoupon(couponId).get("total_quantity").asInt()).isEqualTo(10);
		assertIssuesExactly(couponId, 10);
	}

	@Test
	@DisplayName("수량 변경이 새 수량을 저장한 뒤 다시 열지 못하면 200이지만 닫힌 채 남고, 저절로 다시 열려 바뀐 수량만큼 발급한다")
	void reopensWithNewQuantityWhenOpeningFailed() {
		long couponId = createPrepared(campaign());
		failToOpen();

		assertThat(changeQuantity(couponId, "{\"total_quantity\":5}").outcome()).isEqualTo("200/");

		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("503/CP012");
		willCallRealMethod().given(store).open(any(), anyBoolean());
		reopenService.reopenClosed();
		assertThat(managedCoupon(couponId).get("total_quantity").asInt()).isEqualTo(5);
		assertIssuesExactly(couponId, 5);
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("발급 종료를 앞당기는 수정이 저장 전이나 뒤에 실패해도, 저절로 다시 열려 회원 상세와 발급이 같은 종료를 따른다")
	void followsSavedIssueEndWhenMovingItFailed(boolean saved) {
		long couponId = createOpen(campaign());
		if (saved) {
			failToOpen();
		} else {
			failAfterClosing();
		}

		assertThat(update(couponId, "{\"issue_end_at\":\"" + DURING_ISSUE.minusSeconds(1) + "\"}").outcome())
			.isEqualTo(saved ? "200/" : "503/CP012");

		willCallRealMethod().given(store).open(any(), anyBoolean());
		reopenService.reopenClosed();
		assertThat(todayCoupon(promotionOf(couponId)).isNull()).isEqualTo(saved);
		assertThat(issue(MEMBER, couponId).outcome()).isEqualTo(saved ? "404/CP001" : "201/");
	}

	@Test
	@DisplayName("시작 직전에 온 삭제와 수량 변경을 처리하는 사이 첫 발급이 확정됐으면, 저장되기 전이어도 409(CP014)이고 발급은 계속된다")
	void locksCampaignWithUnsavedIssue() {
		long couponId = createPrepared(campaign());
		acknowledgeWithoutSaving();
		Map<String, Object> before = row(couponId);
		// 관리 요청은 시작 전 시각에 판정을 시작하고, Redis는 이미 시작 시각
		redis().fixTime(ISSUE_START);
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		assertThat(List.of(delete(couponId), changeQuantity(couponId, "{\"total_quantity\":5}"),
			update(couponId, "{\"discount_value\":999}")))
			.extracting(Response::outcome).containsOnly("409/CP014");

		assertThat(row(couponId)).isEqualTo(before);
		assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
		saveWaiting();
		assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
	}

	@Test
	@DisplayName("재고 준비가 저장되기 전에 실패하면 503(CP012)이고 준비되지 않은 채로 남으며, 다시 준비하면 바뀐 수량만큼 발급한다")
	void preparesAgainAfterFailure() {
		long couponId = create(campaign());
		failAfterClosing();

		assertThat(prepare(couponId).outcome()).isEqualTo("503/CP012");

		assertThat(managedCoupon(couponId).get("stock_prepared").asBoolean()).isFalse();
		willCallRealMethod().given(store).close(any());
		assertThat(changeQuantity(couponId, "{\"total_quantity\":3}").outcome()).isEqualTo("200/");
		assertThat(prepare(couponId).outcome()).isEqualTo("200/");
		moveTo(DURING_ISSUE);
		assertIssuesExactly(couponId, 3);
	}

	@ParameterizedTest
	@ValueSource(strings = {"2027-01-05T01:00:00+09:00", "2027-01-04T16:00:00Z", "2027-01-05T23:59:58.999999+09:00"})
	@DisplayName("발급 시작은 한국 시간으로 이벤트 날짜의 01시부터 발급 종료 직전까지 옮길 수 있다")
	void movesIssueStartWithinEventDate(String issueStartAt) {
		assertThat(update(create(campaign()), "{\"issue_start_at\":\"" + issueStartAt + "\"}").outcome())
			.isEqualTo("200/");
	}

	@ParameterizedTest
	@ValueSource(strings = {"2027-01-05T00:59:59+09:00", "2027-01-05T00:59:59.999999+09:00",
		"2027-01-06T00:00:00+09:00", "2027-01-05T16:00:00Z", "2027-01-04T12:00:00+09:00"})
	@DisplayName("발급 시작을 한국 시간으로 이벤트 날짜의 01시 전이나 다른 날로 옮기면 400(CP013)이고 함께 보낸 이름도 바뀌지 않는다")
	void rejectsIssueStartOutsideEventDate(String issueStartAt) {
		long couponId = create(campaign());
		Map<String, Object> before = row(couponId);

		assertThat(update(couponId, "{\"name\":\"새 이름\",\"issue_start_at\":\"" + issueStartAt + "\"}").outcome())
			.isEqualTo("400/CP013");

		assertThat(row(couponId)).isEqualTo(before);
	}

	@Test
	@DisplayName("발급 종료는 한국 시간으로 이벤트 날짜의 23:59:59.999999까지 늦출 수 있다")
	void movesIssueEndToEndOfEventDate() {
		assertThat(update(create(campaign()), "{\"issue_end_at\":\"2027-01-05T23:59:59.999999+09:00\"}").outcome())
			.isEqualTo("200/");
	}

	@ParameterizedTest
	@ValueSource(strings = {"2027-01-06T00:00:00+09:00", "2027-01-05T23:59:59.9999995+09:00", "2027-01-20T00:00:00Z"})
	@DisplayName("발급 종료를 한국 시간으로 이벤트 날짜의 다음 날 0시나 그 뒤로 늦추면 400(CP013)이고 함께 보낸 사용 종료도 바뀌지 않는다")
	void rejectsIssueEndAfterEventDate(String issueEndAt) {
		long couponId = create(campaign());
		Map<String, Object> before = row(couponId);

		assertThat(update(couponId, """
			{"issue_end_at":"%s","usable_until":"%s"}""".formatted(issueEndAt, issueEndAt)).outcome())
			.isEqualTo("400/CP013");

		assertThat(row(couponId)).isEqualTo(before);
	}

	@Test
	@DisplayName("설정 수정에 이벤트 날짜를 보내면 등록되지 않은 필드로 400(C001)이고 이름과 이벤트 날짜는 그대로다")
	void rejectsEventDateChange() {
		long couponId = create(campaign());
		Map<String, Object> before = row(couponId);

		Response response = update(couponId, "{\"name\":\"새 이름\",\"event_date\":\"2027-01-06\"}");

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly("event_date");
		assertThat(row(couponId)).isEqualTo(before);
	}

	/** Redis에서는 닫혔지만 답을 받지 못해 DB를 바꾸지 않음 */
	private void failAfterClosing() {
		willAnswer(invocation -> {
			invocation.callRealMethod();
			throw new CouponRedisOutcomeUnknownException(new IllegalStateException("stopped"));
		}).given(store).close(any());
	}

	/** DB는 바꿨지만 Redis에서 다시 열지 못함 */
	private void failToOpen() {
		willThrow(new CouponRedisRejectedException("stopped", null)).given(store).open(any(), anyBoolean());
	}

	// 새 회원 quantity + 1명이 차례로 요청해 quantity명만 받고 마지막 회원은 매진
	private void assertIssuesExactly(long couponId, int quantity) {
		List<String> outcomes = insertMembers(quantity + 1).stream()
			.map(memberId -> issue(memberId, couponId).outcome()).toList();
		assertThat(outcomes.subList(0, quantity)).containsOnly("201/");
		assertThat(outcomes.getLast()).isEqualTo("409/CP002");
	}

	// 유리·불리를 모두 만들 수 있게 최대 할인액과 최소 결제 금액을 둔 정률 캠페인
	private ObjectNode percentageCampaign() {
		return campaign().put("discount_type", "PERCENTAGE").put("discount_value", 30)
			.put("max_discount_amount", 10000).put("min_payment_price", 50000);
	}

	/** 관리자 조회에 나오는, 기본 캠페인 날짜의 회차 목록 */
	private JsonNode coupons(long promotionId) {
		return getCoupons(promotionId, "?from=2027-01-05&to=2027-01-05").data().get("infos");
	}

	private Map<String, Object> row(long couponId) {
		return jdbc.queryForMap("SELECT * FROM coupon WHERE id = ?", couponId);
	}
}
