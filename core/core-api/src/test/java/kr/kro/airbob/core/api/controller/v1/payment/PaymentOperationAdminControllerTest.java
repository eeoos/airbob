package kr.kro.airbob.core.api.controller.v1.payment;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.restdocs.request.PathParametersSnippet;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewQueryService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewQueue;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewQueueItem;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewResult;
import kr.kro.airbob.core.domain.payment.PaymentOperationResolutionReason;
import kr.kro.airbob.core.domain.payment.PaymentOperationStatus;
import kr.kro.airbob.core.domain.payment.PaymentOperationType;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("결제 운영 관리자 API")
class PaymentOperationAdminControllerTest extends ControllerDocsTest {

	private static final String QUEUE = "/api/v1/admin/payment-operations/manual-review";
	private static final String RECONCILIATION = "/api/v1/admin/payment-operations/{operationId}/reconciliation";
	private static final String MARK_NOT_PAID = "/api/v1/admin/payment-operations/{operationId}/mark-not-paid";
	private static final UUID OPERATION_UID = UUID.fromString("00000000-0000-0000-0000-000000000040");
	private static final String MARK_NOT_PAID_BODY = "{\"expected_version\":7,\"reason_code\":\"PROVIDER_PAYMENT_NOT_FOUND\",\"evidence_reference\":\"incident/ABC-123\"}";

	@Autowired
	private PaymentOperationManualReviewQueryService queryService;
	@Autowired
	private PaymentOperationManualReviewCommandService commandService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	private static PathParametersSnippet operationIdParameter() {
		return pathParameters(parameterWithName("operationId")
			.description("수동 확인 목록의 operation_uid. UUID가 아니면 400(C004)"));
	}

	private static Arguments error(CoreException exception, ErrorType expected, String situation) {
		return Arguments.of(exception, expected, situation);
	}

	@Nested
	@DisplayName("수동 확인 결제 조회")
	class GetManualReviewQueueTest {

		@Test
		@DisplayName("수동 확인이 필요한 작업을 오래된 순으로 허용 작업·버전과 함께 응답하고 민감한 값은 응답하지 않는다")
		void returnsManualReviewQueue() throws Exception {
			given(queryService.getManualReviewQueue(2)).willReturn(new PaymentOperationManualReviewQueue(List.of(
				new PaymentOperationManualReviewQueueItem(OPERATION_UID, PaymentOperationType.CONFIRM, 5, 1,
					Instant.parse("2027-01-01T00:00:00Z"), 7L, true),
				new PaymentOperationManualReviewQueueItem(UUID.fromString("00000000-0000-0000-0000-000000000041"),
					PaymentOperationType.CANCEL, 3, 2, Instant.parse("2027-01-01T00:01:00.123456Z"), 4L, false)),
				true));

			mockMvc.perform(get(QUEUE).cookie(SESSION).queryParam("limit", "2"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.items[0].operation_uid").value(is(OPERATION_UID.toString())))
				.andExpect(jsonPath("$.data.items[0].operation_type").value(is("CONFIRM")))
				.andExpect(jsonPath("$.data.items[0].review_required_at").value(is("2027-01-01T00:00:00Z")))
				.andExpect(jsonPath("$.data.items[0].attempt_count").value(is(5)))
				.andExpect(jsonPath("$.data.items[0].manual_review_count").value(is(1)))
				.andExpect(jsonPath("$.data.items[0].version").value(is(7)))
				.andExpect(jsonPath("$.data.items[0].available_actions[0]").value(is("REQUEST_RECONCILIATION")))
				.andExpect(jsonPath("$.data.items[0].available_actions[1]").value(is("MARK_NOT_PAID")))
				.andExpect(jsonPath("$.data.items[1].operation_type").value(is("CANCEL")))
				.andExpect(jsonPath("$.data.items[1].review_required_at").value(is("2027-01-01T00:01:00.123456Z")))
				.andExpect(jsonPath("$.data.items[1].available_actions.length()").value(is(1)))
				.andExpect(jsonPath("$.data.items[1].available_actions[0]").value(is("REQUEST_RECONCILIATION")))
				.andExpect(jsonPath("$.data.has_more").value(is(true)))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(parameterWithName("limit").optional().description(
						"조회할 작업 수. 1~100, 기본 50. 범위 밖은 400(C001), 정수가 아니면 400(C004)")),
					successResponse(
						fieldWithPath("items[].operation_uid").description("관리 API 경로의 operationId로 쓸 작업 UUID"),
						fieldWithPath("items[].operation_type").description("CONFIRM(승인) 또는 CANCEL(취소)"),
						fieldWithPath("items[].review_required_at").description(
							"가장 최근 수동 확인 상태에 들어간 UTC 시각. 목록은 이 값·내부 ID 오름차순"),
						fieldWithPath("items[].attempt_count").description("현재 처리 주기의 시도 횟수. 대사 요청 때 0으로 초기화"),
						fieldWithPath("items[].manual_review_count").description("수동 확인 상태에 들어간 누적 횟수"),
						fieldWithPath("items[].version").description("관리 요청의 expected_version으로 보낼 버전"),
						fieldWithPath("items[].available_actions").description(
							"지금 허용된 작업. 모든 작업에 REQUEST_RECONCILIATION, 미결제 확정 자격이 확인된 CONFIRM 작업에만 MARK_NOT_PAID. 요청 때 다시 검증"),
						fieldWithPath("has_more").description(
							"limit을 넘는 대기 작업이 있는지 여부. 다음 페이지 커서는 없으며 앞선 작업을 처리한 뒤 다시 조회"))));
		}

