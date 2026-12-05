package kr.kro.airbob.core.api.controller.v1.reservation;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.headers.HeaderDocumentation.headerWithName;
import static org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders;
import static org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.PathParametersSnippet;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.api.controller.v1.reservation.request.ReservationRequest;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationNotFoundException;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.coupon.CouponAlreadyUsedException;
import kr.kro.airbob.core.domain.coupon.CouponNotApplicableException;
import kr.kro.airbob.core.domain.coupon.MemberCouponNotFoundException;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberNotFoundException;
import kr.kro.airbob.core.domain.payment.PaymentAccessDeniedException;
import kr.kro.airbob.core.domain.payment.PaymentCancellation;
import kr.kro.airbob.core.domain.payment.PaymentCancellationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentNotFoundException;
import kr.kro.airbob.core.domain.payment.PaymentOperationConflictException;
import kr.kro.airbob.core.domain.payment.PaymentOperationReceipt;
import kr.kro.airbob.core.domain.payment.PaymentOperationStatus;
import kr.kro.airbob.core.domain.reservation.InvalidReservationDateException;
import kr.kro.airbob.core.domain.reservation.InvalidReservationLocalTimeException;
import kr.kro.airbob.core.domain.reservation.InvalidReservationStatusException;
import kr.kro.airbob.core.domain.reservation.NewReservationQuote;
import kr.kro.airbob.core.domain.reservation.Reservation;
import kr.kro.airbob.core.domain.reservation.ReservationCancellationDeadlinePassedException;
import kr.kro.airbob.core.domain.reservation.ReservationCheckInClosedException;
import kr.kro.airbob.core.domain.reservation.ReservationCheckout;
import kr.kro.airbob.core.domain.reservation.ReservationCheckoutIdempotencyConflictException;
import kr.kro.airbob.core.domain.reservation.ReservationCheckoutService;
import kr.kro.airbob.core.domain.reservation.ReservationConflictException;
import kr.kro.airbob.core.domain.reservation.ReservationHoldCommandService;
import kr.kro.airbob.core.domain.reservation.ReservationHoldRelease;
import kr.kro.airbob.core.domain.reservation.ReservationHoldReleaseNotAllowedException;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryBusyException;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryNotReadyException;
import kr.kro.airbob.core.domain.reservation.ReservationNotFoundException;
import kr.kro.airbob.core.domain.reservation.ReservationOccupancyExceededException;
import kr.kro.airbob.core.domain.reservation.ReservationOutsideBookingWindowException;
import kr.kro.airbob.core.domain.reservation.ReservationPaymentAttempt;
import kr.kro.airbob.core.domain.reservation.ReservationPaymentAttemptNotAllowedException;
import kr.kro.airbob.core.domain.reservation.ReservationPaymentAttemptTooLateException;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteAlreadyCheckedOutException;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteDetail;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteNotFoundException;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteService;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteStaleException;
import kr.kro.airbob.core.domain.reservation.ReservationReady;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.error.InvalidInputException;

@DisplayName("예약 명령 API")
class ReservationCommandControllerTest extends ControllerDocsTest {

	private static final String QUOTES = "/api/v1/reservation-quotes";
	private static final String RESERVATIONS = "/api/v1/reservations";
	private static final String RESERVATION = RESERVATIONS + "/{reservationUid}";
	private static final String HOLD = RESERVATION + "/hold";
	private static final String PAYMENT_ATTEMPTS = RESERVATION + "/payment-attempts";
	private static final String QUOTE_UID = "00000000-0000-0000-0000-000000000010";
	private static final String RESERVATION_UID = "00000000-0000-0000-0000-000000000020";
	private static final String IDEMPOTENCY_KEY = "checkout-00000001";
	private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
	private static final LocalDate CHECK_IN = LocalDate.parse("2027-01-10");
	private static final LocalDate CHECK_OUT = LocalDate.parse("2027-01-12");
	private static final String CHECKOUT_BODY = "{\"quote_uid\":\"" + QUOTE_UID + "\"}";

	@Autowired
	private ReservationQuoteService reservationQuoteService;
	@Autowired
	private ReservationCheckoutService reservationCheckoutService;
	@Autowired
	private ReservationHoldCommandService reservationHoldCommandService;
	@Autowired
	private PaymentCancellationCommandService paymentCancellationCommandService;

	private static PathParametersSnippet reservationUidParameter(String notFound) {
		return pathParameters(
			parameterWithName("reservationUid").description("예약 생성 응답의 reservation_uid. " + notFound));
	}

	private static Arguments error(BaseException exception, ErrorType expected, String situation) {
		return Arguments.of(exception, expected, situation);
	}

