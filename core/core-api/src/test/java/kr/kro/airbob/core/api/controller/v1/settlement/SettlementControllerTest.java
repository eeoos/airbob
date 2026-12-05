package kr.kro.airbob.core.api.controller.v1.settlement;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.comparesEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.ParameterDescriptor;
import org.springframework.restdocs.request.PathParametersSnippet;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.settlement.HostSettlementDetail;
import kr.kro.airbob.core.domain.settlement.HostSettlementTotals;
import kr.kro.airbob.core.domain.settlement.SettlementAccessDeniedException;
import kr.kro.airbob.core.domain.settlement.SettlementAlreadyPaidException;
import kr.kro.airbob.core.domain.settlement.SettlementLine;
import kr.kro.airbob.core.domain.settlement.SettlementMonthNotClosedException;
import kr.kro.airbob.core.domain.settlement.SettlementNotFoundException;
import kr.kro.airbob.core.domain.settlement.SettlementService;
import kr.kro.airbob.core.domain.settlement.SettlementStatus;
import kr.kro.airbob.core.domain.settlement.SettlementSummary;
import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("정산 API")
class SettlementControllerTest extends ControllerDocsTest {

	private static final String HOST_SETTLEMENTS = "/api/v1/profile/host/settlements";
	private static final String HOST_SUMMARY = HOST_SETTLEMENTS + "/summary";
	private static final String HOST_DETAIL = HOST_SETTLEMENTS + "/{settlementId}";
	private static final String SETTLEMENTS = "/api/v1/admin/settlements";
	private static final String GENERATE = SETTLEMENTS + "/generate";
	private static final String BACKFILL = SETTLEMENTS + "/backfill";
	private static final String PAY = SETTLEMENTS + "/{settlementId}/pay";
	private static final BigDecimal COMMISSION_RATE = new BigDecimal("0.03");
	private static final Instant SETTLED_AT = Instant.parse("2027-03-01T04:00:00Z");

	@Autowired
	private SettlementService settlementService;

	private static SettlementSummary pendingSettlement(long settlementId, long hostId) {
		return new SettlementSummary(settlementId, hostId, LocalDate.parse("2027-01-01"), 150000L, 20000L, 130000L,
			COMMISSION_RATE, 3900L, 126100L, SettlementStatus.PENDING, null);
	}

	private static SettlementSummary paidSettlement(long settlementId) {
		return new SettlementSummary(settlementId, MEMBER_ID, LocalDate.parse("2027-02-01"), 100000L, 0L, 100000L,
			COMMISSION_RATE, 3000L, 97000L, SettlementStatus.PAID, SETTLED_AT);
	}

	// 다른 달 매출의 환불만 있는 달의 음수 정산
	private static SettlementSummary refundOnlySettlement(long settlementId, long hostId) {
		return new SettlementSummary(settlementId, hostId, LocalDate.parse("2027-01-01"), 0L, 50L, -50L,
			COMMISSION_RATE, -2L, -48L, SettlementStatus.PENDING, null);
	}