		@Test
		@DisplayName("limit을 생략하면 50으로 조회하고 대상이 없으면 빈 배열로 응답한다")
		void passesDefaultLimit() throws Exception {
			given(queryService.getManualReviewQueue(50))
				.willReturn(new PaymentOperationManualReviewQueue(List.of(), false));

			mockMvc.perform(get(QUEUE).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.items").isArray())
				.andExpect(jsonPath("$.data.items").isEmpty())
				.andExpect(jsonPath("$.data.has_more").value(is(false)));

			then(queryService).should().getManualReviewQueue(50);
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(ints = {0, 101})
		@DisplayName("범위 밖 limit은 조회 없이 400(C001)과 limit, 허용 범위를 담은 사유로 거절한다")
		void rejectsLimitOutOfRange(int limit) throws Exception {
			documentError(mockMvc.perform(get(QUEUE).cookie(SESSION).queryParam("limit", Integer.toString(limit)))
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("limit")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("1 이상 100 이하여야 합니다."))),
				ErrorType.INVALID_INPUT_VALUE, "limit이 1~100 밖, error.data에 limit");

			then(queryService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"abc", "1.5", "2147483648"})
		@DisplayName("정수가 아닌 limit은 조회 없이 400(C004)으로 거절한다")
		void rejectsNonIntegerLimit(String limit) throws Exception {
			documentError(mockMvc.perform(get(QUEUE).cookie(SESSION).queryParam("limit", limit)),
				ErrorType.INVALID_TYPE_VALUE, "limit이 32비트 정수가 아님");

			then(queryService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("결제 대사 요청")
	class RequestReconciliationTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				error(new CoreException(ErrorType.PAYMENT_OPERATION_NOT_FOUND), ErrorType.PAYMENT_OPERATION_NOT_FOUND,
					"작업이 없음"),
				error(new CoreException(ErrorType.PAYMENT_OPERATION_CONFLICT), ErrorType.PAYMENT_OPERATION_CONFLICT,
					"버전이 바뀌었거나 수동 확인 상태가 아니거나 이미 대사 중. 목록을 다시 조회"));
		}

