package kr.kro.airbob.core.api.controller.v1.coupon;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.PathParametersSnippet;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceRebuildService;
import kr.kro.airbob.core.domain.coupon.CouponIssueCancelService;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantinePage;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineProjection;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;
import kr.kro.airbob.core.domain.coupon.CouponIssueRepublishService;
import kr.kro.airbob.core.domain.coupon.CouponQueryService;
import kr.kro.airbob.core.domain.coupon.CouponRebuildRejection;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("쿠폰 발급 복구 API")
class CouponIssuanceAdminControllerTest extends ControllerDocsTest {

	private static final String QUARANTINES = "/api/v1/admin/coupon-issuance/quarantines";
	private static final String RETRY = QUARANTINES + "/{quarantineId}/retry";
	private static final String CANCEL = QUARANTINES + "/{quarantineId}/cancel";
	private static final String REBUILD = "/api/v1/admin/coupon-issuance/rebuild";
	private static final String REASON = "{\"reason\":\"탈퇴한 회원의 발급\"}";
	private static final Arguments NOT_FOUND = Arguments.of(
		new CoreException(ErrorType.COUPON_ISSUE_QUARANTINE_NOT_FOUND), ErrorType.COUPON_ISSUE_QUARANTINE_NOT_FOUND,
		"격리 목록에 없는 식별자");
	private static final Arguments NOT_QUARANTINED = Arguments.of(
		new CoreException(ErrorType.COUPON_ISSUE_NOT_QUARANTINED), ErrorType.COUPON_ISSUE_NOT_QUARANTINED,
		"처리 상태가 QUARANTINED가 아님(저장을 기다리거나 이미 저장됐거나 취소 중이거나 취소됨). 목록을 다시 조회");

	@Autowired
	private JsonMapper objectMapper;
	@Autowired
	private CouponQueryService couponQueryService;
	@Autowired
	private CouponIssueRepublishService republishService;
	@Autowired
	private CouponIssueCancelService cancelService;
	@Autowired
	private CouponIssuanceRebuildService rebuildService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	private static PathParametersSnippet quarantineIdParameter() {
		return pathParameters(parameterWithName("quarantineId").description("격리 목록의 id"));
	}

	@Nested
	@DisplayName("격리된 쿠폰 발급 조회")
	class GetIssueQuarantinesTest {

		@Test
		@DisplayName("격리된 발급을 원인·처리 상태와 함께 응답하고 취소하지 않은 발급의 취소 사유는 null로 응답한다")
		void returnsQuarantines() throws Exception {
			String nextCursor = new CursorEncoder(objectMapper)
				.encode(new CursorData(31L, LocalDateTime.parse("2027-01-10T00:00:00")));
			given(couponQueryService.getIssueQuarantines(null, new CursorRequest.CursorPageRequest(2, null, null)))
				.willReturn(new CouponIssueQuarantinePage(List.of(
					new CouponIssueQuarantineProjection(32L, 101L, 10L, 7, CouponIssueQuarantineCause.NUMBER_CONFLICT,
						CouponIssueQuarantineStatus.QUARANTINED, null, Instant.parse("2027-01-10T00:00:01.123456Z")),
					new CouponIssueQuarantineProjection(31L, 101L, 11L, 8, CouponIssueQuarantineCause.MEMBER_NOT_FOUND,
						CouponIssueQuarantineStatus.CANCELED, "탈퇴한 회원의 발급", Instant.parse("2027-01-10T00:00:00Z"))),
					new CursorResponse.PageInfo(true, nextCursor, 2)));

			mockMvc.perform(get(QUARANTINES).cookie(SESSION).param("size", "2"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.infos[0].id").value(is(32)))
				.andExpect(jsonPath("$.data.infos[*].coupon_id").value(everyItem(is(101))))
				.andExpect(jsonPath("$.data.infos[0].member_id").value(is(10)))
				.andExpect(jsonPath("$.data.infos[0].issue_number").value(is(7)))
				.andExpect(jsonPath("$.data.infos[0].cause").value(is("NUMBER_CONFLICT")))
				.andExpect(jsonPath("$.data.infos[0].status").value(is("QUARANTINED")))
				.andExpect(jsonPath("$.data.infos[0].cancel_reason").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[0].quarantined_at").value(is("2027-01-10T00:00:01.123456Z")))
				.andExpect(jsonPath("$.data.infos[1].status").value(is("CANCELED")))
				.andExpect(jsonPath("$.data.infos[1].cancel_reason").value(is("탈퇴한 회원의 발급")))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(is(nextCursor)))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(cursorParameters()).and(parameterWithName("status").optional().description(
						"QUARANTINED·RETRYING·SAVED·CANCELING·CANCELED(대소문자 구분). 생략하거나 빈 값이면 모든 처리 상태, 바꾸면 cursor 없이 처음부터")),
					successResponse(
						fieldWithPath("infos[].id").description("다시 저장·취소 API의 quarantineId"),
						fieldWithPath("infos[].coupon_id").description("캠페인 ID"),
						fieldWithPath("infos[].member_id").description("발급받은 회원 ID. 회원이 없을 수도 있음"),
						fieldWithPath("infos[].issue_number").description("캠페인 안에서 1부터 매긴 발급 번호"),
						fieldWithPath("infos[].cause").description(
							"저장할 수 없는 원인. UNREADABLE_MESSAGE(발급 메시지를 읽지 못함), MEMBER_NOT_FOUND(회원 없음), COUPON_NOT_FOUND(캠페인 없음), NUMBER_CONFLICT(다른 회원의 저장된 발급과 번호 겹침), OVER_TOTAL_QUANTITY(총수량을 넘는 번호)"),
						fieldWithPath("infos[].status").description(
							"처리 상태. QUARANTINED(격리됨), RETRYING(격리가 풀려 저장을 기다림), SAVED(저장됨), CANCELING(취소 중), CANCELED(취소됨)"),
						fieldWithPath("infos[].cancel_reason").optional().type(JsonFieldType.STRING)
							.description("취소 사유. 취소하지 않은 발급은 null"),
						fieldWithPath("infos[].quarantined_at").description("가장 최근에 격리된 UTC 시각. 목록 정렬 기준"))
						.andWithPrefix("data.", pageInfoFields())));
		}

