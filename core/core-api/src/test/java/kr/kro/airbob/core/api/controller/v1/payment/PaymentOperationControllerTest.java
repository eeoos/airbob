package kr.kro.airbob.core.api.controller.v1.payment;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.headers.HeaderDocumentation.headerWithName;
import static org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.restdocs.payload.JsonFieldType;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.payment.PaymentAccessDeniedException;
import kr.kro.airbob.core.domain.payment.PaymentOperationDetail;
import kr.kro.airbob.core.domain.payment.PaymentOperationDetailRow;
import kr.kro.airbob.core.domain.payment.PaymentOperationNotFoundException;
import kr.kro.airbob.core.domain.payment.PaymentOperationQueryService;
import kr.kro.airbob.core.domain.payment.PaymentOperationStatus;
import kr.kro.airbob.core.domain.payment.PaymentOperationType;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("결제 작업 API")
class PaymentOperationControllerTest extends ControllerDocsTest {

	private static final String OPERATION = "/api/v1/payment-operations/{operationId}";
	private static final UUID OPERATION_UID = UUID.fromString("00000000-0000-0000-0000-000000000040");
	private static final UUID ORDER_ID = UUID.fromString("00000000-0000-0000-0000-000000000020");
	private static final Instant NOW = Instant.parse("2027-01-01T00:00:02Z");
	private static final Instant CHECK_IN_AT = Instant.parse("2027-01-10T06:00:00Z");

	@Autowired
	private PaymentOperationQueryService paymentOperationQueryService;

	private static PaymentOperationDetail detail(PaymentOperationType type, PaymentOperationStatus status,
		ReservationStatus reservationStatus, Instant checkInAt) {
		return PaymentOperationDetail.of(new PaymentOperationDetailRow(OPERATION_UID, MEMBER_ID, type, status,
			"PROVIDER_RESULT", LocalDateTime.parse("2027-01-01T00:00:00.123456"), NOW.plusSeconds(5).plusNanos(1),
			ORDER_ID, reservationStatus, checkInAt, NOW.minusSeconds(1)), NOW);
	}

	@Nested
	@DisplayName("결제 작업 상태 조회")
	class GetTest {

		static Stream<Arguments> operationStates() {
			return Stream.of(
				Arguments.of(PaymentOperationType.CONFIRM, PaymentOperationStatus.EXECUTING,
					ReservationStatus.PAYMENT_PROCESSING,
					CHECK_IN_AT, "PROCESSING", "POLL", 2, null, null),
				Arguments.of(PaymentOperationType.CONFIRM, PaymentOperationStatus.WAITING_RETRY,
					ReservationStatus.PAYMENT_PROCESSING, CHECK_IN_AT, "PENDING", "POLL", 6, null, null),
				Arguments.of(PaymentOperationType.CONFIRM, PaymentOperationStatus.APPLIED, ReservationStatus.CONFIRMED,
					CHECK_IN_AT, "SUCCEEDED", "NONE", null, null, null),
				Arguments.of(PaymentOperationType.CONFIRM, PaymentOperationStatus.DECLINED, ReservationStatus.EXPIRED,
					CHECK_IN_AT, "FAILED", "START_NEW_CHECKOUT", null, "PROVIDER_RESULT", "PAYMENT_DECLINED"),
				Arguments.of(PaymentOperationType.CONFIRM, PaymentOperationStatus.DECLINED, ReservationStatus.EXPIRED,
					NOW, "FAILED", "NONE", null, "PROVIDER_RESULT", "PAYMENT_DECLINED"),
				Arguments.of(PaymentOperationType.CONFIRM, PaymentOperationStatus.MANUAL_REVIEW,
					ReservationStatus.PAYMENT_PROCESSING, CHECK_IN_AT, "REQUIRES_REVIEW", "CONTACT_SUPPORT", 30,
					"PROVIDER_RESULT", "PAYMENT_REVIEW_REQUIRED"),
				Arguments.of(PaymentOperationType.CANCEL, PaymentOperationStatus.APPLIED, ReservationStatus.CANCELLED,
					CHECK_IN_AT, "SUCCEEDED", "NONE", null, null, null),
				Arguments.of(PaymentOperationType.CANCEL, PaymentOperationStatus.DECLINED,
					ReservationStatus.CANCELLATION_FAILED, CHECK_IN_AT, "FAILED", "RETRY_CANCELLATION", null,
					"PROVIDER_RESULT", "PAYMENT_CANCELLATION_DECLINED"),
				Arguments.of(PaymentOperationType.CANCEL, PaymentOperationStatus.DECLINED,
					ReservationStatus.CANCELLATION_FAILED, NOW, "FAILED", "CONTACT_SUPPORT", null, "PROVIDER_RESULT",
					"PAYMENT_CANCELLATION_DECLINED"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new PaymentOperationNotFoundException(), ErrorType.PAYMENT_OPERATION_NOT_FOUND, "작업이 없음"),
				Arguments.of(new PaymentAccessDeniedException(), ErrorType.PAYMENT_ACCESS_DENIED, "다른 회원이 요청한 작업"));
		}