		@Test
		@DisplayName("기대 버전과 관리자를 서비스에 넘기고 202와 접수 상태, 새 버전을 응답한다")
		void requestsReconciliation() throws Exception {
			given(commandService.requestReconciliation(OPERATION_UID, MEMBER_ID, 7L))
				.willReturn(new PaymentOperationManualReviewResult(OPERATION_UID, PaymentOperationStatus.QUEUED, 8L));

			mockMvc.perform(post(RECONCILIATION, OPERATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"expected_version\":7}"))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.operation_uid").value(is(OPERATION_UID.toString())))
				.andExpect(jsonPath("$.data.status").value(is("QUEUED")))
				.andExpect(jsonPath("$.data.version").value(is(8)))
				.andDo(documentHandler(sessionCookie(), operationIdParameter(),
					requestFields(fieldWithPath("expected_version").description(
						"수동 확인 목록의 version. 0 이상의 JSON 정수, 다르면 409(P006)이므로 목록을 다시 조회")),
					successResponse(
						fieldWithPath("operation_uid").description("관리 작업 대상 UUID"),
						fieldWithPath("status").description("관리자용 작업 상태. 대사 접수는 QUEUED"),
						fieldWithPath("version").description("요청 반영 직후의 버전. 후속 처리로 다시 바뀔 수 있음"))));

			then(commandService).should().requestReconciliation(OPERATION_UID, MEMBER_ID, 7L);
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"7.9", "7.0", "7e0", "\"7\"", "\"\"", "9223372036854775808"})
		@DisplayName("기대 버전이 64비트 JSON 정수가 아니면 바꿔 받지 않고 서비스 호출 없이 400(C004)과 expected_version 항목으로 거절한다")
		void rejectsNonIntegerVersion(String version) throws Exception {
			documentError(mockMvc.perform(post(RECONCILIATION, OPERATION_UID).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"expected_version\":" + version + "}"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("expected_version"))),
				ErrorType.INVALID_TYPE_VALUE,
				"expected_version이 64비트를 넘거나 JSON 정수가 아님(소수·지수·문자열), error.data에 expected_version");