	private static Stream<Arguments> stayAndCouponErrors() {
		return Stream.of(
			error(new MemberNotFoundException(), ErrorType.MEMBER_NOT_FOUND, "세션 회원이 없거나 활성 상태가 아님"),
			error(new AccommodationNotFoundException(), ErrorType.ACCOMMODATION_NOT_FOUND, "숙소가 없거나 게시 상태가 아님"),
			error(new InvalidReservationDateException(), ErrorType.INVALID_RESERVATION_DATE, "체크아웃일이 체크인일보다 뒤가 아님"),
			error(new ReservationOutsideBookingWindowException(), ErrorType.RESERVATION_OUTSIDE_BOOKING_WINDOW,
				"숙소 현지 오늘부터 3개월의 예약 가능 기간 밖(마지막 경계 날짜는 체크아웃일로만 가능)"),
			error(new InvalidReservationLocalTimeException(), ErrorType.RESERVATION_LOCAL_TIME_INVALID,
				"체크인·체크아웃 날짜와 숙소 시각을 숙소 시간대의 실제 시각으로 바꿀 수 없음"),
			error(new ReservationOccupancyExceededException(), ErrorType.RESERVATION_OCCUPANCY_EXCEEDED,
				"인원이 숙소의 최대 수용 인원을 넘음"),
			error(new ReservationCheckInClosedException(), ErrorType.RESERVATION_CHECK_IN_CLOSED,
				"당일 예약인데 숙소 체크인 시각이 지남"),
			error(new ReservationConflictException(), ErrorType.RESERVATION_CONFLICT,
				"날짜가 다른 예약에 점유되었거나 만료 전 임시 확보 중. 날짜를 다시 선택"),
			error(new ReservationInventoryNotReadyException(), ErrorType.RESERVATION_INVENTORY_NOT_READY,
				"날짜 재고를 준비하는 중. 잠시 뒤 다시 시도"),
			error(new MemberCouponNotFoundException(), ErrorType.MEMBER_COUPON_NOT_FOUND,
				"적용할 쿠폰(견적 요청의 coupon_id)을 보유하지 않음"),
			error(new CouponAlreadyUsedException(), ErrorType.COUPON_ALREADY_USED, "이미 사용한 쿠폰"),
			error(new CouponNotApplicableException(), ErrorType.COUPON_NOT_APPLICABLE,
				"쿠폰을 지금 적용할 수 없음(사용 기간 밖, 비활성, 최소 금액 미달, 할인액 0)"));
	}

	@Nested
	@DisplayName("예약 견적 생성")
	class CreateQuoteTest {

		static Stream<Arguments> invalidQuotes() {
			return Stream.of(
				Arguments.of("빈 본문", "{}"),
				Arguments.of("0인 숙소 ID",
					"{\"accommodation_id\":0,\"check_in_date\":\"2027-01-10\",\"check_out_date\":\"2027-01-12\",\"guest_count\":2}"),
				Arguments.of("0명",
					"{\"accommodation_id\":101,\"check_in_date\":\"2027-01-10\",\"check_out_date\":\"2027-01-12\",\"guest_count\":0}"),
				Arguments.of("0인 쿠폰 ID",
					"{\"accommodation_id\":101,\"check_in_date\":\"2027-01-10\",\"check_out_date\":\"2027-01-12\",\"guest_count\":2,\"coupon_id\":0}"),
				Arguments.of("체크인일 누락",
					"{\"accommodation_id\":101,\"check_out_date\":\"2027-01-12\",\"guest_count\":2}"),
				Arguments.of("없는 날짜",
					"{\"accommodation_id\":101,\"check_in_date\":\"2027-02-30\",\"check_out_date\":\"2027-03-02\",\"guest_count\":2}"),
				Arguments.of("숫자가 아닌 숙소 ID",
					"{\"accommodation_id\":\"abc\",\"check_in_date\":\"2027-01-10\",\"check_out_date\":\"2027-01-12\",\"guest_count\":2}"),
				Arguments.of("null 본문", "null"));
		}

		static Stream<Arguments> serviceErrors() {
			return stayAndCouponErrors();
		}

		@Test
		@DisplayName("재고를 잡지 않는 견적을 만들고 201과 견적을 Location 헤더 없이 응답한다")
		void createsQuote() throws Exception {
			given(reservationQuoteService.createQuote(new NewReservationQuote(101L, CHECK_IN, CHECK_OUT, 2, 102L),
				MEMBER_ID))
				.willReturn(
					new ReservationQuoteDetail(UUID.fromString(QUOTE_UID), 101L, "서울 하우스", CHECK_IN, CHECK_OUT, 2,
						100000L, 2L, 200000L, 10000L, 190000L, "KRW", true, NOW));

			mockMvc.perform(post(QUOTES).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(
				"""
					{"accommodation_id":101,"check_in_date":"2027-01-10","check_out_date":"2027-01-12","guest_count":2,"coupon_id":102}"""))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.quote_uid").value(is(QUOTE_UID)))
				.andExpect(jsonPath("$.data.nightly_price").value(is(100000)))
				.andExpect(jsonPath("$.data.nights").value(is(2)))
				.andExpect(jsonPath("$.data.subtotal").value(is(200000)))
				.andExpect(jsonPath("$.data.discount_amount").value(is(10000)))
				.andExpect(jsonPath("$.data.amount").value(is(190000)))
				.andExpect(jsonPath("$.data.payment_required").value(is(true)))
				.andExpect(jsonPath("$.data.inventory_held").value(is(false)))
				.andExpect(jsonPath("$.data.server_time").value(is("2027-01-01T00:00:00Z")))
				.andExpect(jsonPath("$.data.quote_expires_at").doesNotExist())
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(),
					requestFields(
						fieldWithPath("accommodation_id").description("게시된 숙소 ID. 1 이상"),
						fieldWithPath("check_in_date").description("숙소 현지 체크인 날짜(YYYY-MM-DD)"),
						fieldWithPath("check_out_date").description("숙소 현지 체크아웃 날짜. 체크인일보다 뒤, 이 날짜의 밤은 숙박하지 않음"),
						fieldWithPath("guest_count")
							.description("예약 인원. 1 이상, 숙소의 최대 수용 인원 이하. 지금은 소수를 보내면 소수점 아래를 버림"),
						fieldWithPath("coupon_id").optional().type(JsonFieldType.NUMBER)
							.description("보유 쿠폰의 캠페인 ID(내 쿠폰 목록의 coupon_id). 1 이상, 쓰지 않으면 생략·null")),
					successResponse(
						fieldWithPath("quote_uid").description("견적 UID. 체크아웃 요청에 보냄"),
						fieldWithPath("accommodation_id").description("숙소 ID"),
						fieldWithPath("order_name").description("견적 시점의 숙소 이름"),
						fieldWithPath("check_in").description("숙소 현지 체크인 날짜"),
						fieldWithPath("check_out").description("숙소 현지 체크아웃 날짜. 이 날짜의 밤은 제외"),
						fieldWithPath("guest_count").description("예약 인원"),
						fieldWithPath("nightly_price").description("견적 시점의 1박 요금"),
						fieldWithPath("nights").description("숙박 일수"),
						fieldWithPath("subtotal").description("할인 전 총 숙박 요금"),
						fieldWithPath("discount_amount").description("적용한 할인액"),
						fieldWithPath("amount").description("할인 후 결제 금액. 서버 값을 그대로 사용"),
						fieldWithPath("currency").description("요금 통화"),
						fieldWithPath("payment_required").description("금액이 0보다 큰지 여부. false이면 결제 시도 발급과 결제 확인을 건너뜀"),
						fieldWithPath("inventory_held").description("재고 확보 여부. 견적은 재고를 확보하지 않으므로 항상 false"),
						fieldWithPath("server_time").description("서버의 현재 UTC 시각"))));