		@Test
		@DisplayName("본인이 요청한 작업의 회원용 상태와 다음 행동을 캐시 금지 헤더와 함께 응답한다")
		void returnsOperation() throws Exception {
			given(paymentOperationQueryService.get(OPERATION_UID, MEMBER_ID)).willReturn(detail(
				PaymentOperationType.CONFIRM, PaymentOperationStatus.QUEUED, ReservationStatus.PAYMENT_PROCESSING,
				CHECK_IN_AT));

			mockMvc.perform(get(OPERATION, OPERATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.operation_id").value(is(OPERATION_UID.toString())))
				.andExpect(jsonPath("$.data.order_id").value(is(ORDER_ID.toString())))
				.andExpect(jsonPath("$.data.status").value(is("PENDING")))
				.andExpect(jsonPath("$.data.failure_code").value(nullValue()))
				.andExpect(jsonPath("$.data.updated_at").value(is("2027-01-01T00:00:00.123456Z")))
				.andExpect(jsonPath("$.data.next_action").value(is("POLL")))
				.andExpect(jsonPath("$.data.retry_after_seconds").value(is(2)))
				.andExpect(jsonPath("$.data.user_message").value(is("결제 결과를 확인하고 있습니다. 잠시 후 다시 확인해 주세요.")))
				.andExpect(jsonPath("$.data.server_time").value(is("2027-01-01T00:00:02Z")))
				.andExpect(jsonPath("$.data.user_failure_code").value(nullValue()))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("operationId").description(
						"결제 확인 응답의 operation_id 또는 취소 응답 Location의 UUID. 예약 UID·결제 시도 ID가 아님, UUID가 아니면 400(C004)")),
					responseHeaders(headerWithName("Cache-Control").description("no-store. 응답을 캐시하지 않음")),
					successResponse(
						fieldWithPath("operation_id").description("승인 또는 취소 작업 UUID"),
						fieldWithPath("order_id").description("주문 ID. 예약 UID와 같음"),
						fieldWithPath("status").description(
							"회원용 작업 상태. PENDING(접수·재시도 대기), PROCESSING(처리 중), SUCCEEDED(승인 또는 취소 적용), FAILED(실패 또는 미결제 확정), REQUIRES_REVIEW(운영자 확인 필요). 결제 조회의 DONE·CANCELED와 다름"),
						fieldWithPath("failure_code").optional().type(JsonFieldType.STRING).description(
							"FAILED·REQUIRES_REVIEW에서 줄 수 있는 내부 진단 코드. 그 밖은 null, 사용자 안내에는 쓰지 않음"),
						fieldWithPath("updated_at").description("작업이 마지막으로 바뀐 UTC 시각"),
						fieldWithPath("next_action").description(
							"다음 행동. status보다 우선. POLL(retry_after_seconds 뒤 다시 조회), START_NEW_CHECKOUT(새 견적부터), RETRY_CANCELLATION(취소 재요청), CONTACT_SUPPORT(user_message와 문의 안내), NONE(예약 상세 확인)"),
						fieldWithPath("retry_after_seconds").optional().type(JsonFieldType.NUMBER).description(
							"다시 조회할 간격(초). 진행 중 2~30, REQUIRES_REVIEW 30, SUCCEEDED·FAILED는 null. 값이 있어도 승인·취소 재요청을 뜻하지 않음"),
						fieldWithPath("user_message").description("현재 상태와 다음 행동에 맞는 사용자 안내"),
						fieldWithPath("server_time").description("서버의 현재 UTC 시각"),
						fieldWithPath("user_failure_code").optional().type(JsonFieldType.STRING).description(
							"FAILED는 PAYMENT_DECLINED·PAYMENT_CANCELLATION_DECLINED, REQUIRES_REVIEW는 PAYMENT_REVIEW_REQUIRED, 그 밖은 null"))));

			then(paymentOperationQueryService).should().get(OPERATION_UID, MEMBER_ID);
		}

		@ParameterizedTest(name = "{0} {1}, 예약 {2}")
		@MethodSource("operationStates")
		@DisplayName("작업 상태와 현재 예약 상태, 체크인 시각에 따라 회원용 상태와 다음 행동, 재조회 간격을 공개 필드 10개만 캐시 금지로 응답한다")
		void mapsOperationState(PaymentOperationType type, PaymentOperationStatus operationStatus,
			ReservationStatus reservationStatus, Instant checkInAt, String status, String nextAction,
			Integer retryAfterSeconds, String failureCode, String userFailureCode) throws Exception {
			given(paymentOperationQueryService.get(OPERATION_UID, MEMBER_ID))
				.willReturn(detail(type, operationStatus, reservationStatus, checkInAt));

			mockMvc.perform(get(OPERATION, OPERATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value(is(status)))
				.andExpect(jsonPath("$.data.next_action").value(is(nextAction)))
				.andExpect(jsonPath("$.data.retry_after_seconds").value(retryAfterSeconds == null
					? nullValue() : is(retryAfterSeconds)))
				.andExpect(jsonPath("$.data.failure_code").value(failureCode == null ? nullValue() : is(failureCode)))
				.andExpect(jsonPath("$.data.user_failure_code").value(userFailureCode == null
					? nullValue() : is(userFailureCode)))
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.data.keys()").value(containsInAnyOrder("operation_id", "order_id", "status",
					"failure_code", "updated_at", "next_action", "retry_after_seconds", "user_message", "server_time",
					"user_failure_code")));
		}

		@Test
		@DisplayName("UUID가 아닌 작업 ID는 조회 없이 400(C004)으로 거절한다")
		void rejectsMalformedOperationId() throws Exception {
			documentError(mockMvc.perform(get(OPERATION, "invalid").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"operationId가 UUID가 아님");

			then(paymentOperationQueryService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(BaseException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(paymentOperationQueryService).get(OPERATION_UID, MEMBER_ID);

			documentError(mockMvc.perform(get(OPERATION, OPERATION_UID).cookie(SESSION)), expected, situation);
		}
	}
}
