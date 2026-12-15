package kr.kro.airbob.core.api.controller.v1.payment;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.payment.PaymentConfirmation;
import kr.kro.airbob.core.domain.payment.PaymentDetail;
import kr.kro.airbob.core.domain.payment.PaymentMethod;
import kr.kro.airbob.core.domain.payment.PaymentOperationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationReceipt;
import kr.kro.airbob.core.domain.payment.PaymentOperationStatus;
import kr.kro.airbob.core.domain.payment.PaymentQueryService;
import kr.kro.airbob.core.domain.payment.PaymentStatus;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("결제 API")
class PaymentControllerTest extends ControllerDocsTest {

	private static final String CONFIRM = "/api/v1/payments/confirm";
	private static final String BY_PAYMENT_KEY = "/api/v1/payments/{paymentKey}";
	private static final String BY_ORDER_ID = "/api/v1/payments/orders/{orderId}";
	private static final String ORDER_ID = "00000000-0000-0000-0000-000000000020";
	private static final UUID ORDER_UUID = UUID.fromString(ORDER_ID);
	private static final String PAYMENT_ATTEMPT_ID = "00000000-0000-0000-0000-000000000030";
	private static final UUID OPERATION_UID = UUID.fromString("00000000-0000-0000-0000-000000000040");
	private static final String PAYMENT_KEY = "example-payment-key";
	private static final String CONFIRM_BODY = "{\"payment_key\":\"" + PAYMENT_KEY + "\",\"order_id\":\"" + ORDER_ID
		+ "\",\"amount\":190000,\"payment_attempt_id\":\"" + PAYMENT_ATTEMPT_ID + "\"}";

	@Autowired
	private PaymentOperationCommandService paymentOperationCommandService;
	@Autowired
	private PaymentQueryService paymentQueryService;

	private static Arguments error(CoreException exception, ErrorType expected, String situation) {
		return Arguments.of(exception, expected, situation);
	}

	@Nested
	@DisplayName("결제 확인 요청")
	class ConfirmPaymentTest {

		static Stream<Arguments> invalidConfirmations() {
			return Stream.of(
				Arguments.of("결제 키 누락", CONFIRM_BODY.replace("\"payment_key\":\"" + PAYMENT_KEY + "\",", "")),
				Arguments.of("공백만 있는 결제 키", CONFIRM_BODY.replace(PAYMENT_KEY, " ")),
				Arguments.of("전각 공백만 있는 결제 키", CONFIRM_BODY.replace(PAYMENT_KEY, "\u3000")),
				Arguments.of("201자 결제 키", CONFIRM_BODY.replace(PAYMENT_KEY, "p".repeat(201))),
				Arguments.of("주문 ID 누락", CONFIRM_BODY.replace("\"order_id\":\"" + ORDER_ID + "\",", "")),
				Arguments.of("금액 누락", CONFIRM_BODY.replace("\"amount\":190000,", "")),
				Arguments.of("금액 0", CONFIRM_BODY.replace("190000", "0")),
				Arguments.of("음수 금액", CONFIRM_BODY.replace("190000", "-1")),
				Arguments.of("시도 ID 누락",
					CONFIRM_BODY.replace(",\"payment_attempt_id\":\"" + PAYMENT_ATTEMPT_ID + "\"", "")),
				Arguments.of("null 본문", "null"));
		}

