package kr.kro.airbob.core.api.controller.v1.statistics;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.restdocs.request.QueryParametersSnippet;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.statistics.DailyRevenueTotal;
import kr.kro.airbob.core.domain.statistics.RevenueStatsService;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("매출 통계 API")
class RevenueStatsControllerTest extends ControllerDocsTest {

	private static final String REVENUE = "/api/v1/admin/stats/revenue";
	private static final String RECOMPUTE = REVENUE + "/recompute";
	private static final String INVALID_RANGE = "from·to 누락이나 빈 값, from이 to보다 늦음, 연도가 1000~9999 밖";
	private static final String MALFORMED_DATE = "from·to를 YYYY-MM-DD 날짜로 해석할 수 없거나 없는 날짜";

	@Autowired
	private RevenueStatsService revenueStatsService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	private static QueryParametersSnippet dateRangeParameters(String purpose) {
		return queryParameters(
			parameterWithName("from").description(purpose + " 시작일. UTC 날짜 YYYY-MM-DD(포함), 연도 1000~9999"),
			parameterWithName("to").description(purpose + " 종료일. UTC 날짜 YYYY-MM-DD(포함), from 이상, 연도 1000~9999"));
	}

	static Stream<Arguments> invalidRanges() {
		return Stream.of(
			Arguments.of("시작일이 종료일보다 늦음", range("2027-02-01", "2027-01-01")),
			Arguments.of("시작 연도 1000 미만", range("0999-12-31", "2027-01-01")),
			Arguments.of("종료 연도 9999 초과", range("2027-01-01", "+10000-01-01")),
			Arguments.of("빈 시작일", range("", "2027-03-01")),
			Arguments.of("시작일 누락",
				(Function<MockHttpServletRequestBuilder, MockHttpServletRequestBuilder>)request -> request.queryParam(
					"to",
					"2027-01-01")),
			Arguments.of("종료일 누락",
				(Function<MockHttpServletRequestBuilder, MockHttpServletRequestBuilder>)request -> request.queryParam(
					"from",
					"2027-01-01")));
	}

	private static Function<MockHttpServletRequestBuilder, MockHttpServletRequestBuilder> range(String from,
		String to) {
		return request -> request.queryParam("from", from).queryParam("to", to);
	}

	@Nested
	@DisplayName("일별 매출 조회")
	class GetDailyRevenueTest {

		@Test
		@DisplayName("기간의 사전 집계를 날짜 오름차순으로 응답하고 집계 행이 없는 날짜는 생략한다")
		void returnsDailyRevenue() throws Exception {
			LocalDate from = LocalDate.parse("2027-01-01");
			LocalDate to = LocalDate.parse("2027-01-31");
			given(revenueStatsService.getDailyRevenue(from, to)).willReturn(List.of(
				new DailyRevenueTotal(from, 150000L, 20000L, 130000L, 2L, 1L),
				new DailyRevenueTotal(LocalDate.parse("2027-01-03"), 0L, 50L, -50L, 0L, 2L)));

			mockMvc.perform(get(REVENUE).cookie(SESSION).param("from", "2027-01-01").param("to", "2027-01-31"))
				.andExpect(status().isOk())
				.andExpect(content().json("""
					{"result":"SUCCESS","data":{"from":"2027-01-01","to":"2027-01-31","source":"stats","items":[
					  {"date":"2027-01-01","gross_amount":150000,"refund_amount":20000,"net_amount":130000,
					   "payment_count":2,"refund_count":1},
					  {"date":"2027-01-03","gross_amount":0,"refund_amount":50,"net_amount":-50,
					   "payment_count":0,"refund_count":2}]},"error":null}
					""", true))
				.andDo(documentHandler(sessionCookie(), dateRangeParameters("조회"),
					successResponse(
						fieldWithPath("from").description("요청한 시작일 그대로"),
						fieldWithPath("to").description("요청한 종료일 그대로"),
						fieldWithPath("source").description("조회 출처. 항상 stats(사전 집계, 실시간 원장 조회가 아님)"),
						fieldWithPath("items[].date").description("집계 기준 UTC 날짜. 날짜 오름차순, 집계 행이 없는 날짜는 생략"),
						fieldWithPath("items[].gross_amount").description(
							"그날 생성된 CONFIRM 원장 행의 amount 합계. 금액이 null인 행은 0으로 계산"),
						fieldWithPath("items[].refund_amount").description(
							"CANCEL·PARTIAL_CANCEL 원장 행의 cancel_amount 합계. 취소 시각의 UTC 날짜, 없으면 원장 생성일 기준. 금액이 null인 행은 0으로 계산"),
						fieldWithPath("items[].net_amount").description(
							"gross_amount - refund_amount. 수수료 차감 전이며 환불 합계가 승인 합계보다 크면 음수"),
						fieldWithPath("items[].payment_count")
							.description("집계한 CONFIRM 원장 행 수. 예약·회원 수가 아니며 금액이 0이거나 null인 행도 1건"),
						fieldWithPath("items[].refund_count").description(
							"집계한 CANCEL·PARTIAL_CANCEL 원장 행 수. 같은 예약의 여러 환불도 각각 계산하고 금액이 null인 행도 1건"))));
		}