	// 세 응답 DTO가 같은 설명을 쓰므로, 응답에서 추론하지 않고 타입을 적어 DTO마다 직렬화 타입 확인
	private static FieldDescriptor[] settlementFields(boolean includesHostId) {
		List<FieldDescriptor> fields = new ArrayList<>();
		fields.add(fieldWithPath("settlement_id").type(JsonFieldType.NUMBER)
			.description("정산 ID. 상세 조회·지급 처리 경로의 settlementId"));
		if (includesHostId) {
			fields.add(fieldWithPath("host_id").type(JsonFieldType.NUMBER).description("정산 대상 회원 ID"));
		}
		fields.addAll(List.of(
			fieldWithPath("settlement_month").type(JsonFieldType.STRING)
				.description("정산 월의 1일(YYYY-MM-01). 월 집계는 UTC 날짜 기준"),
			fieldWithPath("gross_amount").type(JsonFieldType.NUMBER)
				.description("그 달에 생성된 CONFIRM 원장의 amount 합계. 숙박일이 아닌 원장 생성일 기준"),
			fieldWithPath("refund_amount").type(JsonFieldType.NUMBER).description(
				"그 달의 CANCEL·PARTIAL_CANCEL 원장의 cancel_amount 합계. 취소 시각의 날짜, 없으면 원장 생성일 기준"),
			fieldWithPath("net_amount").type(JsonFieldType.NUMBER)
				.description("gross_amount - refund_amount. 다른 달 매출의 환불로 음수일 수 있음"),
			fieldWithPath("commission_rate").type(JsonFieldType.NUMBER)
				.description("정산에 저장한 수수료율. 0.03은 3%. 이번 월 집계에 나온 호스트의 PENDING만 재집계 때 현재 설정으로 갱신"),
			fieldWithPath("commission_amount").type(JsonFieldType.NUMBER)
				.description("net_amount × commission_rate를 정수로 HALF_UP 반올림. 음수일 수 있음"),
			fieldWithPath("payout_amount").type(JsonFieldType.NUMBER).description(
				"net_amount - commission_amount. 음수일 수 있고, 실제 송금을 증명하는 값이 아님"),
			fieldWithPath("status").type(JsonFieldType.STRING)
				.description("PENDING(지급 처리 전) 또는 PAID(지급 완료 상태를 기록함. 외부 송금 결과와 별개)"),
			fieldWithPath("settled_at").optional().type(JsonFieldType.STRING)
				.description("지급 완료 상태를 기록한 UTC 시각. 지급 전에는 null")));
		return fields.toArray(FieldDescriptor[]::new);
	}

	private static ParameterDescriptor monthParameter(String name, String description) {
		return parameterWithName(name).description(
			description + ". YYYY-MM(월 두 자리), 연도 1000~9999. 형식이 다르거나 앞뒤 공백이 있으면 400(C001)");
	}

	private static PathParametersSnippet settlementIdParameter() {
		return pathParameters(parameterWithName("settlementId")
			.description("정산 목록 응답의 settlement_id. 64비트 정수가 아니면 400(C004)"));
	}

	private static Arguments error(BaseException exception, ErrorType expected, String situation) {
		return Arguments.of(exception, expected, situation);
	}

	static Stream<String> malformedMonths() {
		return Stream.of("2027-13", "2027-00", "2027-1", "2027-01-01", "", " 2027-01 ", "0000-01", "0999-12",
			"10000-01", "+10000-01");
	}

	static Stream<Arguments> boundaryDateRanges() {
		return Stream.of(Arguments.of("2027-01-01", "2027-01-01"), Arguments.of("1000-01-01", "9999-12-31"));
	}

	static Stream<String> malformedSettlementIds() {
		return Stream.of("invalid", "1.5", "9223372036854775808");
	}

	@Nested
	@DisplayName("내 정산 목록 조회")
	class GetHostSettlementsTest {

		static Stream<Arguments> invalidRanges() {
			return Stream.of(
				Arguments.of("시작일이 종료일보다 늦음",
					get(HOST_SETTLEMENTS).param("from", "2027-02-01").param("to", "2027-01-01")),
				Arguments.of("시작 연도 1000 미만",
					get(HOST_SETTLEMENTS).param("from", "0999-12-31").param("to", "2027-01-01")),
				Arguments.of("종료 연도 9999 초과",
					get(HOST_SETTLEMENTS).param("from", "2027-01-01").param("to", "+10000-01-01")),
				Arguments.of("시작일 누락", get(HOST_SETTLEMENTS).param("to", "2027-01-01")),
				Arguments.of("종료일 누락", get(HOST_SETTLEMENTS).param("from", "2027-01-01")),
				Arguments.of("빈 시작일", get(HOST_SETTLEMENTS).param("from", "").param("to", "2027-01-01")));
		}