			then(reservationCheckoutService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "[{index}] {0}")
		@ValueSource(strings = {"", ",\"coupon_id\":null"})
		@DisplayName("쿠폰을 생략하거나 null로 보내면 쿠폰 없이 넘긴다")
		void passesOmittedCouponAsNull(String coupon) throws Exception {
			given(reservationQuoteService.createQuote(new NewReservationQuote(101L, CHECK_IN, CHECK_OUT, 2, null),
				MEMBER_ID))
				.willReturn(
					new ReservationQuoteDetail(UUID.fromString(QUOTE_UID), 101L, "서울 하우스", CHECK_IN, CHECK_OUT, 2,
						100000L, 2L, 200000L, 0L, 200000L, "KRW", true, NOW));

			mockMvc.perform(post(QUOTES).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(
				"{\"accommodation_id\":101,\"check_in_date\":\"2027-01-10\",\"check_out_date\":\"2027-01-12\",\"guest_count\":2"
					+ coupon + "}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.discount_amount").value(is(0)));
		}

		@Test
		@DisplayName("소수 인원은 소수점 아래를 버려 넘긴다")
		void truncatesFractionalGuestCount() throws Exception {
			given(reservationQuoteService.createQuote(new NewReservationQuote(101L, CHECK_IN, CHECK_OUT, 2, null),
				MEMBER_ID))
				.willReturn(
					new ReservationQuoteDetail(UUID.fromString(QUOTE_UID), 101L, "서울 하우스", CHECK_IN, CHECK_OUT, 2,
						100000L, 2L, 200000L, 0L, 200000L, "KRW", true, NOW));

			mockMvc.perform(post(QUOTES).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(
				"{\"accommodation_id\":101,\"check_in_date\":\"2027-01-10\",\"check_out_date\":\"2027-01-12\",\"guest_count\":2.9}"))
				.andExpect(status().isCreated());

			then(reservationQuoteService).should()
				.createQuote(new NewReservationQuote(101L, CHECK_IN, CHECK_OUT, 2, null), MEMBER_ID);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidQuotes")
		@DisplayName("필수 값이 없거나 1 미만이거나 해석할 수 없으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidQuote(String label, String body) throws Exception {
			documentError(mockMvc.perform(post(QUOTES).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorType.INVALID_INPUT_VALUE,
				"숙소 ID·날짜·인원 누락, 숙소 ID·인원·쿠폰 ID가 1 미만, 없는 날짜, 숫자·날짜 해석 실패, 요청 본문이 JSON null");

			then(reservationQuoteService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(BaseException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(reservationQuoteService).createQuote(any(), anyLong());

			documentError(mockMvc.perform(post(QUOTES).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(
				"{\"accommodation_id\":101,\"check_in_date\":\"2027-01-10\",\"check_out_date\":\"2027-01-12\",\"guest_count\":2}")),
				expected, situation);
		}
	}

	@Nested
	@DisplayName("견적으로 예약 생성")
	class CheckoutTest {

		static Stream<Arguments> invalidCheckouts() {
			return Stream.of(
				Arguments.of("견적 UID 누락", "{}"),
				Arguments.of("UUID가 아닌 견적 UID", "{\"quote_uid\":\"not-a-uuid\"}"),
				Arguments.of("256자 요청 사항",
					"{\"quote_uid\":\"" + QUOTE_UID + "\",\"request_message\":\"" + "가".repeat(256) + "\"}"),
				Arguments.of("옛 직접 생성 본문",
					"{\"accommodation_id\":101,\"check_in_date\":\"2027-01-10\",\"check_out_date\":\"2027-01-12\",\"guest_count\":2}"),
				Arguments.of("null 본문", "null"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.concat(Stream.of(
				error(new InvalidInputException("Idempotency-Key 형식이 유효하지 않습니다."), ErrorType.INVALID_INPUT_VALUE,
					"Idempotency-Key가 8~128자의 영문자·숫자·.·_·:·- 조합이 아님"),
				error(new ReservationQuoteNotFoundException(), ErrorType.RESERVATION_QUOTE_NOT_FOUND,
					"견적이 없거나 다른 회원의 것, 보관 기간이 지나 삭제됨. 새 견적이 필요"),
				error(new ReservationQuoteStaleException(), ErrorType.RESERVATION_QUOTE_STALE,
					"견적 뒤 가격·할인이 바뀜. 새 견적이 필요"),
				error(new ReservationQuoteAlreadyCheckedOutException(), ErrorType.RESERVATION_QUOTE_ALREADY_CHECKED_OUT,
					"다른 키의 요청에 이미 쓴 견적. 기존 예약 상태를 확인"),
				error(new ReservationCheckoutIdempotencyConflictException(),
					ErrorType.RESERVATION_CHECKOUT_IDEMPOTENCY_CONFLICT,
					"같은 키로 다른 요청(견적 UID·요청 사항)을 보냄")),
				stayAndCouponErrors());
		}

		private ReservationReady ready(Instant holdExpiresAt) {
			return new ReservationReady(UUID.fromString(RESERVATION_UID), "서울 하우스", CHECK_IN, CHECK_OUT, 2, 200000L,
				10000L,
				190000L, "KRW", ReservationStatus.PAYMENT_PENDING, true, true, holdExpiresAt, NOW,
				"docs@example.invalid", "여행자");
		}

		@Test
		@DisplayName("견적 UID와 요청 사항, 멱등 키로 예약을 만들고 결제 대기 예약을 키 없이 응답한다")
		void checksOut() throws Exception {
			given(reservationCheckoutService.checkout(
				new ReservationCheckout(UUID.fromString(QUOTE_UID), "늦은 체크인 예정입니다."),
				MEMBER_ID, IDEMPOTENCY_KEY)).willReturn(ready(Instant.parse("2027-01-01T00:15:00Z")));

			mockMvc.perform(post(RESERVATIONS).cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"quote_uid\":\"" + QUOTE_UID + "\",\"request_message\":\"늦은 체크인 예정입니다.\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.reservation_uid").value(is(RESERVATION_UID)))
				.andExpect(jsonPath("$.data.status").value(is("PAYMENT_PENDING")))
				.andExpect(jsonPath("$.data.payment_allowed").value(is(true)))
				.andExpect(jsonPath("$.data.hold_expires_at").value(is("2027-01-01T00:15:00Z")))
				.andExpect(jsonPath("$.data.customer_email").value(is("docs@example.invalid")))
				.andExpect(content().string(not(containsString(IDEMPOTENCY_KEY))))
				.andDo(documentHandler(sessionCookie(),
					requestHeaders(headerWithName("Idempotency-Key").description(
						"회원별 요청 식별자. 8~128자의 영문자·숫자·.·_·:·- 조합, 같은 요청을 다시 보낼 때는 같은 키와 같은 본문을 보냄")),
					requestFields(
						fieldWithPath("quote_uid").description("견적 생성 응답의 quote_uid"),
						fieldWithPath("request_message").optional().type(JsonFieldType.STRING)
							.description("호스트에게 전할 요청 사항. 최대 255자, 생략과 null은 같고 빈 문자열·앞뒤 공백은 그대로 멱등 비교에 포함")),
					successResponse(
						fieldWithPath("reservation_uid").description("예약 UID. 보유 해제·결제 시도·취소 경로와 결제 주문 ID에 사용"),
						fieldWithPath("order_name").description("숙소 이름. 재요청이면 현재 숙소 이름"),
						fieldWithPath("check_in").description("숙소 현지 체크인 날짜"),
						fieldWithPath("check_out").description("숙소 현지 체크아웃 날짜. 이 날짜의 밤은 제외"),
						fieldWithPath("guest_count").description("예약 인원"),
						fieldWithPath("subtotal").description("할인 전 총 숙박 요금"),
						fieldWithPath("discount_amount").description("적용한 할인액"),
						fieldWithPath("amount").description("할인 후 결제 금액"),
						fieldWithPath("currency").description("요금 통화"),
						fieldWithPath("status")
							.description("조회 시점의 상태. 유료는 PAYMENT_PENDING, 0원은 CONFIRMED, 만료된 결제 대기는 정리 전에도 EXPIRED"),
						fieldWithPath("payment_required").description("금액이 0보다 큰지 여부. false이면 결제 단계를 건너뜀"),
						fieldWithPath("payment_allowed").description("유료 결제 대기이며 보유 만료 전인지 여부. 결제 시도의 최소 잔여 시간은 따로 확인"),
						fieldWithPath("hold_expires_at").optional().type(JsonFieldType.STRING)
							.description("결제 대기의 UTC 보유 기한. 기본 15분, 정리 전에는 지난 시각일 수 있고 다른 상태에서는 null"),
						fieldWithPath("server_time").description("서버의 현재 UTC 시각. 남은 시간 판단 기준"),
						fieldWithPath("customer_email").optional().type(JsonFieldType.STRING)
							.description("게스트의 현재 이메일. 과거 데이터는 null"),
						fieldWithPath("customer_name").optional().type(JsonFieldType.STRING)
							.description("게스트의 현재 닉네임. 과거 데이터는 null"))));

			then(reservationQuoteService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("보유 기한이 지난 결제 대기 예약은 정리 전에도 만료 상태와 결제 불가, 지난 보유 기한으로 응답한다")
		void returnsExpiredHoldBeforeCleanup() throws Exception {
			given(reservationCheckoutService.checkout(any(), anyLong(), anyString()))
				.willReturn(ReservationReady.of(pendingReservation(NOW.minusSeconds(1)), NOW));

			mockMvc.perform(post(RESERVATIONS).cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_BODY))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value(is("EXPIRED")))
				.andExpect(jsonPath("$.data.payment_allowed").value(is(false)))
				.andExpect(jsonPath("$.data.hold_expires_at").value(is("2026-12-31T23:59:59Z")));
		}

		@Test
		@DisplayName("체크아웃 본문은 견적 UID와 요청 사항만 받는다")
		void acceptsOnlyQuoteUidAndRequestMessage() {
			assertThat(Arrays.stream(ReservationRequest.Checkout.class.getRecordComponents())
				.map(component -> component.getName()))
				.containsExactly("quoteUid", "requestMessage");
		}

		private Reservation pendingReservation(Instant expiresAt) {
			Member guest = Member.builder().id(MEMBER_ID).email("docs@example.invalid").nickname("여행자").build();
			Accommodation accommodation = Accommodation.builder().id(101L).name("서울 하우스").member(guest)
				.status(AccommodationStatus.PUBLISHED).checkInTime(LocalTime.of(15, 0))
				.checkOutTime(LocalTime.of(11, 0))
				.build();
			return Reservation.builder().reservationUid(UUID.fromString(RESERVATION_UID)).reservationCode("AB12CD")
				.guest(guest).accommodation(accommodation).checkInDate(CHECK_IN).checkOutDate(CHECK_OUT)
				.checkInAt(Instant.parse("2027-01-10T06:00:00Z")).checkOutAt(Instant.parse("2027-01-12T02:00:00Z"))
				.timeZoneId("Asia/Seoul").guestCount(2).totalPrice(190000L).discountAmount(10000L).currency("KRW")
				.status(ReservationStatus.PAYMENT_PENDING).expiresAt(expiresAt).build();
		}

		@Test
		@DisplayName("0원 예약은 확정 상태로 결제 없이 응답하고 보유 기한과 과거 데이터의 고객 정보는 null로 응답한다")
		void returnsConfirmedZeroPriceReservation() throws Exception {
			given(reservationCheckoutService.checkout(any(), anyLong(), anyString()))
				.willReturn(
					new ReservationReady(UUID.fromString(RESERVATION_UID), "서울 하우스", CHECK_IN, CHECK_OUT, 2, 10000L,
						10000L, 0L, "KRW", ReservationStatus.CONFIRMED, false, false, null, NOW, null, null));

			mockMvc.perform(post(RESERVATIONS).cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_BODY))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value(is("CONFIRMED")))
				.andExpect(jsonPath("$.data.amount").value(is(0)))
				.andExpect(jsonPath("$.data.payment_required").value(is(false)))
				.andExpect(jsonPath("$.data.payment_allowed").value(is(false)))
				.andExpect(jsonPath("$.data.hold_expires_at").value(nullValue()))
				.andExpect(jsonPath("$.data.customer_email").value(nullValue()))
				.andExpect(jsonPath("$.data.customer_name").value(nullValue()));
		}

		@ParameterizedTest(name = "[{index}] {0}")
		@ValueSource(strings = {"", " ", "  늦은 체크인 "})
		@DisplayName("요청 사항의 빈 문자열과 앞뒤 공백은 그대로 넘긴다")
		void preservesBlankAndPaddedMessage(String message) throws Exception {
			given(reservationCheckoutService.checkout(any(), anyLong(), anyString())).willReturn(ready(null));

			mockMvc.perform(post(RESERVATIONS).cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"quote_uid\":\"" + QUOTE_UID + "\",\"request_message\":\"" + message + "\"}"))
				.andExpect(status().isOk());

			then(reservationCheckoutService).should()
				.checkout(new ReservationCheckout(UUID.fromString(QUOTE_UID), message), MEMBER_ID, IDEMPOTENCY_KEY);
		}

		@ParameterizedTest(name = "[{index}] {0}")
		@ValueSource(strings = {"", ",\"request_message\":null"})
		@DisplayName("요청 사항을 생략하거나 null로 보내면 null로 넘긴다")
		void passesOmittedMessageAsNull(String message) throws Exception {
			given(reservationCheckoutService.checkout(any(), anyLong(), anyString())).willReturn(ready(null));

			mockMvc.perform(post(RESERVATIONS).cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"quote_uid\":\"" + QUOTE_UID + "\"" + message + "}"))
				.andExpect(status().isOk());

			then(reservationCheckoutService).should()
				.checkout(new ReservationCheckout(UUID.fromString(QUOTE_UID), null), MEMBER_ID, IDEMPOTENCY_KEY);
		}

		@Test
		@DisplayName("Idempotency-Key 헤더가 없으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsMissingIdempotencyKey() throws Exception {
			documentError(mockMvc.perform(post(RESERVATIONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(CHECKOUT_BODY)), ErrorType.INVALID_INPUT_VALUE, "Idempotency-Key 헤더가 없음");

			then(reservationCheckoutService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidCheckouts")
		@DisplayName("견적 UID가 없거나 해석할 수 없거나 요청 사항이 길면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidCheckout(String label, String body) throws Exception {
			documentError(mockMvc.perform(post(RESERVATIONS).cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.contentType(MediaType.APPLICATION_JSON).content(body)), ErrorType.INVALID_INPUT_VALUE,
				"견적 UID 누락·UUID 아님(옛 직접 생성 본문 포함), 요청 사항 255자 초과, 요청 본문이 JSON null");

			then(reservationCheckoutService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 Retry-After 없이 상태와 코드로 응답한다")
		void writesServiceErrors(BaseException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(reservationCheckoutService).checkout(any(), anyLong(), anyString());

			documentError(mockMvc.perform(post(RESERVATIONS).cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_BODY))
				.andExpect(header().doesNotExist("Retry-After")), expected, situation);
		}

		@Test
		@DisplayName("재고 잠금 경합은 Retry-After: 1과 함께 503(R025)으로 응답하고 운영 프런트엔드 origin에 CORS를 허용한다")
		void answersInventoryContentionWithRetryAfter() throws Exception {
			willThrow(new ReservationInventoryBusyException(new IllegalStateException("documentation contention")))
				.given(reservationCheckoutService).checkout(any(), anyLong(), anyString());

			documentError(mockMvc.perform(post(RESERVATIONS).cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.header("Origin", "https://www.airbob.cloud")
				.contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_BODY))
				.andExpect(header().string("Retry-After", "1"))
				.andExpect(header().string("Access-Control-Allow-Origin", "https://www.airbob.cloud"))
				.andExpect(header().string("Access-Control-Allow-Credentials", "true")),
				ErrorType.RESERVATION_INVENTORY_BUSY,
				"숙소나 날짜 재고 잠금 경합. Retry-After: 1 뒤 같은 키와 같은 요청으로 재시도");
		}
	}

	@Nested
	@DisplayName("예약 보유 해제")
	class ReleaseHoldTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				error(new ReservationNotFoundException(), ErrorType.RESERVATION_NOT_FOUND,
					"예약 UID를 해석할 수 없거나 예약이 없거나 다른 회원의 것"),
				error(new ReservationHoldReleaseNotAllowedException(), ErrorType.RESERVATION_HOLD_RELEASE_NOT_ALLOWED,
					"결제 처리 중·확정·취소 등 결제 대기가 아닌 상태. 결제된 예약은 취소 API를 사용"));
		}

		@Test
		@DisplayName("본문 없이 결제 대기 보유를 풀고 결과를 캐시하지 않도록 응답한다")
		void releasesHold() throws Exception {
			given(reservationHoldCommandService.releaseHold(RESERVATION_UID, MEMBER_ID))
				.willReturn(
					new ReservationHoldRelease(UUID.fromString(RESERVATION_UID), ReservationStatus.EXPIRED, true, NOW));

			mockMvc.perform(delete(HOLD, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.reservation_uid").value(is(RESERVATION_UID)))
				.andExpect(jsonPath("$.data.status").value(is("EXPIRED")))
				.andExpect(jsonPath("$.data.released_now").value(is(true)))
				.andExpect(jsonPath("$.data.server_time").value(is("2027-01-01T00:00:00Z")))
				.andDo(documentHandler(sessionCookie(), reservationUidParameter("해석할 수 없어도 404(R001)"),
					responseHeaders(headerWithName("Cache-Control").description("no-store. 응답을 캐시하지 않음")),
					successResponse(
						fieldWithPath("reservation_uid").description("예약 UID"),
						fieldWithPath("status").description("해제 뒤 상태. 성공 응답은 EXPIRED"),
						fieldWithPath("released_now")
							.description("이번 요청이 결제 대기를 EXPIRED로 바꿨는지 여부. 이미 EXPIRED였으면 false"),
						fieldWithPath("server_time").description("서버의 현재 UTC 시각"))));
		}

		@Test
		@DisplayName("이미 만료된 예약은 해제하지 않고 released_now를 false로 응답한다")
		void reportsAlreadyExpiredHold() throws Exception {
			given(reservationHoldCommandService.releaseHold(RESERVATION_UID, MEMBER_ID))
				.willReturn(new ReservationHoldRelease(UUID.fromString(RESERVATION_UID), ReservationStatus.EXPIRED,
					false, NOW));

			mockMvc.perform(delete(HOLD, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.released_now").value(is(false)));
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(BaseException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(reservationHoldCommandService).releaseHold(RESERVATION_UID, MEMBER_ID);

			documentError(mockMvc.perform(delete(HOLD, RESERVATION_UID).cookie(SESSION)), expected, situation);
		}
	}

	@Nested
	@DisplayName("결제 시도 토큰 발급")
	class BeginPaymentAttemptTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				error(new ReservationNotFoundException(), ErrorType.RESERVATION_NOT_FOUND,
					"예약 UID를 해석할 수 없거나 예약이 없거나 다른 회원의 것"),
				error(new ReservationPaymentAttemptTooLateException(), ErrorType.RESERVATION_PAYMENT_ATTEMPT_TOO_LATE,
					"최초 발급에 필요한 보유 시간(기본 90초)이 남지 않았거나 보유가 만료됨"),
				error(new ReservationPaymentAttemptNotAllowedException(),
					ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED,
					"0원 예약, 이미 쓴 시도, 결제 대기가 아닌 상태"));
		}

		@Test
		@DisplayName("결제창에 필요한 시도 ID와 주문·금액을 캐시하지 않도록 응답한다")
		void beginsPaymentAttempt() throws Exception {
			given(reservationHoldCommandService.beginPaymentAttempt(RESERVATION_UID, MEMBER_ID))
				.willReturn(new ReservationPaymentAttempt(UUID.fromString("00000000-0000-0000-0000-000000000030"),
					UUID.fromString(RESERVATION_UID), 190000L, "KRW", Instant.parse("2027-01-01T00:15:00Z"), 900, NOW));

			mockMvc.perform(post(PAYMENT_ATTEMPTS, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.payment_attempt_id").value(is("00000000-0000-0000-0000-000000000030")))
				.andExpect(jsonPath("$.data.order_id").value(is(RESERVATION_UID)))
				.andExpect(jsonPath("$.data.amount").value(is(190000)))
				.andExpect(jsonPath("$.data.currency").value(is("KRW")))
				.andExpect(jsonPath("$.data.hold_expires_at").value(is("2027-01-01T00:15:00Z")))
				.andExpect(jsonPath("$.data.remaining_seconds").value(is(900)))
				.andExpect(jsonPath("$.data.server_time").value(is("2027-01-01T00:00:00Z")))
				.andExpect(jsonPath("$.data.payment_attempt_started_at").doesNotExist())
				.andDo(documentHandler(sessionCookie(), reservationUidParameter("해석할 수 없어도 404(R001)"),
					responseHeaders(headerWithName("Cache-Control").description("no-store. 응답을 캐시하지 않음")),
					successResponse(
						fieldWithPath("payment_attempt_id").description("결제 확인 요청에 보낼 시도 ID. 유효한 재호출에는 같은 값"),
						fieldWithPath("order_id").description("결제 주문 ID. reservation_uid와 같음"),
						fieldWithPath("amount").description("할인 후 결제 금액. 서버 값을 그대로 사용"),
						fieldWithPath("currency").description("요금 통화"),
						fieldWithPath("hold_expires_at").description("UTC 보유 기한. 발급으로 연장되지 않음"),
						fieldWithPath("remaining_seconds").description("응답 시점의 남은 보유 시간(초). 소수점 이하는 버림"),
						fieldWithPath("server_time").description("서버의 현재 UTC 시각"))));
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(BaseException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(reservationHoldCommandService).beginPaymentAttempt(RESERVATION_UID, MEMBER_ID);

			documentError(mockMvc.perform(post(PAYMENT_ATTEMPTS, RESERVATION_UID).cookie(SESSION)), expected,
				situation);
		}
	}

	@Nested
	@DisplayName("예약 취소 요청")
	class CancelReservationTest {

		static Stream<Arguments> invalidCancels() {
			return Stream.of(
				Arguments.of("사유 누락", "{}"),
				Arguments.of("공백만 있는 사유", "{\"cancel_reason\":\"  \"}"),
				Arguments.of("201자 사유", "{\"cancel_reason\":\"" + "가".repeat(201) + "\"}"),
				Arguments.of("0원", "{\"cancel_reason\":\"여행 일정 변경\",\"cancel_amount\":0}"),
				Arguments.of("음수 금액", "{\"cancel_reason\":\"여행 일정 변경\",\"cancel_amount\":-1}"),
				Arguments.of("null 본문", "null"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				error(new InvalidInputException("예약 UID 형식이 올바르지 않습니다."), ErrorType.INVALID_INPUT_VALUE,
					"예약 UID를 해석할 수 없음, 유료 예약의 새 취소에서 전액 결제가 유지되지 않았거나 결제 잔액과 다른 금액(부분 취소)을 보냄, 0원 예약에 금액을 보냄"),
				error(new ReservationNotFoundException(), ErrorType.RESERVATION_NOT_FOUND, "예약이 없음"),
				error(new PaymentAccessDeniedException(), ErrorType.PAYMENT_ACCESS_DENIED, "다른 회원의 예약"),
				error(new PaymentNotFoundException(), ErrorType.PAYMENT_NOT_FOUND,
					"유료 결제 기록이 없음. 결제 대기 해제에는 보유 해제 API를 사용"),
				error(new InvalidReservationStatusException(ErrorType.CANNOT_CANCEL_RESERVATION),
					ErrorType.CANNOT_CANCEL_RESERVATION,
					"새 취소를 받을 수 없는 상태(유료는 CONFIRMED·CANCELLATION_FAILED만)"),
				error(new ReservationCancellationDeadlinePassedException(),
					ErrorType.RESERVATION_CANCELLATION_DEADLINE_PASSED,
					"체크인 시각이 지나 새 취소를 받을 수 없음"),
				error(new PaymentOperationConflictException(), ErrorType.PAYMENT_OPERATION_CONFLICT,
					"이미 취소 중이거나 취소된 예약에 다른 사유·금액으로 요청"));
		}

		@Test
		@DisplayName("유료 예약의 취소를 접수하고 202와 작업 조회 URL을 Location 헤더로 응답한다")
		void acceptsPaidCancellation() throws Exception {
			UUID operationUid = UUID.fromString("00000000-0000-0000-0000-000000000040");
			given(paymentCancellationCommandService.requestCancellation(RESERVATION_UID,
				new PaymentCancellation("여행 일정 변경", null), MEMBER_ID))
				.willReturn(new PaymentOperationReceipt(operationUid, PaymentOperationStatus.QUEUED, false));

			mockMvc.perform(post(RESERVATION, RESERVATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"cancel_reason\":\"여행 일정 변경\"}"))
				.andExpect(status().isAccepted())
				.andExpect(header().string("Location", "/api/v1/payment-operations/" + operationUid))
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(content().json("{\"success\":true}", true))
				.andDo(documentHandler(sessionCookie(), reservationUidParameter("해석할 수 없으면 400(C001)"),
					requestFields(
						fieldWithPath("cancel_reason")
							.description(
								"취소 사유. 1~200자, 누락되거나 trim() 뒤 비면 불가. 전각 공백 같은 유니코드 공백만 있는 사유는 지금 400으로 막지 않음: 유료 예약의 새 취소는 500(C003), 0원 예약은 그 사유로 취소됨"),
						fieldWithPath("cancel_amount").optional().type(JsonFieldType.NUMBER).description(
							"취소 금액. 생략·null이면 전액. 보내면 1 이상이고, 새 취소에서는 현재 결제 잔액 전액이어야 함(부분 취소 미지원). 진행 중·완료된 취소의 재요청에서는 기존 작업의 금액과 같아야 하고 다르면 409(P006), 생략하면 사유만 비교. 0원 예약은 생략·null. 지금은 빈 문자열을 생략과 같이, 소수는 소수점 아래를 버려 받음")),
					responseHeaders(headerWithName("Location").optional()
						.description("비동기 취소 작업의 상태 조회 URL. 0원 예약처럼 작업 없이 끝나면 없음")),
					emptySuccessResponse()));
		}

		@Test
		@DisplayName("0원 예약은 작업 없이 취소하고 202를 Location 헤더 없이 응답한다")
		void cancelsZeroPriceReservationWithoutLocation() throws Exception {
			given(paymentCancellationCommandService.requestCancellation(RESERVATION_UID,
				new PaymentCancellation("여행 일정 변경", null), MEMBER_ID))
				.willReturn(PaymentOperationReceipt.completedWithoutOperation());

			mockMvc.perform(post(RESERVATION, RESERVATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"cancel_reason\":\"여행 일정 변경\"}"))
				.andExpect(status().isAccepted())
				.andExpect(header().doesNotExist("Location"))
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(content().json("{\"success\":true}", true));
		}

		static Stream<Arguments> coercedAmounts() {
			return Stream.of(Arguments.of("190000", 190000L), Arguments.of("190000.9", 190000L),
				Arguments.of("\"\"", null));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("coercedAmounts")
		@DisplayName("유료 취소에 보낸 금액은 그대로, 소수는 소수점 아래를 버리고, 빈 문자열은 생략과 같이 null로 넘긴다")
		void passesAmountAsCoerced(String amount, Long expected) throws Exception {
			UUID operationUid = UUID.fromString("00000000-0000-0000-0000-000000000040");
			given(paymentCancellationCommandService.requestCancellation(RESERVATION_UID,
				new PaymentCancellation("여행 일정 변경", expected), MEMBER_ID))
				.willReturn(new PaymentOperationReceipt(operationUid, PaymentOperationStatus.QUEUED, false));

			mockMvc.perform(post(RESERVATION, RESERVATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"cancel_reason\":\"여행 일정 변경\",\"cancel_amount\":" + amount + "}"))
				.andExpect(status().isAccepted())
				.andExpect(header().string("Location", "/api/v1/payment-operations/" + operationUid));

			then(paymentCancellationCommandService).should()
				.requestCancellation(RESERVATION_UID, new PaymentCancellation("여행 일정 변경", expected), MEMBER_ID);
		}

		@Test
		@DisplayName("전각 공백만 있는 사유는 400으로 막지 않고 서비스로 넘긴다")
		void passesUnicodeWhitespaceReasonToService() throws Exception {
			given(paymentCancellationCommandService.requestCancellation(RESERVATION_UID,
				new PaymentCancellation("　", null), MEMBER_ID))
				.willReturn(PaymentOperationReceipt.completedWithoutOperation());

			mockMvc.perform(post(RESERVATION, RESERVATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"cancel_reason\":\"　\"}"))
				.andExpect(status().isAccepted());

			then(paymentCancellationCommandService).should()
				.requestCancellation(RESERVATION_UID, new PaymentCancellation("　", null), MEMBER_ID);
		}

		@ParameterizedTest(name = "[{index}] {0}")
		@ValueSource(strings = {"", ",\"cancel_amount\":null"})
		@DisplayName("취소 금액을 생략하거나 null로 보내면 null로 넘겨 전액 취소하게 한다")
		void passesOmittedAmountAsNull(String amount) throws Exception {
			given(paymentCancellationCommandService.requestCancellation(RESERVATION_UID,
				new PaymentCancellation("여행 일정 변경", null), MEMBER_ID))
				.willReturn(PaymentOperationReceipt.completedWithoutOperation());

			mockMvc.perform(post(RESERVATION, RESERVATION_UID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"cancel_reason\":\"여행 일정 변경\"" + amount + "}"))
				.andExpect(status().isAccepted());

			then(paymentCancellationCommandService).should()
				.requestCancellation(RESERVATION_UID, new PaymentCancellation("여행 일정 변경", null), MEMBER_ID);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidCancels")
		@DisplayName("사유가 없거나 앞뒤 공백을 빼면 비었거나 200자를 넘거나 금액이 1 미만이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidCancel(String label, String body) throws Exception {
			documentError(mockMvc.perform(post(RESERVATION, RESERVATION_UID).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body)), ErrorType.INVALID_INPUT_VALUE,
				"사유 누락·trim() 뒤 빈 사유·200자 초과, 금액 1 미만, 요청 본문이 JSON null");

			then(paymentCancellationCommandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(BaseException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(paymentCancellationCommandService).requestCancellation(anyString(), any(),
				anyLong());

			documentError(mockMvc.perform(post(RESERVATION, RESERVATION_UID).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"cancel_reason\":\"여행 일정 변경\"}")), expected,
				situation);
		}
	}

	@Nested
	@DisplayName("옛 예약 V2 경로")
	class RetiredRoutesTest {

		static Stream<Arguments> retiredRoutes() {
			return Stream.of(
				Arguments.of("POST", "/api/v2/reservation-quotes"),
				Arguments.of("POST", "/api/v2/reservations"),
				Arguments.of("DELETE", "/api/v2/reservations/" + RESERVATION_UID + "/hold"),
				Arguments.of("POST", "/api/v2/reservations/" + RESERVATION_UID + "/payment-attempts"));
		}

		@ParameterizedTest(name = "{0} {1}")
		@MethodSource("retiredRoutes")
		@DisplayName("예약 V2 견적·체크아웃·보유·결제 시도 경로는 매핑하지 않는다")
		void doesNotMapRetiredRoutes(String method, String path) throws Exception {
			var request = method.equals("DELETE") ? delete(path) : post(path);
			mockMvc.perform(request.cookie(SESSION).header("Idempotency-Key", IDEMPOTENCY_KEY)
				.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isNotFound());

			then(reservationQuoteService).shouldHaveNoInteractions();
			then(reservationCheckoutService).shouldHaveNoInteractions();
			then(reservationHoldCommandService).shouldHaveNoInteractions();
		}
	}

}