		@ParameterizedTest
		@ValueSource(strings = {"QUARANTINED", "RETRYING", "SAVED", "CANCELING", "CANCELED"})
		@DisplayName("처리 상태와 커서를 풀어 크기와 함께 넘긴다")
		void passesStatusAndDecodedCursor(String status) throws Exception {
			LocalDateTime quarantinedAt = LocalDateTime.parse("2027-01-10T00:00:00.123456");
			var request = new CursorRequest.CursorPageRequest(5, 31L, quarantinedAt);
			given(couponQueryService.getIssueQuarantines(CouponIssueQuarantineStatus.valueOf(status), request))
				.willReturn(new CouponIssueQuarantinePage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(QUARANTINES).cookie(SESSION).param("size", "5").param("status", status)
				.param("cursor", new CursorEncoder(objectMapper).encode(new CursorData(31L, quarantinedAt))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.infos").isEmpty())
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()));

			then(couponQueryService).should()
				.getIssueQuarantines(CouponIssueQuarantineStatus.valueOf(status), request);
		}

		@Test
		@DisplayName("처리 상태가 빈 값이면 거르지 않는다")
		void doesNotFilterByEmptyStatus() throws Exception {
			var request = new CursorRequest.CursorPageRequest(20, null, null);
			given(couponQueryService.getIssueQuarantines(null, request))
				.willReturn(new CouponIssueQuarantinePage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(QUARANTINES).cookie(SESSION).param("status", ""))
				.andExpect(status().isOk());

			then(couponQueryService).should().getIssueQuarantines(null, request);
		}

		@ParameterizedTest
		@ValueSource(strings = {"UNKNOWN", "quarantined", "0"})
		@DisplayName("없는 처리 상태는 조회 없이 400(C004)으로 거절한다")
		void rejectsUnknownStatus(String status) throws Exception {
			documentError(mockMvc.perform(get(QUARANTINES).cookie(SESSION).param("status", status)),
				ErrorType.INVALID_TYPE_VALUE, "status가 정해진 다섯 값이 아님(대소문자 구분)");

			then(couponQueryService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("격리된 쿠폰 발급 다시 저장")
	class RetryQuarantinedIssueTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(NOT_FOUND, NOT_QUARANTINED);
		}

		@Test
		@DisplayName("본문 없이 격리를 풀고 data를 null로 응답한다")
		void retriesIssue() throws Exception {
			mockMvc.perform(post(RETRY, 32).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), quarantineIdParameter(), emptySuccessResponse()));

