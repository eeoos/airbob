package kr.kro.airbob.core.api.controller;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import kr.kro.airbob.core.domain.accommodation.AccommodationQueryService;
import kr.kro.airbob.core.domain.payment.PaymentCancellation;
import kr.kro.airbob.core.domain.payment.PaymentCancellationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewQueryService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewQueue;
import kr.kro.airbob.core.domain.payment.PaymentOperationReceipt;
import kr.kro.airbob.core.domain.payment.PaymentOperationStatus;
import kr.kro.airbob.core.domain.payment.PaymentQueryService;
import kr.kro.airbob.core.domain.search.AccommodationSearchPage;
import kr.kro.airbob.core.domain.search.AccommodationSearchService;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/**
 * 경로·쿼리·검색 조건의 정수와 UUID 변환 계약
 * 정수는 앞뒤 공백만 지운 10진 표기, UUID는 8-4-4-4-12 표준 표기(대소문자 무관)만 받음
 * 다른 수나 다른 UUID로 읽히는 표기(사이 공백, 16진, 짧은 UUID)는 서비스 호출 없이 400(C004)과 그 이름
 */
@DisplayName("경로·쿼리 값 변환 계약")
class RequestValueConversionContractTest extends ControllerDocsTest {

	private static final String ORDER_ID = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d";

	@Autowired
	private AccommodationQueryService accommodationQueryService;

	@Autowired
	private AccommodationSearchService accommodationSearchService;

	@Autowired
	private WishlistService wishlistService;

	@Autowired
	private PaymentQueryService paymentQueryService;

	@Autowired
	private PaymentCancellationCommandService paymentCancellationCommandService;