		@Test
		@DisplayName("세션 회원의 정산 월 1일이 기간에 드는 정산을 월 오름차순으로 응답한다")
		void returnsHostSettlements() throws Exception {
			given(settlementService.getHostSettlements(MEMBER_ID, LocalDate.parse("2027-01-01"),
				LocalDate.parse("2027-03-31"))).willReturn(List.of(pendingSettlement(101L, MEMBER_ID),
					paidSettlement(102L)));

			mockMvc.perform(get(HOST_SETTLEMENTS).cookie(SESSION).param("from", "2027-01-01").param("to", "2027-03-31"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.length()").value(is(2)))
				.andExpect(jsonPath("$.data[0].settlement_id").value(is(101)))
				.andExpect(jsonPath("$.data[0].settlement_month").value(is("2027-01-01")))
				.andExpect(jsonPath("$.data[0].gross_amount").value(is(150000)))
				.andExpect(jsonPath("$.data[0].refund_amount").value(is(20000)))
				.andExpect(jsonPath("$.data[0].net_amount").value(is(130000)))
				.andExpect(jsonPath("$.data[0].commission_rate").isNumber())
				.andExpect(
					jsonPath("$.data[0].commission_rate").value(comparesEqualTo(COMMISSION_RATE), BigDecimal.class))
				.andExpect(jsonPath("$.data[0].commission_amount").value(is(3900)))
				.andExpect(jsonPath("$.data[0].payout_amount").value(is(126100)))
				.andExpect(jsonPath("$.data[0].status").value(is("PENDING")))
				.andExpect(jsonPath("$.data[0].settled_at").value(nullValue()))
				.andExpect(jsonPath("$.data[1].status").value(is("PAID")))
				.andExpect(jsonPath("$.data[1].settled_at").value(is("2027-03-01T04:00:00Z")))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(
						parameterWithName("from").description(
							"조회 시작일 YYYY-MM-DD(포함). 정산 월의 1일(settlement_month)과 비교하므로 2027-01-15이면 1월 정산은 빠짐. 연도 1000~9999"),
						parameterWithName("to").description("조회 종료일 YYYY-MM-DD(포함). from 이상, 연도 1000~9999")),
					successListResponse(settlementFields(false))));
		}

