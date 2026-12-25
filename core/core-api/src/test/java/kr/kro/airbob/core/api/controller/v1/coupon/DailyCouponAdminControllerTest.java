package kr.kro.airbob.core.api.controller.v1.coupon;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.restdocs.payload.JsonFieldType;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.daily.DailyCoupon;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponQueryService;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("매일 여는 쿠폰 이벤트 관리 API")
class DailyCouponAdminControllerTest extends ControllerDocsTest {

	private static final String DAILY_COUPONS = "/api/v1/admin/daily-coupons";

	@Autowired
	private DailyCouponQueryService dailyCouponQueryService;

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
}
