package kr.kro.airbob.core.api.controller.v1.coupon;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.payload.ResponseFieldsSnippet;
import org.springframework.test.web.servlet.ResultActions;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.daily.DailyCoupon;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicyDetail;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicyPatch;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicyService;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponQueryService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("매일 여는 쿠폰 이벤트 관리 API")
class DailyCouponAdminControllerTest extends ControllerDocsTest {

	private static final String DAILY_COUPONS = "/api/v1/admin/daily-coupons";
	private static final String POLICY = DAILY_COUPONS + "/policy";
	private static final String UNCHANGED = "생략하거나 null이면 유지";
	private static final DailyCouponPolicyPatch EMPTY_PATCH = new DailyCouponPolicyPatch(null, null, null, null, null,
		null, null, null, null);

	@Autowired
	private DailyCouponQueryService dailyCouponQueryService;
	@Autowired
	private DailyCouponPolicyService policyService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	@Nested
	@DisplayName("이벤트 캠페인 조회")
	class GetDailyCouponsTest {

		@Test
		@DisplayName("기간의 이벤트 캠페인을 활성·재고 준비 여부와 함께 응답하고 비어 있는 선택 값은 null로 응답한다")
		void returnsDailyCoupons() throws Exception {
			LocalDateTime firstStart = LocalDateTime.parse("2026-12-28T03:00:00");
			LocalDateTime secondStart = LocalDateTime.parse("2027-01-01T03:00:00");
			given(dailyCouponQueryService.getDailyCoupons(LocalDate.parse("2026-12-28"), LocalDate.parse("2027-01-27")))
				.willReturn(List.of(
					new DailyCoupon(101L, LocalDate.parse("2026-12-28"), "12월 28일 고객 감사 선착순 쿠폰", null,
						DiscountType.PERCENTAGE, 10, 50000, 20000, firstStart, firstStart.plusHours(11), firstStart,
						firstStart.plusHours(11), 100, true, true),
					new DailyCoupon(98L, LocalDate.parse("2027-01-01"), "새해 쿠폰", "새해 첫날 쿠폰",
						DiscountType.FIXED_AMOUNT, 5000, null, null, secondStart, secondStart.plusHours(11),
						secondStart, secondStart.plusDays(7), 50, false, false)));

			mockMvc.perform(get(DAILY_COUPONS).cookie(SESSION).param("from", "2026-12-28").param("to", "2027-01-27"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.infos[*].id").value(contains(101, 98)))
				.andExpect(jsonPath("$.data.infos[*].event_date").value(contains("2026-12-28", "2027-01-01")))
				.andExpect(jsonPath("$.data.infos[*].is_active").value(contains(true, false)))
				.andExpect(jsonPath("$.data.infos[*].stock_prepared").value(contains(true, false)))
				.andExpect(jsonPath("$.data.infos[0].description").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[0].discount_type").value(is("PERCENTAGE")))
				.andExpect(jsonPath("$.data.infos[0].issue_start_at").value(is("2026-12-28T03:00:00Z")))
				.andExpect(jsonPath("$.data.infos[0].issue_end_at").value(is("2026-12-28T14:00:00Z")))
				.andExpect(jsonPath("$.data.infos[1].min_payment_price").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].max_discount_amount").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].usable_from").value(is("2027-01-01T03:00:00Z")))
				.andExpect(jsonPath("$.data.infos[1].usable_until").value(is("2027-01-08T03:00:00Z")))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(
						parameterWithName("from").optional()
							.description("조회할 첫 이벤트 날짜(YYYY-MM-DD, 포함). to와 함께 생략하면 오늘의 한국 날짜, to를 보내면 필수"),
						parameterWithName("to").optional()
							.description("조회할 마지막 이벤트 날짜(YYYY-MM-DD, 포함). 두 날을 포함해 31일까지, 생략하면 from부터 30일 뒤")),
					successResponse(
						fieldWithPath("infos[].id").description("캠페인 ID. 재고 준비·수정·삭제 경로의 couponId에 사용"),
						fieldWithPath("infos[].event_date").description("이벤트의 한국 날짜(YYYY-MM-DD). 목록 정렬 기준"),
						fieldWithPath("infos[].name").description("쿠폰 이름"),
						fieldWithPath("infos[].description").optional().type(JsonFieldType.STRING)
							.description("쿠폰 안내. 없으면 null"),
						fieldWithPath("infos[].discount_type").description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
						fieldWithPath("infos[].discount_value").description("할인 값. 정액은 원, 정률은 퍼센트"),
						fieldWithPath("infos[].min_payment_price").optional().type(JsonFieldType.NUMBER)
							.description("할인 전 숙박 금액의 하한. null이면 하한 없음"),
						fieldWithPath("infos[].max_discount_amount").optional().type(JsonFieldType.NUMBER)
							.description("정률 할인액 상한. null이면 상한 없음, 정액에는 적용하지 않음"),
						fieldWithPath("infos[].issue_start_at").description("발급 시작 UTC 시각(포함)"),
						fieldWithPath("infos[].issue_end_at").description("발급 종료 UTC 시각(제외)"),
						fieldWithPath("infos[].usable_from").description("사용 시작 UTC 시각(포함)"),
						fieldWithPath("infos[].usable_until").description("사용 종료 UTC 시각(제외)"),
						fieldWithPath("infos[].total_quantity").description("전체 수량. 남은 수량이 아님"),
						fieldWithPath("infos[].is_active").description("캠페인 활성 여부"),
						fieldWithPath("infos[].stock_prepared")
							.description("재고 준비 여부. false면 회원의 캠페인 목록에 나오지 않고 발급되지 않음"))));
		}