		static Stream<Arguments> unreadableConfirmations() {
			return Stream.of(
				Arguments.of("소수 금액", CONFIRM_BODY.replace("190000", "190000.9"), "amount"),
				Arguments.of("지수 금액", CONFIRM_BODY.replace("190000", "1.9e5"), "amount"),
				Arguments.of("문자열 금액", CONFIRM_BODY.replace("190000", "\"190000\""), "amount"),
				Arguments.of("32비트 정수를 넘는 금액", CONFIRM_BODY.replace("190000", "2147483648"), "amount"),
				Arguments.of("숫자 결제 키", CONFIRM_BODY.replace("\"" + PAYMENT_KEY + "\"", "12345"), "payment_key"),
				Arguments.of("UUID가 아닌 시도 ID", CONFIRM_BODY.replace(PAYMENT_ATTEMPT_ID, "invalid"),
					"payment_attempt_id"),
				Arguments.of("Base64 시도 ID", CONFIRM_BODY.replace(PAYMENT_ATTEMPT_ID, "Ej5FZ+ibEtOkVkJmFBdAAA=="),
					"payment_attempt_id"),
				Arguments.of("UUID가 아닌 주문 ID", CONFIRM_BODY.replace(ORDER_ID, "not-a-uuid"), "order_id"),
				Arguments.of("짧은 표기의 주문 ID", CONFIRM_BODY.replace(ORDER_ID, "1-1-1-1-1"), "order_id"),
				Arguments.of("하이픈 없는 주문 ID", CONFIRM_BODY.replace(ORDER_ID, ORDER_ID.replace("-", "")), "order_id"),
				Arguments.of("공백만 있는 주문 ID", CONFIRM_BODY.replace(ORDER_ID, " "), "order_id"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				error(new CoreException(ErrorType.INVALID_INPUT_VALUE), ErrorType.INVALID_INPUT_VALUE,
					"금액이 본인 예약과 다름"),
				error(new CoreException(ErrorType.RESERVATION_NOT_FOUND), ErrorType.RESERVATION_NOT_FOUND,
					"주문 ID의 예약이 없거나 다른 회원(숙소 호스트 포함)의 예약"),
				error(new CoreException(ErrorType.RESERVATION_PAYMENT_ATTEMPT_INVALID),
					ErrorType.RESERVATION_PAYMENT_ATTEMPT_INVALID,
					"발급된 결제 시도 ID와 다름"),
				error(new CoreException(ErrorType.CANNOT_CONFIRM_EXPIRED_RESERVATION),
					ErrorType.CANNOT_CONFIRM_EXPIRED_RESERVATION,
					"기존 작업이 없고 보유 기한이 지났거나 결제 대기 상태가 아님"),
				error(new CoreException(ErrorType.PAYMENT_OPERATION_CONFLICT), ErrorType.PAYMENT_OPERATION_CONFLICT,
					"같은 예약에 다른 결제 키로 이미 접수된 작업이 있음"));
		}

		@Test
		@DisplayName("결제창의 결과를 서비스에 넘기고 202와 작업 ID, 상대 경로의 상태 조회 URL을 응답한다")
		void confirmsPayment() throws Exception {
			given(paymentOperationCommandService.requestConfirmation(
				new PaymentConfirmation(PAYMENT_KEY, ORDER_UUID, 190000, UUID.fromString(PAYMENT_ATTEMPT_ID)),
				MEMBER_ID))
				.willReturn(new PaymentOperationReceipt(OPERATION_UID, PaymentOperationStatus.QUEUED, false));

			mockMvc.perform(post(CONFIRM).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(CONFIRM_BODY))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.operation_id").value(is(OPERATION_UID.toString())))
				.andExpect(jsonPath("$.data.status").value(is("PENDING")))
				.andExpect(jsonPath("$.data.status_url").value(is("/api/v1/payment-operations/" + OPERATION_UID)))
				.andDo(documentHandler(sessionCookie(),
					requestFields(
						fieldWithPath("payment_key").description(
							"결제창에서 받은 결제 키. 최대 200자, 누락되거나 공백만 있으면 불가(String.isBlank() 기준, 전각 공백 같은 유니코드 공백 포함)"),
						fieldWithPath("order_id").description(
							"결제 시도 발급 응답의 order_id(예약 UID). 8-4-4-4-12 꼴의 UUID 문자열(대소문자 무관), 아니면 400(C004), 그 UUID의 예약이 없거나 다른 회원(숙소 호스트 포함)의 예약이면 404(R001)"),
						fieldWithPath("amount").description(
							"결제 시도 발급 응답의 amount와 같은 금액. 1~2147483647의 JSON 정수(소수·지수·문자열은 400(C004)), 예약과 다르면 400(C001)"),
						fieldWithPath("payment_attempt_id")
							.description("결제 시도 발급 응답의 payment_attempt_id. 8-4-4-4-12 꼴의 UUID 문자열(대소문자 무관)")),
					successResponse(
						fieldWithPath("operation_id").description("승인 작업 UUID. 예약 UID와 별개"),
						fieldWithPath("status").description(
							"작업의 회원용 상태. 처음 접수는 PENDING, 재요청에는 이미 끝난 상태(SUCCEEDED 등)도 옴"),
						fieldWithPath("status_url").description("같은 API 서버에서 조회할 작업 상태 상대 URL"))));
		}

		@Test
		@DisplayName("같은 요청을 다시 보내면 기존 작업의 현재 상태를 그대로 응답한다")
		void returnsCurrentStateOfExistingOperation() throws Exception {
			given(paymentOperationCommandService.requestConfirmation(any(), anyLong()))
				.willReturn(new PaymentOperationReceipt(OPERATION_UID, PaymentOperationStatus.APPLIED, false));

			mockMvc.perform(post(CONFIRM).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(CONFIRM_BODY))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.data.status").value(is("SUCCEEDED")))
				.andExpect(jsonPath("$.data.status_url").value(is("/api/v1/payment-operations/" + OPERATION_UID)));
		}

		@Test
		@DisplayName("대문자로 쓴 주문 ID도 같은 UUID로 읽어 서비스에 넘긴다")
		void readsUppercaseOrderIdAsTheSameUuid() throws Exception {
			UUID orderId = UUID.fromString("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d");
			given(paymentOperationCommandService.requestConfirmation(
				new PaymentConfirmation(PAYMENT_KEY, orderId, 190000, UUID.fromString(PAYMENT_ATTEMPT_ID)), MEMBER_ID))
				.willReturn(new PaymentOperationReceipt(OPERATION_UID, PaymentOperationStatus.QUEUED, false));

			mockMvc.perform(post(CONFIRM).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(CONFIRM_BODY.replace(ORDER_ID, "0A1B2C3D-4E5F-4A6B-8C7D-9E0F1A2B3C4D")))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.data.operation_id").value(is(OPERATION_UID.toString())));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("unreadableConfirmations")
		@DisplayName("값을 그 형으로 읽지 못하면 소수점 아래를 버리는 식으로 바꿔 받지 않고 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String label, String body, String field) throws Exception {
			documentError(mockMvc.perform(post(CONFIRM).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)).andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE,
				"금액이 32비트를 넘거나 JSON 정수가 아님(소수·지수·문자열), 결제 키가 문자열이 아님, 주문 ID·시도 ID가 8-4-4-4-12 꼴 UUID가 아님, error.data에 그 필드");

			then(paymentOperationCommandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidConfirmations")
		@DisplayName("필수 값이 없거나 범위·형식이 맞지 않으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidConfirmation(String label, String body) throws Exception {
			documentError(mockMvc.perform(post(CONFIRM).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorType.INVALID_INPUT_VALUE,
				"필드 누락, 공백만 있는 결제 키(String.isBlank() 기준), 201자 이상 결제 키, 금액이 1 미만, 요청 본문이 JSON null");

			then(paymentOperationCommandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(paymentOperationCommandService).requestConfirmation(any(), anyLong());

			documentError(mockMvc.perform(post(CONFIRM).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(CONFIRM_BODY)), expected, situation);
		}
	}

	private static FieldDescriptor[] paymentFields() {
		return new FieldDescriptor[] {
			fieldWithPath("order_id").description("주문 ID. 예약 UID와 같음"),
			fieldWithPath("payment_key").description("결제사의 결제 키"),
			fieldWithPath("method").description("결제 수단 표시명(예: 카드, 간편결제)"),
			fieldWithPath("total_amount").description("최초 승인 금액(KRW, 원 단위)"),
			fieldWithPath("balance_amount").description("취소 반영 뒤 남은 금액. 전액 취소면 0"),
			fieldWithPath("status").description(
				"저장된 결제 상태. 새 승인은 DONE, 전액 취소는 CANCELED, 과거 데이터는 다른 상태일 수 있음. 결제 작업 상태와 다름"),
			fieldWithPath("requested_at").description("Airbob 결제 기록 생성 UTC 시각"),
			fieldWithPath("approved_at").description("결제사 승인 UTC 시각"),
			fieldWithPath("cancels").description("성공한 취소 이력. 원장 생성 시각 오름차순, 없으면 빈 배열, 진행 중·실패한 취소는 빠짐"),
			fieldWithPath("cancels[].cancel_amount").optional().type(JsonFieldType.NUMBER)
				.description("이 이력의 취소 금액. 과거 원장에 없으면 null"),
			fieldWithPath("cancels[].cancel_reason").optional().type(JsonFieldType.STRING)
				.description("취소 사유. 과거 원장에 없으면 null"),
			fieldWithPath("cancels[].canceled_at").optional().type(JsonFieldType.STRING)
				.description("결제사가 알려준 취소 UTC 시각. 과거 원장에 없으면 null")};
	}

	private static PaymentDetail canceledPayment(List<PaymentDetail.Cancellation> cancellations) {
		return new PaymentDetail(ORDER_ID, PAYMENT_KEY, PaymentMethod.CARD, 190000L, 0L, PaymentStatus.CANCELED,
			LocalDateTime.parse("2027-01-01T00:00:01.123456"), Instant.parse("2027-01-01T00:00:00Z"), cancellations);
	}

	static Stream<Arguments> lookupErrors() {
		return Stream.of(
			error(new CoreException(ErrorType.PAYMENT_NOT_FOUND), ErrorType.PAYMENT_NOT_FOUND,
				"결제 기록이 없음(결제 반영 전, 0원 예약 포함), 다른 회원(숙소 호스트 포함)의 결제"));
	}

	@Nested
	@DisplayName("결제 키로 결제 조회")
	class GetPaymentByPaymentKeyTest {

		@Test
		@DisplayName("본인 결제를 성공한 취소 이력과 함께 응답한다")
		void returnsPayment() throws Exception {
			given(paymentQueryService.getPaymentByPaymentKey(PAYMENT_KEY, MEMBER_ID)).willReturn(canceledPayment(
				List.of(new PaymentDetail.Cancellation(190000L, "여행 일정 변경", Instant.parse("2027-01-02T00:00:00Z")))));

			mockMvc.perform(get(BY_PAYMENT_KEY, PAYMENT_KEY).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.order_id").value(is(ORDER_ID)))
				.andExpect(jsonPath("$.data.method").value(is("카드")))
				.andExpect(jsonPath("$.data.total_amount").value(is(190000)))
				.andExpect(jsonPath("$.data.balance_amount").value(is(0)))
				.andExpect(jsonPath("$.data.status").value(is("CANCELED")))
				.andExpect(jsonPath("$.data.requested_at").value(is("2027-01-01T00:00:01.123456Z")))
				.andExpect(jsonPath("$.data.approved_at").value(is("2027-01-01T00:00:00Z")))
				.andExpect(jsonPath("$.data.cancels[0].cancel_amount").value(is(190000)))
				.andExpect(jsonPath("$.data.cancels[0].canceled_at").value(is("2027-01-02T00:00:00Z")))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("paymentKey").description("결제창에서 받은 결제 키")),
					successResponse(paymentFields())));
		}

		@Test
		@DisplayName("취소 이력이 없으면 빈 배열로 응답한다")
		void returnsEmptyCancels() throws Exception {
			given(paymentQueryService.getPaymentByPaymentKey(PAYMENT_KEY, MEMBER_ID)).willReturn(
				new PaymentDetail(ORDER_ID, PAYMENT_KEY, PaymentMethod.CARD, 190000L, 190000L, PaymentStatus.DONE,
					LocalDateTime.parse("2027-01-01T00:00:01"), Instant.parse("2027-01-01T00:00:00Z"), List.of()));

			mockMvc.perform(get(BY_PAYMENT_KEY, PAYMENT_KEY).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value(is("DONE")))
				.andExpect(jsonPath("$.data.balance_amount").value(is(190000)))
				.andExpect(jsonPath("$.data.cancels").isArray())
				.andExpect(jsonPath("$.data.cancels").isEmpty());
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.payment.PaymentControllerTest#lookupErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(paymentQueryService).getPaymentByPaymentKey(PAYMENT_KEY, MEMBER_ID);

			documentError(mockMvc.perform(get(BY_PAYMENT_KEY, PAYMENT_KEY).cookie(SESSION)), expected, situation);
		}
	}

	@Nested
	@DisplayName("주문 ID로 결제 조회")
	class GetPaymentByOrderIdTest {

		@Test
		@DisplayName("본인 결제를 성공한 취소 이력과 함께 응답한다")
		void returnsPayment() throws Exception {
			given(paymentQueryService.getPaymentByOrderId(ORDER_UUID, MEMBER_ID)).willReturn(canceledPayment(
				List.of(new PaymentDetail.Cancellation(190000L, "여행 일정 변경", Instant.parse("2027-01-02T00:00:00Z")))));

			mockMvc.perform(get(BY_ORDER_ID, ORDER_ID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.order_id").value(is(ORDER_ID)))
				.andExpect(jsonPath("$.data.payment_key").value(is(PAYMENT_KEY)))
				.andExpect(jsonPath("$.data.cancels[0].cancel_reason").value(is("여행 일정 변경")))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("orderId").description(
						"결제 시도 발급 응답의 order_id(예약 UID). UUID가 아니면 조회 없이 400(C004)")),
					successResponse(paymentFields())));
		}

		@Test
		@DisplayName("과거 원장의 빈 취소 금액·사유·시각은 null로 응답한다")
		void returnsNullsForHistoricalCancellation() throws Exception {
			given(paymentQueryService.getPaymentByOrderId(ORDER_UUID, MEMBER_ID))
				.willReturn(canceledPayment(List.of(new PaymentDetail.Cancellation(null, null, null))));

			mockMvc.perform(get(BY_ORDER_ID, ORDER_ID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.cancels[0].cancel_amount").value(nullValue()))
				.andExpect(jsonPath("$.data.cancels[0].cancel_reason").value(nullValue()))
				.andExpect(jsonPath("$.data.cancels[0].canceled_at").value(nullValue()));
		}

		@Test
		@DisplayName("UUID가 아닌 주문 ID는 조회하지 않고 400(C004)과 orderId 항목으로 응답한다")
		void rejectsOrderIdThatIsNotUuid() throws Exception {
			documentError(mockMvc.perform(get(BY_ORDER_ID, "not-a-uuid").cookie(SESSION))
				.andExpect(jsonPath("$.error.data[0].field").value(is("orderId")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("UUID 형식이어야 합니다."))),
				ErrorType.INVALID_TYPE_VALUE, "orderId가 UUID 형식이 아님");

			then(paymentQueryService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("대문자로 쓴 주문 ID도 같은 UUID 값으로 조회한다")
		void readsUppercaseOrderIdAsTheSameUuid() throws Exception {
			UUID orderId = UUID.fromString("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d");
			given(paymentQueryService.getPaymentByOrderId(orderId, MEMBER_ID)).willReturn(canceledPayment(List.of()));

			mockMvc.perform(get(BY_ORDER_ID, "0A1B2C3D-4E5F-4A6B-8C7D-9E0F1A2B3C4D").cookie(SESSION))
				.andExpect(status().isOk());

			then(paymentQueryService).should().getPaymentByOrderId(orderId, MEMBER_ID);
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.payment.PaymentControllerTest#lookupErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(paymentQueryService).getPaymentByOrderId(ORDER_UUID, MEMBER_ID);

			documentError(mockMvc.perform(get(BY_ORDER_ID, ORDER_ID).cookie(SESSION)), expected, situation);
		}
	}
}