			then(republishService).should().retry(32L);
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(republishService).retry(32L);

			documentError(mockMvc.perform(post(RETRY, 32).cookie(SESSION)), expected, situation);
		}

		@Test
		@DisplayName("식별자가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(post(RETRY, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 격리 식별자가 숫자가 아님");

			then(republishService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("격리된 쿠폰 발급 취소")
	class CancelQuarantinedIssueTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(NOT_FOUND, NOT_QUARANTINED,
				Arguments.of(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE),
					ErrorType.COUPON_ISSUANCE_UNAVAILABLE,
					"발급 저장소가 응답하지 않아 취소하지 못함. 발급은 격리된 채 남으므로 잠시 뒤 다시 요청"));
		}

		static Stream<Arguments> invalidReasons() {
			return Stream.of(
				Arguments.of("사유 누락", "{}"),
				Arguments.of("null 사유", "{\"reason\":null}"),
				Arguments.of("빈 사유", "{\"reason\":\"\"}"),
				Arguments.of("공백만 있는 사유", "{\"reason\":\"   \"}"),
				Arguments.of("201자 사유", "{\"reason\":\"" + "가".repeat(201) + "\"}"));
		}

		@Test
		@DisplayName("사유를 넘기고 data를 null로 응답한다")
		void cancelsIssue() throws Exception {
			mockMvc.perform(post(CANCEL, 32).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(REASON))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), quarantineIdParameter(),
					requestFields(fieldWithPath("reason")
						.description("취소 사유. 공백만은 안 되고 200자까지(UTF-16 코드 단위). 격리 목록의 cancel_reason에 남음")),
					emptySuccessResponse()));

			then(cancelService).should().cancel(32L, "탈퇴한 회원의 발급");
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidReasons")
		@DisplayName("사유가 없거나 공백뿐이거나 200자를 넘으면 서비스 호출 없이 400(C001)과 reason 항목으로 거절한다")
		void rejectsInvalidReason(String label, String body) throws Exception {
			documentError(mockMvc.perform(post(CANCEL, 32).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)).andExpect(jsonPath("$.error.data[0].field").value(is("reason"))),
				ErrorType.INVALID_INPUT_VALUE, "사유 누락·null·공백만·200자 초과, error.data에 reason");

			then(cancelService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(cancelService).cancel(32L, "탈퇴한 회원의 발급");

			documentError(mockMvc.perform(post(CANCEL, 32).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(REASON)), expected, situation);
		}

		@Test
		@DisplayName("식별자가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(post(CANCEL, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(REASON)), ErrorType.INVALID_TYPE_VALUE, "경로의 격리 식별자가 숫자가 아님");

			then(cancelService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("쿠폰 발급 기록 재건")
	class RebuildTest {

		@Test
		@DisplayName("본문 없이 재건하고 data를 null로 응답한다")
		void rebuilds() throws Exception {
			mockMvc.perform(post(REBUILD).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), emptySuccessResponse()));

			then(rebuildService).should().rebuild();
		}

		@ParameterizedTest
		@EnumSource
		@DisplayName("재건할 수 없으면 409(CP016)와 error.data의 이유로 거절한다")
		void writesRejectionReason(CouponRebuildRejection.Reason reason) throws Exception {
			willThrow(new CoreException(ErrorType.COUPON_REBUILD_REJECTED, new CouponRebuildRejection(reason)))
				.given(rebuildService).rebuild();

			documentError(mockMvc.perform(post(REBUILD).cookie(SESSION))
				.andExpect(jsonPath("$.error.data.reason").value(is(reason.name()))),
				ErrorType.COUPON_REBUILD_REJECTED, "재건할 수 없음. error.data.reason에 이유");
		}

		@Test
		@DisplayName("끝내지 못하면 503(CP012)으로 응답한다")
		void writesUnavailable() throws Exception {
			willThrow(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE)).given(rebuildService).rebuild();

			documentError(mockMvc.perform(post(REBUILD).cookie(SESSION)), ErrorType.COUPON_ISSUANCE_UNAVAILABLE,
				"발급 저장소가 멈춰 재건을 끝내지 못함. 살아난 뒤 다시 요청하면 처음부터 되살림");
		}
	}
}