		@Test
		@DisplayName("기간을 생략하면 기본 기간을 서비스가 정하도록 null로 넘기고 캠페인이 없으면 빈 목록으로 응답한다")
		void passesOmittedPeriodAsNull() throws Exception {
			given(dailyCouponQueryService.getDailyCoupons(null, null)).willReturn(List.of());

			mockMvc.perform(get(DAILY_COUPONS).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.infos").isArray())
				.andExpect(jsonPath("$.data.infos").isEmpty());

			then(dailyCouponQueryService).should().getDailyCoupons(null, null);
		}

		@ParameterizedTest
		@CsvSource({"from=&to=", "from=%20&to=%20", "from%5B0%5D=2027-01-01", "from.year=2027"})
		@DisplayName("빈 값은 생략한 것과 같고 등록되지 않은 쿼리는 무시해 기본 기간을 조회한다")
		void passesBlankOrUndeclaredQueriesAsNull(String query) throws Exception {
			given(dailyCouponQueryService.getDailyCoupons(null, null)).willReturn(List.of());

			mockMvc.perform(get(URI.create(DAILY_COUPONS + "?" + query)).cookie(SESSION)).andExpect(status().isOk());

			then(dailyCouponQueryService).should().getDailyCoupons(null, null);
		}

		@Test
		@DisplayName("조회 기간은 쿼리로만 받고 같은 이름의 HTTP 헤더는 쓰지 않는다")
		void ignoresPeriodInHeaders() throws Exception {
			LocalDate from = LocalDate.parse("2027-01-01");
			given(dailyCouponQueryService.getDailyCoupons(from, null)).willReturn(List.of());

			mockMvc.perform(get(DAILY_COUPONS).cookie(SESSION).param("from", "2027-01-01").header("To", "2027-01-06"))
				.andExpect(status().isOk());

			then(dailyCouponQueryService).should().getDailyCoupons(from, null);
		}

		@ParameterizedTest
		@CsvSource({"from=2027-01-01&to=2027-02-01", "from=2027-01-02&to=2027-01-01", "to=2027-01-31",
			"from=%2B10000-01-01"})
		@DisplayName("조회 기간이 맞지 않으면 조회 없이 400(C001)으로 거절한다")
		void rejectsInvalidPeriod(String query) throws Exception {
			documentError(mockMvc.perform(get(URI.create(DAILY_COUPONS + "?" + query)).cookie(SESSION)),
				ErrorType.INVALID_INPUT_VALUE,
				"from 없이 to만 있음, from이 to보다 늦음, 두 날을 포함해 31일 초과, from이 9999-12-31보다 늦음. error.data의 field는 어긴 쿼리 이름");

			then(dailyCouponQueryService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@CsvSource({"from=2027-02-30, from", "from=2027-01-01&to=20270131, to"})
		@DisplayName("날짜를 YYYY-MM-DD로 읽지 못하면 조회 없이 400(C004)과 그 매개변수로 거절한다")
		void rejectsUnreadableDate(String query, String field) throws Exception {
			documentError(mockMvc.perform(get(DAILY_COUPONS + "?" + query).cookie(SESSION))
				.andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE, "from이나 to가 YYYY-MM-DD 날짜가 아님(없는 날짜 포함)");

			then(dailyCouponQueryService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("이벤트 기본값 조회")
	class GetPolicyTest {

		@Test
		@DisplayName("켜짐 여부와 기본값을 응답하고 발급 시각은 초가 0이어도 HH:mm:ss로 응답한다")
		void returnsPolicy() throws Exception {
			given(policyService.getPolicy()).willReturn(policy(false, 100));

			mockMvc.perform(get(POLICY).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.enabled").value(is(false)))
				.andExpect(jsonPath("$.data.name").value(is("고객 감사 선착순 쿠폰")))
				.andExpect(jsonPath("$.data.discount_type").value(is("PERCENTAGE")))
				.andExpect(jsonPath("$.data.discount_value").value(is(10)))
				.andExpect(jsonPath("$.data.max_discount_amount").value(is(20000)))
				.andExpect(jsonPath("$.data.min_payment_price").value(is(50000)))
				.andExpect(jsonPath("$.data.total_quantity").value(is(100)))
				.andExpect(jsonPath("$.data.issue_start_time").value(is("12:00:00")))
				.andExpect(jsonPath("$.data.issue_end_time").value(is("23:59:59")))
				.andExpect(jsonPath("$.data.applies_from").value(is("2026-12-28")))
				.andDo(documentHandler(sessionCookie(), policyResponse()));
		}
	}

	@Nested
	@DisplayName("이벤트 기본값 수정")
	class UpdatePolicyTest {

		private static final String INVALID_FIELD = "보낸 이름이 비었거나 공백만이거나 247자 초과, 할인 값·최대 할인액·전체 수량이 1 미만, 최소 결제 금액이 음수, 본문 null";

		@Test
		@DisplayName("보낸 필드만 서비스에 넘기고 수정된 기본값을 조회와 같은 모양으로 응답한다")
		void updatesPolicy() throws Exception {
			given(policyService.updatePolicy(new DailyCouponPolicyPatch(true, null, null, null, null, null, 200,
				LocalTime.of(12, 0), null))).willReturn(policy(true, 200));

			update("{\"enabled\":true,\"total_quantity\":200,\"issue_start_time\":\"12:00\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.enabled").value(is(true)))
				.andExpect(jsonPath("$.data.total_quantity").value(is(200)))
				.andExpect(jsonPath("$.data.issue_start_time").value(is("12:00:00")))
				.andDo(documentHandler(sessionCookie(),
					requestFields(
						fieldWithPath("enabled").optional().type(JsonFieldType.BOOLEAN)
							.description("이벤트의 켜짐 여부. " + UNCHANGED),
						fieldWithPath("name").optional().type(JsonFieldType.STRING)
							.description("쿠폰 이름. 앞에 날짜가 붙으므로 최대 247자(UTF-16 코드 단위), 공백만은 불가. " + UNCHANGED),
						fieldWithPath("discount_type").optional().type(JsonFieldType.STRING)
							.description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률). " + UNCHANGED),
						fieldWithPath("discount_value").optional().type(JsonFieldType.NUMBER)
							.description("할인 값. 1 이상, 수정 뒤 할인 종류가 정률이면 100 이하. " + UNCHANGED),
						fieldWithPath("max_discount_amount").optional().type(JsonFieldType.NUMBER)
							.description("정률 할인액 상한. 1 이상, null로 상한을 없앨 수 없음. " + UNCHANGED),
						fieldWithPath("min_payment_price").optional().type(JsonFieldType.NUMBER)
							.description("할인 전 숙박 금액의 하한. 0 이상, 0이면 하한 없음. " + UNCHANGED),
						fieldWithPath("total_quantity").optional().type(JsonFieldType.NUMBER)
							.description("하루의 전체 수량. 1 이상. " + UNCHANGED),
						fieldWithPath("issue_start_time").optional().type(JsonFieldType.STRING)
							.description("발급 시작의 한국 시각(HH:mm 또는 HH:mm:ss). 01:00:00 이후, 발급 종료보다 앞. " + UNCHANGED),
						fieldWithPath("issue_end_time").optional().type(JsonFieldType.STRING)
							.description("발급 종료의 한국 시각(HH:mm 또는 HH:mm:ss). " + UNCHANGED)),
					policyResponse()));
		}

		@Test
		@DisplayName("명시한 null은 생략과 같이 null로 넘긴다")
		void passesExplicitNulls() throws Exception {
			given(policyService.updatePolicy(EMPTY_PATCH)).willReturn(policy(false, 100));

			update("""
				{"enabled":null,"name":null,"discount_type":null,"discount_value":null,"max_discount_amount":null,
				"min_payment_price":null,"total_quantity":null,"issue_start_time":null,"issue_end_time":null}""")
				.andExpect(status().isOk());

			then(policyService).should().updatePolicy(EMPTY_PATCH);
		}

		static Stream<Arguments> invalidFields() {
			return Stream.of(
				Arguments.of("{\"name\":\"   \"}", "name"),
				Arguments.of("{\"name\":\"" + "😀".repeat(124) + "\"}", "name"),
				Arguments.of("{\"discount_value\":0}", "discount_value"),
				Arguments.of("{\"max_discount_amount\":0}", "max_discount_amount"),
				Arguments.of("{\"min_payment_price\":-1}", "min_payment_price"),
				Arguments.of("{\"total_quantity\":0}", "total_quantity"));
		}

		@ParameterizedTest(name = "[{index}] {1}")
		@MethodSource("invalidFields")
		@DisplayName("보낸 값이 필드의 범위를 벗어나면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsInvalidField(String body, String field) throws Exception {
			documentError(update(body)
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_INPUT_VALUE, INVALID_FIELD);

			then(policyService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("본문이 JSON null이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsNullBody() throws Exception {
			documentError(update("null"), ErrorType.INVALID_INPUT_VALUE, INVALID_FIELD);

			then(policyService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("적용이 시작되는 날짜는 응답에만 있어, 보내면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsAppliesFrom() throws Exception {
			documentError(update("{\"applies_from\":\"2027-01-01\"}")
				.andExpect(jsonPath("$.error.data[0].field").value(is("applies_from"))),
				ErrorType.INVALID_INPUT_VALUE, "applies_from을 보냄. 서버가 정하는 응답 전용 값");

			then(policyService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"{\"enabled\":\"on\"}|enabled",
			"{\"discount_type\":\"percentage\"}|discount_type",
			"{\"discount_value\":1.5}|discount_value",
			"{\"issue_start_time\":\"24:00\"}|issue_start_time",
			"{\"issue_end_time\":\"2026-12-28T23:59:59+09:00\"}|issue_end_time"})
		@DisplayName("보낸 값을 그 형으로 읽지 못하면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String body, String field) throws Exception {
			documentError(update(body).andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE,
				"발급 시각이 HH:mm이나 HH:mm:ss가 아님(24:00·날짜·오프셋 포함), 할인 종류가 등록된 이름이 아님, 숫자 필드가 32비트 정수가 아님, 켜짐 여부가 true·false가 아님");

			then(policyService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("서비스가 이벤트를 열 수 없는 기본값이라고 거절하면 400(CP013)으로 응답한다")
		void writesInvalidConfiguration() throws Exception {
			DailyCouponPolicyPatch patch = new DailyCouponPolicyPatch(null, null, null, null, null, null, null,
				LocalTime.of(0, 59, 59), null);
			willThrow(new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION)).given(policyService)
				.updatePolicy(patch);

			documentError(update("{\"issue_start_time\":\"00:59:59\"}"), ErrorType.COUPON_INVALID_CONFIGURATION,
				"수정한 뒤의 기본값이 정률 100% 초과, 발급 시작이 01:00:00 전, 발급 시작이 종료와 같거나 늦음. 함께 보낸 값도 바뀌지 않음");
		}

		private ResultActions update(String body) throws Exception {
			return mockMvc.perform(patch(POLICY).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}
	}

	private static DailyCouponPolicyDetail policy(boolean enabled, int totalQuantity) {
		return new DailyCouponPolicyDetail(enabled, "고객 감사 선착순 쿠폰", DiscountType.PERCENTAGE, 10, 20000, 50000,
			totalQuantity, LocalTime.of(12, 0), LocalTime.of(23, 59, 59), LocalDate.parse("2026-12-28"));
	}

	private static ResponseFieldsSnippet policyResponse() {
		return successResponse(
			fieldWithPath("enabled").description("이벤트의 켜짐 여부"),
			fieldWithPath("name").description("쿠폰 이름. 캠페인 이름은 앞에 날짜가 붙음"),
			fieldWithPath("discount_type").description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
			fieldWithPath("discount_value").description("할인 값. 정액은 원, 정률은 퍼센트"),
			fieldWithPath("max_discount_amount").description("정률 할인액 상한. 정액에는 적용하지 않음"),
			fieldWithPath("min_payment_price").description("할인 전 숙박 금액의 하한. 0이면 하한 없음"),
			fieldWithPath("total_quantity").description("하루의 전체 수량"),
			fieldWithPath("issue_start_time").description("발급 시작의 한국 시각(HH:mm:ss, 포함)"),
			fieldWithPath("issue_end_time").description("발급 종료의 한국 시각(HH:mm:ss, 제외)"),
			fieldWithPath("applies_from")
				.description("이 기본값이 적용되기 시작하는 한국 날짜(YYYY-MM-DD). 오늘(발급 시작 시각이 됐으면 내일)부터 이벤트 캠페인이 없는 첫 날짜, 꺼져 있어도 같음"));
	}
}