		@Test
		@DisplayName("집계 결과가 없으면 items를 빈 배열로 응답한다")
		void returnsEmptyItems() throws Exception {
			LocalDate day = LocalDate.parse("2027-01-01");
			given(revenueStatsService.getDailyRevenue(day, day)).willReturn(List.of());

			mockMvc.perform(get(REVENUE).cookie(SESSION).param("from", "2027-01-01").param("to", "2027-01-01"))
				.andExpect(status().isOk())
				.andExpect(content().json(
					"{\"result\":\"SUCCESS\",\"data\":{\"from\":\"2027-01-01\",\"to\":\"2027-01-01\",\"source\":\"stats\",\"items\":[]},\"error\":null}",
					true));
		}

		@Test
		@DisplayName("연도 1000·9999 경계의 기간을 받는다")
		void acceptsBoundaryRange() throws Exception {
			LocalDate from = LocalDate.parse("1000-01-01");
			LocalDate to = LocalDate.parse("9999-12-31");
			given(revenueStatsService.getDailyRevenue(from, to)).willReturn(List.of());

			mockMvc.perform(get(REVENUE).cookie(SESSION).param("from", "1000-01-01").param("to", "9999-12-31"))
				.andExpect(status().isOk());

			then(revenueStatsService).should().getDailyRevenue(from, to);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.statistics.RevenueStatsControllerTest#invalidRanges")
		@DisplayName("기간이 없거나 뒤집혔거나 연도 범위 밖이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidRange(String label,
			Function<MockHttpServletRequestBuilder, MockHttpServletRequestBuilder> query) throws Exception {
			documentError(mockMvc.perform(query.apply(get(REVENUE).cookie(SESSION))), ErrorType.INVALID_INPUT_VALUE,
				INVALID_RANGE);

			then(revenueStatsService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"2027-02-30", "2027-1-1", "20270101"})
		@DisplayName("날짜로 해석할 수 없으면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsMalformedDate(String from) throws Exception {
			documentError(mockMvc.perform(get(REVENUE).cookie(SESSION).param("from", from).param("to", "2027-03-01")),
				ErrorType.INVALID_TYPE_VALUE, MALFORMED_DATE);

			then(revenueStatsService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("매출 통계 재집계")
	class RecomputeTest {

		@Test
		@DisplayName("기간을 원장에서 동기로 재집계하고 data가 null인 성공만 응답한다")
		void recomputesRange() throws Exception {
			mockMvc
				.perform(
					post(RECOMPUTE).cookie(SESSION).queryParam("from", "2027-01-01").queryParam("to", "2027-01-31"))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), dateRangeParameters("재집계"), emptySuccessResponse()));

			then(revenueStatsService).should().backfill(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-01-31"));
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"1000-01-01", "9999-12-31"})
		@DisplayName("연도 1000·9999 경계의 하루도 재집계한다")
		void acceptsBoundaryDays(String day) throws Exception {
			mockMvc.perform(post(RECOMPUTE).cookie(SESSION).queryParam("from", day).queryParam("to", day))
				.andExpect(status().isOk());

			then(revenueStatsService).should().backfill(LocalDate.parse(day), LocalDate.parse(day));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.statistics.RevenueStatsControllerTest#invalidRanges")
		@DisplayName("기간이 없거나 뒤집혔거나 연도 범위 밖이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidRange(String label,
			Function<MockHttpServletRequestBuilder, MockHttpServletRequestBuilder> query) throws Exception {
			documentError(mockMvc.perform(query.apply(post(RECOMPUTE).cookie(SESSION))), ErrorType.INVALID_INPUT_VALUE,
				INVALID_RANGE);

			then(revenueStatsService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"2027-02-30", "2027-1-1", "20270101"})
		@DisplayName("날짜로 해석할 수 없으면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsMalformedDate(String from) throws Exception {
			documentError(
				mockMvc
					.perform(post(RECOMPUTE).cookie(SESSION).queryParam("from", from).queryParam("to", "2027-03-01")),
				ErrorType.INVALID_TYPE_VALUE, MALFORMED_DATE);

			then(revenueStatsService).shouldHaveNoInteractions();
		}
	}
}