		@Test
		@DisplayName("기간에 드는 정산이 없으면 빈 배열을 응답한다")
		void returnsEmptyList() throws Exception {
			given(settlementService.getHostSettlements(MEMBER_ID, LocalDate.parse("2027-01-01"),
				LocalDate.parse("2027-01-01"))).willReturn(List.of());

			mockMvc.perform(get(HOST_SETTLEMENTS).cookie(SESSION).param("from", "2027-01-01").param("to", "2027-01-01"))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"success\":true,\"data\":[]}", true));
		}

		@ParameterizedTest(name = "{0} ~ {1}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.settlement.SettlementControllerTest#boundaryDateRanges")
		@DisplayName("같은 날짜와 연도 1000·9999 경계의 기간을 받는다")
		void acceptsBoundaryRanges(String from, String to) throws Exception {
			given(settlementService.getHostSettlements(MEMBER_ID, LocalDate.parse(from), LocalDate.parse(to)))
				.willReturn(List.of());

			mockMvc.perform(get(HOST_SETTLEMENTS).cookie(SESSION).param("from", from).param("to", to))
				.andExpect(status().isOk());

			then(settlementService).should().getHostSettlements(MEMBER_ID, LocalDate.parse(from), LocalDate.parse(to));
		}

		@Test
		@DisplayName("쿼리의 hostId를 무시하고 세션 회원의 정산을 조회한다")
		void ignoresHostIdQuery() throws Exception {
			given(settlementService.getHostSettlements(MEMBER_ID, LocalDate.parse("2027-01-01"),
				LocalDate.parse("2027-03-31"))).willReturn(List.of());

			mockMvc.perform(get(HOST_SETTLEMENTS).cookie(SESSION).param("from", "2027-01-01").param("to", "2027-03-31")
				.param("hostId", "999"))
				.andExpect(status().isOk());

			then(settlementService).should().getHostSettlements(MEMBER_ID, LocalDate.parse("2027-01-01"),
				LocalDate.parse("2027-03-31"));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidRanges")
		@DisplayName("기간이 없거나 뒤집혔거나 연도 범위 밖이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidRange(String label, MockHttpServletRequestBuilder request) throws Exception {
			documentError(mockMvc.perform(request.cookie(SESSION)), ErrorType.INVALID_INPUT_VALUE,
				"from·to 누락이나 빈 값, from이 to보다 늦음, 연도가 1000~9999 밖");

			then(settlementService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"2027-02-30", "2027-1-1", "20270101"})
		@DisplayName("날짜로 해석할 수 없으면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsMalformedDate(String from) throws Exception {
			documentError(mockMvc.perform(get(HOST_SETTLEMENTS).cookie(SESSION).param("from", from)
				.param("to", "2027-03-01")), ErrorType.INVALID_TYPE_VALUE,
				"from·to를 YYYY-MM-DD 날짜로 해석할 수 없거나 없는 날짜");

			then(settlementService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("내 정산 요약 조회")
	class GetHostSummaryTest {

		@Test
		@DisplayName("세션 회원의 저장된 정산 전체를 상태별 지급액 합계와 정산 건수로 응답한다")
		void returnsHostSummary() throws Exception {
			given(settlementService.getHostSummary(MEMBER_ID))
				.willReturn(new HostSettlementTotals(126100L, 1L, 97000L, 1L));

			mockMvc.perform(get(HOST_SUMMARY).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.pending_payout_total").value(is(126100)))
				.andExpect(jsonPath("$.data.pending_count").value(is(1)))
				.andExpect(jsonPath("$.data.paid_payout_total").value(is(97000)))
				.andExpect(jsonPath("$.data.paid_count").value(is(1)))
				.andDo(documentHandler(sessionCookie(),
					successResponse(
						fieldWithPath("pending_payout_total").description(
							"PENDING 정산의 payout_amount 합계. 아직 마감되지 않은 달도 포함될 수 있고, 음수일 수 있음"),
						fieldWithPath("pending_count").description("PENDING 정산 레코드 수. 예약 건수가 아님"),
						fieldWithPath("paid_payout_total").description("PAID 정산의 payout_amount 합계. 음수일 수 있음"),
						fieldWithPath("paid_count").description("PAID 정산 레코드 수. 예약 건수가 아님"))));
		}

		@Test
		@DisplayName("정산이 없으면 금액과 건수를 모두 0으로 응답한다")
		void returnsZeroSummary() throws Exception {
			given(settlementService.getHostSummary(MEMBER_ID)).willReturn(new HostSettlementTotals(0L, 0L, 0L, 0L));

			mockMvc.perform(get(HOST_SUMMARY).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"success\":true,\"data\":{\"pending_payout_total\":0,\"pending_count\":0,"
					+ "\"paid_payout_total\":0,\"paid_count\":0}}", true));
		}
	}

	@Nested
	@DisplayName("내 정산 상세 조회")
	class GetHostSettlementDetailTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				error(new SettlementNotFoundException(), ErrorType.SETTLEMENT_NOT_FOUND, "정산이 없음"),
				error(new SettlementAccessDeniedException(), ErrorType.SETTLEMENT_ACCESS_DENIED, "다른 회원의 정산"));
		}

		@Test
		@DisplayName("세션 회원의 저장된 정산 요약과 현재 원장으로 다시 집계한 숙소별 내역을 응답한다")
		void returnsSettlementDetail() throws Exception {
			given(settlementService.getSettlementDetail(102L, MEMBER_ID)).willReturn(new HostSettlementDetail(
				paidSettlement(102L), List.of(new SettlementLine(201L, "서울 숙소", 70000L, 0L, 70000L),
					new SettlementLine(202L, null, 30000L, 0L, 30000L))));

			mockMvc.perform(get(HOST_DETAIL, 102L).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.settlement_id").value(is(102)))
				.andExpect(jsonPath("$.data.host_id").value(is((int)MEMBER_ID)))
				.andExpect(jsonPath("$.data.settlement_month").value(is("2027-02-01")))
				.andExpect(jsonPath("$.data.payout_amount").value(is(97000)))
				.andExpect(jsonPath("$.data.status").value(is("PAID")))
				.andExpect(jsonPath("$.data.settled_at").value(is("2027-03-01T04:00:00Z")))
				.andExpect(jsonPath("$.data.items.length()").value(is(2)))
				.andExpect(jsonPath("$.data.items[0].accommodation_id").value(is(201)))
				.andExpect(jsonPath("$.data.items[0].accommodation_name").value(is("서울 숙소")))
				.andExpect(jsonPath("$.data.items[0].gross_amount").value(is(70000)))
				.andExpect(jsonPath("$.data.items[0].refund_amount").value(is(0)))
				.andExpect(jsonPath("$.data.items[0].net_amount").value(is(70000)))
				.andExpect(jsonPath("$.data.items[1].accommodation_id").value(is(202)))
				.andExpect(jsonPath("$.data.items[1].accommodation_name").value(nullValue()))
				.andDo(documentHandler(sessionCookie(), settlementIdParameter(),
					successResponse(Stream.concat(Stream.of(settlementFields(true)), Stream.of(
						fieldWithPath("items[].accommodation_id").type(JsonFieldType.NUMBER)
							.description("숙소 ID. items는 숙소 ID 오름차순"),
						fieldWithPath("items[].accommodation_name").optional().type(JsonFieldType.STRING)
							.description("숙소의 현재 이름. 과거 데이터는 null일 수 있음"),
						fieldWithPath("items[].gross_amount").type(JsonFieldType.NUMBER)
							.description("이 숙소의 CONFIRM 원장 amount 합계. 원장 값이 없으면 0"),
						fieldWithPath("items[].refund_amount").type(JsonFieldType.NUMBER).description(
							"이 숙소의 CANCEL·PARTIAL_CANCEL 원장 cancel_amount 합계. 원장 값이 없으면 0"),
						fieldWithPath("items[].net_amount").type(JsonFieldType.NUMBER)
							.description("gross_amount - refund_amount. 원장 값이 없으면 0")))
						.toArray(FieldDescriptor[]::new))));

			then(settlementService).should().getSettlementDetail(102L, MEMBER_ID);
		}

		@Test
		@DisplayName("원장 값이 없는 숙소별 금액은 0으로, 내역이 없으면 빈 배열로 응답한다")
		void returnsZeroForMissingLineAmounts() throws Exception {
			given(settlementService.getSettlementDetail(101L, MEMBER_ID)).willReturn(new HostSettlementDetail(
				pendingSettlement(101L, MEMBER_ID), List.of(new SettlementLine(201L, "서울 숙소", null, null, null))));
			given(settlementService.getSettlementDetail(103L, MEMBER_ID)).willReturn(new HostSettlementDetail(
				refundOnlySettlement(103L, MEMBER_ID), List.of()));

			mockMvc.perform(get(HOST_DETAIL, 101L).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.items[0].gross_amount").value(is(0)))
				.andExpect(jsonPath("$.data.items[0].refund_amount").value(is(0)))
				.andExpect(jsonPath("$.data.items[0].net_amount").value(is(0)));
			mockMvc.perform(get(HOST_DETAIL, 103L).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.payout_amount").value(is(-48)))
				.andExpect(jsonPath("$.data.items").isArray())
				.andExpect(jsonPath("$.data.items.length()").value(is(0)));
		}

		@Test
		@DisplayName("쿼리의 hostId를 무시하고 세션 회원으로 조회한다")
		void ignoresHostIdQuery() throws Exception {
			given(settlementService.getSettlementDetail(101L, MEMBER_ID)).willReturn(new HostSettlementDetail(
				pendingSettlement(101L, MEMBER_ID), List.of()));

			mockMvc.perform(get(HOST_DETAIL, 101L).cookie(SESSION).param("hostId", "999"))
				.andExpect(status().isOk());

			then(settlementService).should().getSettlementDetail(101L, MEMBER_ID);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.settlement.SettlementControllerTest#malformedSettlementIds")
		@DisplayName("정산 ID가 64비트 정수가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsMalformedSettlementId(String settlementId) throws Exception {
			documentError(mockMvc.perform(get(HOST_DETAIL, settlementId).cookie(SESSION)),
				ErrorType.INVALID_TYPE_VALUE, "settlementId가 64비트 정수가 아님");

			then(settlementService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스 예외를 상태와 오류 코드로 응답한다")
		void writesServiceErrors(BaseException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(settlementService).getSettlementDetail(101L, MEMBER_ID);

			documentError(mockMvc.perform(get(HOST_DETAIL, 101L).cookie(SESSION)), expected, situation);
		}
	}

	@Nested
	@DisplayName("월별 정산 조회")
	class GetSettlementsTest {

		@BeforeEach
		void useAdminSession() {
			signInAsAdmin();
		}

		@Test
		@DisplayName("월의 저장된 정산을 상태 조건에 맞춰 호스트 ID 오름차순으로 응답한다")
		void returnsSettlements() throws Exception {
			given(settlementService.getSettlements(YearMonth.of(2027, 1), SettlementStatus.PENDING))
				.willReturn(List.of(pendingSettlement(101L, MEMBER_ID), refundOnlySettlement(103L, 11L)));

			mockMvc.perform(get(SETTLEMENTS).cookie(SESSION).param("month", "2027-01").param("status", "PENDING"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.length()").value(is(2)))
				.andExpect(jsonPath("$.data[0].settlement_id").value(is(101)))
				.andExpect(jsonPath("$.data[0].host_id").value(is((int)MEMBER_ID)))
				.andExpect(jsonPath("$.data[0].settlement_month").value(is("2027-01-01")))
				.andExpect(jsonPath("$.data[0].payout_amount").value(is(126100)))
				.andExpect(jsonPath("$.data[0].status").value(is("PENDING")))
				.andExpect(jsonPath("$.data[0].settled_at").value(nullValue()))
				.andExpect(jsonPath("$.data[1].host_id").value(is(11)))
				.andExpect(jsonPath("$.data[1].status").value(is("PENDING")))
				.andExpect(jsonPath("$.data[1].net_amount").value(is(-50)))
				.andExpect(jsonPath("$.data[1].commission_amount").value(is(-2)))
				.andExpect(jsonPath("$.data[1].payout_amount").value(is(-48)))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(
						monthParameter("month", "조회 월"),
						parameterWithName("status").optional().description(
							"PENDING 또는 PAID(대문자). 생략하거나 빈 값이면 전체 상태, 앞뒤 공백은 무시. 그 밖의 값은 400(C004)")),
					successListResponse(settlementFields(true))));
		}

		@ParameterizedTest(name = "status=[{0}]")
		@ValueSource(strings = {"", "  "})
		@DisplayName("빈 상태 조건은 전체 상태로 조회한다")
		void treatsBlankStatusAsAll(String blank) throws Exception {
			given(settlementService.getSettlements(YearMonth.of(2027, 1), null)).willReturn(List.of());

			mockMvc.perform(get(SETTLEMENTS).cookie(SESSION).param("month", "2027-01").param("status", blank))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"success\":true,\"data\":[]}", true));

			then(settlementService).should().getSettlements(YearMonth.of(2027, 1), null);
		}

		@Test
		@DisplayName("상태 조건을 생략하면 전체 상태로, 앞뒤 공백이 있는 상태는 공백을 빼고 조회한다")
		void readsOmittedAndPaddedStatus() throws Exception {
			mockMvc.perform(get(SETTLEMENTS).cookie(SESSION).param("month", "9999-12"))
				.andExpect(status().isOk());
			mockMvc.perform(get(SETTLEMENTS).cookie(SESSION).param("month", "1000-01").param("status", " PAID "))
				.andExpect(status().isOk());

			then(settlementService).should().getSettlements(YearMonth.of(9999, 12), null);
			then(settlementService).should().getSettlements(YearMonth.of(1000, 1), SettlementStatus.PAID);
		}

		@ParameterizedTest(name = "month=[{0}]")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.settlement.SettlementControllerTest#malformedMonths")
		@DisplayName("월이 YYYY-MM 형식이 아니거나 연도 범위 밖이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsMalformedMonth(String month) throws Exception {
			documentError(mockMvc.perform(get(SETTLEMENTS).cookie(SESSION).param("month", month)),
				ErrorType.INVALID_INPUT_VALUE, "month 누락, YYYY-MM 형식이 아니거나 앞뒤 공백, 연도가 1000~9999 밖");

			then(settlementService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("월이 없으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsMissingMonth() throws Exception {
			documentError(mockMvc.perform(get(SETTLEMENTS).cookie(SESSION)), ErrorType.INVALID_INPUT_VALUE,
				"month 누락, YYYY-MM 형식이 아니거나 앞뒤 공백, 연도가 1000~9999 밖");

			then(settlementService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "status={0}")
		@ValueSource(strings = {"pending", "CANCELLED"})
		@DisplayName("정의되지 않은 상태는 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsUnknownStatus(String status) throws Exception {
			documentError(mockMvc.perform(get(SETTLEMENTS).cookie(SESSION).param("month", "2027-01")
				.param("status", status)), ErrorType.INVALID_TYPE_VALUE, "status가 PENDING·PAID가 아님(소문자 포함)");

			then(settlementService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("월 정산 생성·재집계")
	class GenerateTest {

		@BeforeEach
		void useAdminSession() {
			signInAsAdmin();
		}

		@Test
		@DisplayName("요청한 월을 동기로 생성·재집계하고 data 없이 성공만 응답한다")
		void generatesMonth() throws Exception {
			mockMvc.perform(post(GENERATE).cookie(SESSION).queryParam("month", "2027-01"))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"success\":true}", true))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(monthParameter("month", "생성·재집계할 월. 현재·미래 월도 받음")),
					emptySuccessResponse()));

			then(settlementService).should().generateMonth(YearMonth.of(2027, 1));
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"1000-01", "9999-12"})
		@DisplayName("연도 1000·9999 경계의 월을 받는다")
		void acceptsBoundaryMonths(String month) throws Exception {
			mockMvc.perform(post(GENERATE).cookie(SESSION).queryParam("month", month))
				.andExpect(status().isOk());

			then(settlementService).should().generateMonth(YearMonth.parse(month));
		}

		@ParameterizedTest(name = "month=[{0}]")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.settlement.SettlementControllerTest#malformedMonths")
		@DisplayName("월이 YYYY-MM 형식이 아니거나 연도 범위 밖이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsMalformedMonth(String month) throws Exception {
			documentError(mockMvc.perform(post(GENERATE).cookie(SESSION).queryParam("month", month)),
				ErrorType.INVALID_INPUT_VALUE, "month 누락, YYYY-MM 형식이 아니거나 앞뒤 공백, 연도가 1000~9999 밖");

			then(settlementService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("월이 없으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsMissingMonth() throws Exception {
			documentError(mockMvc.perform(post(GENERATE).cookie(SESSION)), ErrorType.INVALID_INPUT_VALUE,
				"month 누락, YYYY-MM 형식이 아니거나 앞뒤 공백, 연도가 1000~9999 밖");

			then(settlementService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("정산 기간 재집계")
	class BackfillTest {

		static Stream<Arguments> invalidRanges() {
			return Stream.of(
				Arguments.of("시작 월이 종료 월보다 늦음",
					post(BACKFILL).queryParam("from", "2027-02").queryParam("to", "2027-01")),
				Arguments.of("종료 월 형식 오류", post(BACKFILL).queryParam("from", "2027-01").queryParam("to", "2027-13")),
				Arguments.of("종료 연도 9999 초과",
					post(BACKFILL).queryParam("from", "2027-01").queryParam("to", "+10000-01")),
				Arguments.of("시작 월 누락", post(BACKFILL).queryParam("to", "2027-02")),
				Arguments.of("종료 월 누락", post(BACKFILL).queryParam("from", "2027-01")));
		}

		@BeforeEach
		void useAdminSession() {
			signInAsAdmin();
		}

		@Test
		@DisplayName("양 끝 월을 포함한 구간을 서비스에 넘기고 data 없이 성공만 응답한다")
		void backfillsMonths() throws Exception {
			mockMvc.perform(post(BACKFILL).cookie(SESSION).queryParam("from", "2027-01").queryParam("to", "2027-03"))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"success\":true}", true))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(
						monthParameter("from", "시작 월(포함)"),
						monthParameter("to", "종료 월(포함). from 이상이어야 하며 거꾸로면 400(C001)")),
					emptySuccessResponse()));

			then(settlementService).should().backfill(YearMonth.of(2027, 1), YearMonth.of(2027, 3));
		}

		@Test
		@DisplayName("시작 월과 종료 월이 같아도 받는다")
		void acceptsSingleMonth() throws Exception {
			mockMvc.perform(post(BACKFILL).cookie(SESSION).queryParam("from", "2027-01").queryParam("to", "2027-01"))
				.andExpect(status().isOk());

			then(settlementService).should().backfill(YearMonth.of(2027, 1), YearMonth.of(2027, 1));
		}

		@ParameterizedTest(name = "from=[{0}]")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.settlement.SettlementControllerTest#malformedMonths")
		@DisplayName("시작 월이 YYYY-MM 형식이 아니거나 연도 범위 밖이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsMalformedFromMonth(String from) throws Exception {
			documentError(mockMvc.perform(post(BACKFILL).cookie(SESSION).queryParam("from", from)
				.queryParam("to", "2027-02")), ErrorType.INVALID_INPUT_VALUE,
				"from·to 누락, YYYY-MM 형식이 아니거나 앞뒤 공백, 연도가 1000~9999 밖, from이 to보다 늦음");

			then(settlementService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidRanges")
		@DisplayName("월이 없거나 형식이 틀렸거나 구간이 뒤집혔으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidRange(String label, MockHttpServletRequestBuilder request) throws Exception {
			documentError(mockMvc.perform(request.cookie(SESSION)), ErrorType.INVALID_INPUT_VALUE,
				"from·to 누락, YYYY-MM 형식이 아니거나 앞뒤 공백, 연도가 1000~9999 밖, from이 to보다 늦음");

			then(settlementService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("정산 지급 처리")
	class PayTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				error(new SettlementNotFoundException(), ErrorType.SETTLEMENT_NOT_FOUND, "정산이 없음"),
				error(new SettlementAlreadyPaidException(), ErrorType.SETTLEMENT_ALREADY_PAID,
					"이미 PAID. 같은 정산의 지급 요청이 겹치면 하나만 성공하고 나머지도 이 오류"),
				error(new SettlementMonthNotClosedException(), ErrorType.SETTLEMENT_MONTH_NOT_CLOSED,
					"정산 월이 UTC 기준 현재 월이거나 그 뒤"));
		}

		@BeforeEach
		void useAdminSession() {
			signInAsAdmin();
		}

		@Test
		@DisplayName("정산을 지급 완료로 기록하고 data 없이 성공만 응답한다")
		void paysSettlement() throws Exception {
			mockMvc.perform(post(PAY, 101L).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"success\":true}", true))
				.andDo(documentHandler(sessionCookie(), settlementIdParameter(), emptySuccessResponse()));

			then(settlementService).should().markPaid(101L);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.settlement.SettlementControllerTest#malformedSettlementIds")
		@DisplayName("정산 ID가 64비트 정수가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsMalformedSettlementId(String settlementId) throws Exception {
			documentError(mockMvc.perform(post(PAY, settlementId).cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"settlementId가 64비트 정수가 아님");

			then(settlementService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스 예외를 상태와 오류 코드로 응답한다")
		void writesServiceErrors(BaseException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(settlementService).markPaid(101L);

			documentError(mockMvc.perform(post(PAY, 101L).cookie(SESSION)), expected, situation);
		}
	}
}