			then(commandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"{}", "{\"expected_version\":null}", "{\"expected_version\":-1}", "null"})
		@DisplayName("기대 버전이 없거나 음수면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidReconciliation(String body) throws Exception {
			documentError(mockMvc.perform(post(RECONCILIATION, OPERATION_UID).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body)), ErrorType.INVALID_INPUT_VALUE,
				"expected_version 누락·음수, 요청 본문이 JSON null");

			then(commandService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("UUID가 아닌 작업 ID는 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsMalformedOperationId() throws Exception {
			documentError(mockMvc.perform(post(RECONCILIATION, "invalid").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"expected_version\":7}")),
				ErrorType.INVALID_TYPE_VALUE, "operationId가 UUID가 아님");

			then(commandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(commandService).requestReconciliation(any(), anyLong(), anyLong());

			documentError(mockMvc.perform(post(RECONCILIATION, OPERATION_UID).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"expected_version\":7}")), expected, situation);
		}
	}

	@Nested
	@DisplayName("미결제 확정")
	class MarkNotPaidTest {

		static Stream<Arguments> invalidMarks() {
			return Stream.of(
				Arguments.of("빈 본문", "{}"),
				Arguments.of("음수 버전", MARK_NOT_PAID_BODY.replace("\"expected_version\":7", "\"expected_version\":-1")),
				Arguments.of("사유 누락",
					MARK_NOT_PAID_BODY.replace("\"reason_code\":\"PROVIDER_PAYMENT_NOT_FOUND\",", "")),
				Arguments.of("증거 누락", MARK_NOT_PAID_BODY.replace(",\"evidence_reference\":\"incident/ABC-123\"", "")),
				Arguments.of("빈 증거", MARK_NOT_PAID_BODY.replace("incident/ABC-123", "")),
				Arguments.of("공백이 든 증거", MARK_NOT_PAID_BODY.replace("incident/ABC-123", "incident ABC")),
				Arguments.of("허용하지 않는 문자", MARK_NOT_PAID_BODY.replace("incident/ABC-123", "case?id=1")),
				Arguments.of("257자 증거", MARK_NOT_PAID_BODY.replace("incident/ABC-123", "x".repeat(257))),
				Arguments.of("null 본문", "null"));
		}

		static Stream<Arguments> unreadableMarks() {
			return Stream.of(
				Arguments.of("정의되지 않은 사유", MARK_NOT_PAID_BODY.replace("PROVIDER_PAYMENT_NOT_FOUND", "ADMIN_DECIDED"),
					"reason_code"),
				Arguments.of("소문자 사유",
					MARK_NOT_PAID_BODY.replace("PROVIDER_PAYMENT_NOT_FOUND", "provider_payment_not_found"),
					"reason_code"),
				Arguments.of("숫자 사유 0", MARK_NOT_PAID_BODY.replace("\"PROVIDER_PAYMENT_NOT_FOUND\"", "0"),
					"reason_code"),
				Arguments.of("숫자 문자열 사유", MARK_NOT_PAID_BODY.replace("\"PROVIDER_PAYMENT_NOT_FOUND\"", "\"1\""),
					"reason_code"),
				Arguments.of("범위 밖 숫자 사유", MARK_NOT_PAID_BODY.replace("\"PROVIDER_PAYMENT_NOT_FOUND\"", "3"),
					"reason_code"),
				Arguments.of("소수 버전", MARK_NOT_PAID_BODY.replace("\"expected_version\":7", "\"expected_version\":7.9"),
					"expected_version"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				error(new CoreException(ErrorType.PAYMENT_OPERATION_NOT_FOUND), ErrorType.PAYMENT_OPERATION_NOT_FOUND,
					"작업이 없음"),
				error(new CoreException(ErrorType.PAYMENT_OPERATION_CONFLICT), ErrorType.PAYMENT_OPERATION_CONFLICT,
					"버전이 바뀜, 수동 확인 상태의 CONFIRM 작업이 아님, 대사 중, 결제 미존재 증거가 없음. 목록을 다시 조회"),
				error(new CoreException(ErrorType.PAYMENT_OPERATION_EXECUTION_FENCE_UNAVAILABLE),
					ErrorType.PAYMENT_OPERATION_EXECUTION_FENCE_UNAVAILABLE,
					"작업을 시작하지 못함(실행 펜스를 얻지 못함). 상태·버전을 다시 확인한 뒤 재시도"));
		}

		@Test
		@DisplayName("기대 버전과 사유, 증거 참조를 서비스에 넘기고 202와 반영된 실패 상태, 새 버전을 응답한다")
		void marksNotPaid() throws Exception {
			given(commandService.markNotPaid(OPERATION_UID, MEMBER_ID, 7L,
				PaymentOperationResolutionReason.PROVIDER_PAYMENT_NOT_FOUND, "incident/ABC-123"))
				.willReturn(new PaymentOperationManualReviewResult(OPERATION_UID, PaymentOperationStatus.DECLINED, 8L));

			mockMvc.perform(post(MARK_NOT_PAID, OPERATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(MARK_NOT_PAID_BODY))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.operation_uid").value(is(OPERATION_UID.toString())))
				.andExpect(jsonPath("$.data.status").value(is("DECLINED")))
				.andExpect(jsonPath("$.data.version").value(is(8)))
				.andDo(documentHandler(sessionCookie(), operationIdParameter(),
					requestFields(
						fieldWithPath("expected_version").description(
							"수동 확인 목록의 version. 0 이상의 JSON 정수, 다르면 409(P006)이므로 목록을 다시 조회"),
						fieldWithPath("reason_code").description(
							"미결제를 확인한 증거의 분류. PROVIDER_PAYMENT_NOT_FOUND·PROVIDER_DASHBOARD_VERIFIED_NOT_PAID·SETTLEMENT_REPORT_VERIFIED_NOT_PAID 중 하나와 글자 그대로 같은 문자열. 숫자·소문자·그 밖의 이름은 400(C004)"),
						fieldWithPath("evidence_reference").description(
							"내부 사건·조사 문서 참조. 영문자·숫자와 _ - / : . ,만, 공백 없이 1~256자. 결제 키·개인정보·결제사 응답은 넣지 않음")),
					successResponse(
						fieldWithPath("operation_uid").description("관리 작업 대상 UUID"),
						fieldWithPath("status").description(
							"관리자용 작업 상태. 미결제 확정은 응답 전에 반영되어 DECLINED(회원 상태 FAILED)"),
						fieldWithPath("version").description("요청 반영 직후의 버전"))));

			then(commandService).should().markNotPaid(OPERATION_UID, MEMBER_ID, 7L,
				PaymentOperationResolutionReason.PROVIDER_PAYMENT_NOT_FOUND, "incident/ABC-123");
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("unreadableMarks")
		@DisplayName("사유가 정의된 이름과 글자 그대로 같지 않거나 버전이 JSON 정수가 아니면 선언 순서 등으로 바꿔 받지 않고 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String label, String body, String field) throws Exception {
			documentError(mockMvc.perform(post(MARK_NOT_PAID, OPERATION_UID).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(jsonPath("$.error.data[0].field").value(is(field))), ErrorType.INVALID_TYPE_VALUE,
				"사유가 정의된 이름과 글자 그대로 같지 않음(숫자·소문자 포함), 버전이 JSON 정수가 아님, error.data에 그 필드");

			then(commandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@EnumSource(PaymentOperationResolutionReason.class)
		@DisplayName("정의된 사유는 모두 받아 서비스에 넘긴다")
		void passesEveryReasonCode(PaymentOperationResolutionReason reason) throws Exception {
			given(commandService.markNotPaid(OPERATION_UID, MEMBER_ID, 7L, reason, "incident/ABC-123"))
				.willReturn(new PaymentOperationManualReviewResult(OPERATION_UID, PaymentOperationStatus.DECLINED, 8L));

			mockMvc.perform(post(MARK_NOT_PAID, OPERATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(MARK_NOT_PAID_BODY.replace("PROVIDER_PAYMENT_NOT_FOUND", reason.name())))
				.andExpect(status().isAccepted());

			then(commandService).should().markNotPaid(OPERATION_UID, MEMBER_ID, 7L, reason, "incident/ABC-123");
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidMarks")
		@DisplayName("필수 값이 없거나 사유·증거 형식이 맞지 않으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidMark(String label, String body) throws Exception {
			documentError(mockMvc.perform(post(MARK_NOT_PAID, OPERATION_UID).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body)), ErrorType.INVALID_INPUT_VALUE,
				"필드 누락, 음수 버전, 증거가 비었거나 허용하지 않는 문자·공백이 있거나 256자 초과, 요청 본문이 JSON null");

			then(commandService).shouldHaveNoInteractions();
		}

		@Test
		@ExtendWith(OutputCaptureExtension.class)
		@DisplayName("형식이 틀린 증거 값은 응답과 로그에 남기지 않는다")
		void redactsRejectedEvidence(CapturedOutput output) throws Exception {
			String secret = "https://provider.test/case?id=secret-validation-value";

			mockMvc.perform(post(MARK_NOT_PAID, OPERATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(MARK_NOT_PAID_BODY.replace("incident/ABC-123", secret)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_INPUT_VALUE.getCode().name())))
				.andExpect(jsonPath("$.error.data[0].field").value(is("evidence_reference")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("영문자·숫자와 _ - / : . , 만 쓸 수 있습니다.")))
				.andExpect(jsonPath("$.error.data[0].value").doesNotExist())
				.andExpect(content().string(not(containsString(secret))));

			assertThat(output).contains("fields=[evidence_reference]").contains("constraints=[Pattern]")
				.doesNotContain(secret);
			then(commandService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("UUID가 아닌 작업 ID는 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsMalformedOperationId() throws Exception {
			documentError(mockMvc.perform(post(MARK_NOT_PAID, "invalid").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(MARK_NOT_PAID_BODY)),
				ErrorType.INVALID_TYPE_VALUE, "operationId가 UUID가 아님");

			then(commandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답하고 Retry-After 헤더는 주지 않는다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(commandService).markNotPaid(any(), anyLong(), anyLong(), any(), any());

			documentError(mockMvc.perform(post(MARK_NOT_PAID, OPERATION_UID).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(MARK_NOT_PAID_BODY))
				.andExpect(header().doesNotExist("Retry-After")), expected, situation);
		}
	}
}