	@Autowired
	private PaymentOperationManualReviewQueryService manualReviewQueryService;

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"1%202", "0x10", "%2312", "99999999999999999999"})
	@DisplayName("경로의 숫자 ID가 사이 공백·16진 표기이거나 64비트를 넘으면 서비스 호출 없이 400(C004)과 그 경로 변수 이름이다")
	void rejectsPathIdsThatAreNotDecimal(String rawId) throws Exception {
		expectTypeMismatch(mockMvc.perform(get(URI.create("/api/v1/accommodations/" + rawId))), "accommodationId");

		then(accommodationQueryService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("사이 공백이 있는 위시리스트 ID로 삭제하면 다른 ID로 읽지 않고 400(C004)이다")
	void rejectsWishlistIdWithInnerSpace() throws Exception {
		expectTypeMismatch(mockMvc.perform(delete(URI.create("/api/v1/members/wishlists/1%202")).cookie(SESSION)),
			"wishlistId");

		then(wishlistService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({"%201, 1", "1%20, 1", "%2B1, 1", "%EF%BC%91, 1", "-1, -1"})
	@DisplayName("앞뒤 공백, + 부호, 전각 숫자, 음수는 10진 정수로 읽어 서비스에 넘긴다")
	void readsDecimalPathIds(String rawId, long expected) throws Exception {
		willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(accommodationQueryService)
			.getAccommodation(expected, null);

		mockMvc.perform(get(URI.create("/api/v1/accommodations/" + rawId)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.ACCOMMODATION_NOT_FOUND.getCode().name())));

		then(accommodationQueryService).should().getAccommodation(expected, null);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"1%202", "0x10", "%2312"})
	@DisplayName("쿼리의 숫자 ID가 10진 정수가 아니면 서비스 호출 없이 400(C004)과 그 쿼리 이름이다")
	void rejectsQueryIdsThatAreNotDecimal(String rawId) throws Exception {
		expectTypeMismatch(mockMvc.perform(
			get(URI.create("/api/v1/members/wishlists/membership?accommodationId=" + rawId)).cookie(SESSION)),
			"accommodationId");

		then(wishlistService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = {"", "%20"})
	@DisplayName("필수 쿼리의 값이 비었거나 공백뿐이면 누락과 같은 400(C001)과 그 쿼리 이름이다")
	void treatsBlankRequiredQueryAsMissing(String rawId) throws Exception {
		mockMvc.perform(get(URI.create("/api/v1/members/wishlists/membership?accommodationId=" + rawId))
			.cookie(SESSION))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_INPUT_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data[0].field").value(is("accommodationId")));

		then(wishlistService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("값 하나를 받는 정수 쿼리를 여러 번 보내면 쿼리 매개변수·검색 조건·원시 형 모두 첫 값을 읽어 서비스에 넘긴다")
	void readsFirstOfDuplicatedIntegerQueries() throws Exception {
		signInAsAdmin();
		willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(wishlistService)
			.getMembership(MEMBER_ID, 1L, null);
		given(accommodationSearchService.getSearchResults(any(), any(), any()))
			.willReturn(AccommodationSearchPage.empty(PageRequest.of(0, 18)));
		given(manualReviewQueryService.getManualReviewQueue(10))
			.willReturn(new PaymentOperationManualReviewQueue(List.of(), false));

		mockMvc.perform(get(URI.create("/api/v1/members/wishlists/membership?accommodationId=1&accommodationId=2"))
			.cookie(SESSION)).andExpect(status().isNotFound());
		mockMvc.perform(get(URI.create("/api/v1/search/accommodations?minPrice=1&minPrice=2")))
			.andExpect(status().isOk());
		mockMvc.perform(get(URI.create("/api/v1/admin/payment-operations/manual-review?limit=10&limit=20"))
			.cookie(SESSION)).andExpect(status().isOk());

		then(wishlistService).should().getMembership(MEMBER_ID, 1L, null);
		then(accommodationSearchService).should()
			.getSearchResults(argThat(condition -> condition.minPrice() == 1), any(), isNull());
		then(manualReviewQueryService).should().getManualReviewQueue(10);
	}

	@Test
	@DisplayName("여러 번 보낸 정수 쿼리의 첫 값이 비었으면 누락(C001), 10진 정수가 아니면 형 오류(C004)이고 뒤 값으로 대신하지 않는다")
	void judgesDuplicatedIntegerQueryByFirstValue() throws Exception {
		mockMvc.perform(get(URI.create("/api/v1/members/wishlists/membership?accommodationId=&accommodationId=2"))
			.cookie(SESSION))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_INPUT_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data[0].field").value(is("accommodationId")));
		expectTypeMismatch(mockMvc.perform(
			get(URI.create("/api/v1/members/wishlists/membership?accommodationId=0x10&accommodationId=1"))
				.cookie(SESSION)),
			"accommodationId");

		then(wishlistService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("여러 번 보낸 정수 쿼리의 첫 값이 비면 선택 래퍼 형은 생략(null), 원시 형은 형 오류(C004)이고 뒤 값으로 대신하지 않는다")
	void doesNotReplaceEmptyFirstValueWithLaterOne() throws Exception {
		signInAsAdmin();
		willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(wishlistService)
			.getMembership(MEMBER_ID, 1L, null);

		mockMvc.perform(
			get(URI.create("/api/v1/members/wishlists/membership?accommodationId=1&wishlistId=&wishlistId=42"))
				.cookie(SESSION))
			.andExpect(status().isNotFound());
		expectTypeMismatch(
			mockMvc.perform(get(URI.create("/api/v1/admin/payment-operations/manual-review?limit=&limit=20"))
				.cookie(SESSION)),
			"limit");

		then(wishlistService).should().getMembership(MEMBER_ID, 1L, null);
		then(manualReviewQueryService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"minPrice=0x10", "maxPrice=1%202", "adultOccupancy=%232", "minPrice=1,2"})
	@DisplayName("검색 조건의 정수가 10진 정수가 아니면 서비스 호출 없이 400(C004)과 그 쿼리 이름이다")
	void rejectsSearchIntegersThatAreNotDecimal(String query) throws Exception {
		expectTypeMismatch(mockMvc.perform(get(URI.create("/api/v1/search/accommodations?" + query))),
			query.substring(0, query.indexOf('=')));

		then(accommodationSearchService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"1-1-1-1-1", "123456789-abc-4aaa-bbbb-cccccccccccc", "0a1b2c3d4e5f4a6b8c7d9e0f1a2b3c4d"})
	@DisplayName("주문 ID가 표준 표기의 UUID가 아니면 다른 UUID로 읽지 않고 서비스 호출 없이 400(C004)과 orderId다")
	void rejectsOrderIdsThatAreNotCanonicalUuids(String orderId) throws Exception {
		expectTypeMismatch(mockMvc.perform(get(URI.create("/api/v1/payments/orders/" + orderId)).cookie(SESSION)),
			"orderId");

		then(paymentQueryService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"0A1B2C3D-4E5F-4A6B-8C7D-9E0F1A2B3C4D", "%200a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d%20"})
	@DisplayName("대문자나 앞뒤 공백이 붙은 표준 표기의 주문 ID는 같은 UUID로 읽어 서비스에 넘긴다")
	void readsCanonicalOrderIds(String orderId) throws Exception {
		willThrow(new CoreException(ErrorType.PAYMENT_NOT_FOUND)).given(paymentQueryService)
			.getPaymentByOrderId(UUID.fromString(ORDER_ID), MEMBER_ID);

		mockMvc.perform(get(URI.create("/api/v1/payments/orders/" + orderId)).cookie(SESSION))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.PAYMENT_NOT_FOUND.getCode().name())));

		then(paymentQueryService).should().getPaymentByOrderId(UUID.fromString(ORDER_ID), MEMBER_ID);
	}

	@Test
	@DisplayName("첫 묶음이 9자리인 예약 UID는 앞자리를 버린 다른 예약으로 취소하지 않고 400(C004)과 reservationUid다")
	void rejectsReservationUidThatWouldBeReadAsAnotherUuid() throws Exception {
		// 지금 UUID.fromString은 이 값을 23456789-0abc-4aaa-bbbb-cccccccccccc로 읽음
		given(paymentCancellationCommandService.requestCancellation(
			UUID.fromString("23456789-0abc-4aaa-bbbb-cccccccccccc"), new PaymentCancellation("여행 일정 변경", null),
			MEMBER_ID))
			.willReturn(new PaymentOperationReceipt(UUID.fromString("00000000-0000-0000-0000-000000000040"),
				PaymentOperationStatus.QUEUED, false));

		expectTypeMismatch(mockMvc.perform(post(URI.create("/api/v1/reservations/123456789-abc-4aaa-bbbb-cccccccccccc"))
			.cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("{\"cancel_reason\":\"여행 일정 변경\"}")),
			"reservationUid");

		then(paymentCancellationCommandService).shouldHaveNoInteractions();
	}

	private void expectTypeMismatch(ResultActions actions, String field) throws Exception {
		actions.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_TYPE_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data.length()").value(is(1)))
			.andExpect(jsonPath("$.error.data[0].field").value(is(field)));
	}
}
