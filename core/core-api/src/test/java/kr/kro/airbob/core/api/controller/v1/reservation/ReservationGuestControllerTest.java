package kr.kro.airbob.core.api.controller.v1.reservation;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.restdocs.payload.JsonFieldType;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.payment.PaymentMethod;
import kr.kro.airbob.core.domain.payment.PaymentStatus;
import kr.kro.airbob.core.domain.reservation.GuestReservationDetail;
import kr.kro.airbob.core.domain.reservation.GuestReservationDetailProjection;
import kr.kro.airbob.core.domain.reservation.GuestReservationListProjection;
import kr.kro.airbob.core.domain.reservation.GuestReservationPage;
import kr.kro.airbob.core.domain.reservation.ReservationFilterType;
import kr.kro.airbob.core.domain.reservation.ReservationQueryService;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.ObjectMapper;

@DisplayName("게스트 예약 조회 API")
class ReservationGuestControllerTest extends ControllerDocsTest {

	private static final String RESERVATIONS = "/api/v1/profile/guest/reservations";
	private static final String RESERVATION = RESERVATIONS + "/{reservationUid}";
	private static final String RESERVATION_UID = "00000000-0000-0000-0000-000000000020";
	private static final UUID RESERVATION_UUID = UUID.fromString(RESERVATION_UID);
	private static final String OTHER_RESERVATION_UID = "00000000-0000-0000-0000-000000000021";
	private static final Instant CHECK_IN_AT = Instant.parse("2027-01-10T06:00:00Z");
	private static final Instant CHECK_OUT_AT = Instant.parse("2027-01-12T02:00:00Z");

	@Autowired
	private ReservationQueryService reservationQueryService;
	@Autowired
	private ObjectMapper objectMapper;

	private String encode(CursorData cursor) {
		return new CursorEncoder(objectMapper).encode(cursor);
	}

	@Nested
	@DisplayName("내 예약 상세 조회")
	class GetGuestReservationDetailTest {

		private GuestReservationDetailProjection detail(ReservationStatus status, Instant expiresAt, Long paymentId) {
			return new GuestReservationDetailProjection(UUID.fromString(RESERVATION_UID), "AB12CD", status, expiresAt,
				190000L, LocalDateTime.parse("2027-01-01T00:00:00.123456"), 2, CHECK_IN_AT, CHECK_OUT_AT, "Asia/Seoul",
				"늦은 체크인 예정입니다.", 101L, "서울 하우스", "https://cdn.example.invalid/accommodation/101.jpg",
				AccommodationStatus.PUBLISHED, "대한민국", "서울특별시", "서울", "종로구", "가상로 123", "101호", "03000", 37.57,
				126.98, 30L, "호스트", "https://cdn.example.invalid/member/30.jpg", paymentId,
				paymentId == null ? null : PaymentMethod.CARD, paymentId == null ? null : 190000L,
				paymentId == null ? null : PaymentStatus.DONE,
				paymentId == null ? null : Instant.parse("2027-01-01T00:01:00Z"));
		}

		@Test
		@DisplayName("본인 예약의 상세를 숙소 현지 일시와 결제 기록, 리뷰 작성 가능 여부와 함께 응답한다")
		void returnsGuestReservationDetail() throws Exception {
			Instant serverTime = Instant.parse("2027-01-13T00:00:00Z");
			given(reservationQueryService.getMyReservationDetail(RESERVATION_UUID, MEMBER_ID))
				.willReturn(
					GuestReservationDetail.of(detail(ReservationStatus.CONFIRMED, null, 501L), true, serverTime));

			mockMvc.perform(get(RESERVATION, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.reservation_uid").value(is(RESERVATION_UID)))
				.andExpect(jsonPath("$.data.status").value(is("CONFIRMED")))
				.andExpect(jsonPath("$.data.payment_allowed").value(is(false)))
				.andExpect(jsonPath("$.data.hold_expires_at").value(nullValue()))
				.andExpect(jsonPath("$.data.server_time").value(is("2027-01-13T00:00:00Z")))
				.andExpect(jsonPath("$.data.created_at").value(is("2027-01-01T00:00:00.123456Z")))
				.andExpect(jsonPath("$.data.guest_count").value(is(2)))
				.andExpect(jsonPath("$.data.check_in_date_time").value(is("2027-01-10T15:00:00")))
				.andExpect(jsonPath("$.data.check_out_date_time").value(is("2027-01-12T11:00:00")))
				.andExpect(jsonPath("$.data.check_in_time").value(is("15:00:00")))
				.andExpect(jsonPath("$.data.check_out_time").value(is("11:00:00")))
				.andExpect(jsonPath("$.data.can_write_review").value(is(true)))
				.andExpect(jsonPath("$.data.host.id").doesNotExist())
				.andExpect(jsonPath("$.data.payment.method").value(is("카드")))
				.andExpect(jsonPath("$.data.payment.total_amount").value(is(190000)))
				.andExpect(jsonPath("$.data.payment.status").value(is("DONE")))
				.andExpect(jsonPath("$.data.payment.approved_at").value(is("2027-01-01T00:01:00Z")))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("reservationUid").description(
						"체크아웃 응답의 reservation_uid. UUID가 아니면 400(C004)")),
					successResponse(
						fieldWithPath("reservation_uid").description("예약 UID"),
						fieldWithPath("reservation_code").description("화면에 표시하는 예약 코드. 경로에는 reservation_uid를 사용"),
						fieldWithPath("status").description(
							"조회 시점의 상태. 기한이 지난 결제 대기는 정리 전에도 EXPIRED"),
						fieldWithPath("payment_allowed").description(
							"유료 결제 대기이며 보유 만료 전인지 여부. 결제 시도의 최소 잔여 시간은 따로 확인"),
						fieldWithPath("hold_expires_at").optional().type(JsonFieldType.STRING).description(
							"저장 상태가 결제 대기일 때의 UTC 보유 기한. 정리 전에는 지난 시각일 수 있으므로 이 값만으로 결제 가능을 판단하지 않음, 다른 상태에서는 null"),
						fieldWithPath("server_time").description("서버의 현재 UTC 시각. 남은 시간 판단 기준"),
						fieldWithPath("created_at").optional().type(JsonFieldType.STRING)
							.description("예약 생성 UTC 시각"),
						fieldWithPath("guest_count").description("예약 인원"),
						fieldWithPath("check_in_date_time").description(
							"숙소 현지 체크인 일시(오프셋 없음). time_zone_id와 함께 읽음"),
						fieldWithPath("check_out_date_time").description(
							"숙소 현지 체크아웃 일시(오프셋 없음). time_zone_id와 함께 읽음"),
						fieldWithPath("time_zone_id").description("예약에 저장한 IANA 시간대"),
						fieldWithPath("check_in_time").description("숙소 현지 체크인 시간(HH:mm:ss)"),
						fieldWithPath("check_out_time").description("숙소 현지 체크아웃 시간(HH:mm:ss)"),
						fieldWithPath("request_message").optional().type(JsonFieldType.STRING)
							.description("체크아웃 때 보낸 요청 사항. 없으면 null"),
						fieldWithPath("can_write_review").description(
							"리뷰 작성 API와 같은 기준. 숙소가 게시 중이거나 게시 중단이고, 본인이 숙소 호스트가 아니며, CONFIRMED·CANCELLATION_FAILED 예약이 체크아웃 시각에 도달했고, 이 숙소에 게시된 본인 리뷰가 없으면 true"),
						fieldWithPath("accommodation.id").description("숙소 ID"),
						fieldWithPath("accommodation.name").description("숙소의 현재 이름"),
						fieldWithPath("accommodation.thumbnail_url").optional().type(JsonFieldType.STRING)
							.description("숙소 대표 이미지 URL. 없으면 null"),
						fieldWithPath("address.country").optional().type(JsonFieldType.STRING)
							.description("숙소의 현재 주소: 국가. 없으면 null"),
						fieldWithPath("address.state").optional().type(JsonFieldType.STRING)
							.description("시·도. 없으면 null"),
						fieldWithPath("address.city").optional().type(JsonFieldType.STRING)
							.description("시·군·구. 없으면 null"),
						fieldWithPath("address.district").optional().type(JsonFieldType.STRING)
							.description("동·읍·면. 없으면 null"),
						fieldWithPath("address.street").optional().type(JsonFieldType.STRING)
							.description(
								"도로명. 유효 예약(CONFIRMED·CANCELLATION_PENDING·CANCELLATION_FAILED)에만 주고 그 밖의 상태와 값이 없으면 null"),
						fieldWithPath("address.detail").optional().type(JsonFieldType.STRING)
							.description(
								"상세 주소. 유효 예약(CONFIRMED·CANCELLATION_PENDING·CANCELLATION_FAILED)에만 주고 그 밖의 상태와 값이 없으면 null"),
						fieldWithPath("address.postal_code").optional().type(JsonFieldType.STRING)
							.description(
								"우편번호. 유효 예약(CONFIRMED·CANCELLATION_PENDING·CANCELLATION_FAILED)에만 주고 그 밖의 상태와 값이 없으면 null"),
						fieldWithPath("coordinate.latitude").optional().type(JsonFieldType.NUMBER)
							.description(
								"숙소의 현재 위도. 유효 예약(CONFIRMED·CANCELLATION_PENDING·CANCELLATION_FAILED)에만 주고 그 밖의 상태와 값이 없으면 null"),
						fieldWithPath("coordinate.longitude").optional().type(JsonFieldType.NUMBER)
							.description(
								"숙소의 현재 경도. 유효 예약(CONFIRMED·CANCELLATION_PENDING·CANCELLATION_FAILED)에만 주고 그 밖의 상태와 값이 없으면 null"),
						fieldWithPath("host.nickname").optional().type(JsonFieldType.STRING)
							.description("호스트의 현재 닉네임. 과거 데이터는 null"),
						fieldWithPath("host.thumbnail_image_url").optional().type(JsonFieldType.STRING)
							.description("호스트 프로필 이미지 URL. 없으면 null"),
						fieldWithPath("payment").optional().type(JsonFieldType.OBJECT)
							.description("결제 기록. 미결제·0원 예약처럼 기록이 없으면 null"),
						fieldWithPath("payment.method").description("결제 수단의 한국어 이름(예: 카드)"),
						fieldWithPath("payment.total_amount").description("결제 금액"),
						fieldWithPath("payment.status").description("결제 상태. DONE·CANCELED·PARTIAL_CANCELED 등"),
						fieldWithPath("payment.approved_at").description("결제 승인 UTC 시각"))));
		}

		@Test
		@DisplayName("보유 기한이 지난 결제 대기 예약은 정리 전에도 만료 상태와 결제 불가, 지난 보유 기한으로 응답한다")
		void returnsExpiredHoldBeforeCleanup() throws Exception {
			Instant serverTime = Instant.parse("2027-01-01T00:00:00Z");
			given(reservationQueryService.getMyReservationDetail(RESERVATION_UUID, MEMBER_ID))
				.willReturn(GuestReservationDetail.of(
					detail(ReservationStatus.PAYMENT_PENDING, serverTime.minusSeconds(1), null), false, serverTime));

			mockMvc.perform(get(RESERVATION, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value(is("EXPIRED")))
				.andExpect(jsonPath("$.data.payment_allowed").value(is(false)))
				.andExpect(jsonPath("$.data.hold_expires_at").value(is("2026-12-31T23:59:59Z")))
				.andExpect(jsonPath("$.data.can_write_review").value(is(false)))
				.andExpect(jsonPath("$.data.payment").value(nullValue()));
		}

		@Test
		@DisplayName("보유 기한 전의 결제 대기 예약은 결제 가능과 보유 기한으로 응답한다")
		void returnsPendingHold() throws Exception {
			Instant serverTime = Instant.parse("2027-01-01T00:00:00Z");
			given(reservationQueryService.getMyReservationDetail(RESERVATION_UUID, MEMBER_ID))
				.willReturn(GuestReservationDetail.of(
					detail(ReservationStatus.PAYMENT_PENDING, Instant.parse("2027-01-01T00:15:00Z"), null), false,
					serverTime));

			mockMvc.perform(get(RESERVATION, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value(is("PAYMENT_PENDING")))
				.andExpect(jsonPath("$.data.payment_allowed").value(is(true)))
				.andExpect(jsonPath("$.data.hold_expires_at").value(is("2027-01-01T00:15:00Z")));
		}

		@Test
		@DisplayName("값이 없는 필드와 결제 기록이 없는 예약은 null로 응답한다")
		void returnsNullsForMissingValues() throws Exception {
			given(reservationQueryService.getMyReservationDetail(RESERVATION_UUID, MEMBER_ID))
				.willReturn(GuestReservationDetail.of(new GuestReservationDetailProjection(
					UUID.fromString(RESERVATION_UID), "AB12CD", ReservationStatus.CONFIRMED, null, 0L, null, 2,
					CHECK_IN_AT, CHECK_OUT_AT, "Asia/Seoul", null, 101L, "서울 하우스", null, AccommodationStatus.PUBLISHED,
					null, null, null, null, null, null, null, null, null, 30L, null, null, null, null, null, null,
					null),
					false, Instant.parse("2027-01-01T00:00:00Z")));

			mockMvc.perform(get(RESERVATION, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.created_at").value(nullValue()))
				.andExpect(jsonPath("$.data.request_message").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodation.thumbnail_url").value(nullValue()))
				.andExpect(jsonPath("$.data.address.country").value(nullValue()))
				.andExpect(jsonPath("$.data.address.state").value(nullValue()))
				.andExpect(jsonPath("$.data.address.city").value(nullValue()))
				.andExpect(jsonPath("$.data.address.district").value(nullValue()))
				.andExpect(jsonPath("$.data.address.street").value(nullValue()))
				.andExpect(jsonPath("$.data.address.detail").value(nullValue()))
				.andExpect(jsonPath("$.data.address.postal_code").value(nullValue()))
				.andExpect(jsonPath("$.data.coordinate.latitude").value(nullValue()))
				.andExpect(jsonPath("$.data.coordinate.longitude").value(nullValue()))
				.andExpect(jsonPath("$.data.host.nickname").value(nullValue()))
				.andExpect(jsonPath("$.data.host.thumbnail_image_url").value(nullValue()))
				.andExpect(jsonPath("$.data.payment").value(nullValue()));
		}

		@Test
		@DisplayName("UUID로 읽은 예약 UID를 넘기고 서비스의 404(R001)를 응답한다")
		void answersNotFound() throws Exception {
			willThrow(new CoreException(ErrorType.RESERVATION_NOT_FOUND)).given(reservationQueryService)
				.getMyReservationDetail(RESERVATION_UUID, MEMBER_ID);

			documentError(mockMvc.perform(get(RESERVATION, RESERVATION_UID).cookie(SESSION)),
				ErrorType.RESERVATION_NOT_FOUND, "예약이 없음, 다른 회원의 예약");
		}

		@Test
		@DisplayName("UUID가 아닌 예약 UID는 조회하지 않고 400(C004)과 reservationUid 항목으로 응답한다")
		void rejectsReservationUidThatIsNotUuid() throws Exception {
			documentError(mockMvc.perform(get(RESERVATION, "not-a-uuid").cookie(SESSION))
				.andExpect(jsonPath("$.error.data[0].field").value(is("reservationUid")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("UUID 형식이어야 합니다."))),
				ErrorType.INVALID_TYPE_VALUE, "reservationUid가 UUID 형식이 아님");

			then(reservationQueryService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("내 예약 목록 조회")
	class GetGuestReservationsTest {

		private GuestReservationListProjection row(Long id, String reservationUid, ReservationStatus status,
			Instant expiresAt, LocalDateTime createdAt, String thumbnailUrl) {
			return new GuestReservationListProjection(id, UUID.fromString(reservationUid),
				LocalDate.parse("2027-01-10"),
				LocalDate.parse("2027-01-12"), "Asia/Seoul", status, expiresAt, createdAt, 101L, "서울 하우스",
				thumbnailUrl);
		}

		@Test
		@DisplayName("본인 예약을 조회 시점의 상태로 응답하고 마지막 예약의 ID와 생성 시각으로 만든 다음 cursor를 응답한다")
		void returnsGuestReservations() throws Exception {
			Instant now = Instant.parse("2027-01-01T00:00:00Z");
			LocalDateTime lastCreatedAt = LocalDateTime.parse("2026-12-20T03:00:00.654321");
			String nextCursor = encode(new CursorData(200L, lastCreatedAt));
			given(
				reservationQueryService.getMyReservations(MEMBER_ID, new CursorRequest.CursorPageRequest(2, null, null),
					ReservationFilterType.CANCELLED))
				.willReturn(new GuestReservationPage(List.of(
					GuestReservationPage.Item.of(row(201L, OTHER_RESERVATION_UID, ReservationStatus.PAYMENT_PENDING,
						now.minusSeconds(1),
						LocalDateTime.parse("2026-12-31T23:44:59"),
						"https://cdn.example.invalid/accommodation/101.jpg"), now),
					GuestReservationPage.Item.of(
						row(200L, RESERVATION_UID, ReservationStatus.CANCELLED, null, lastCreatedAt, null), now)),
					new CursorResponse.PageInfo(true, nextCursor, 2)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("size", "2").param("filterType", "CANCELLED"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.reservations[0].reservation_id").value(is(201)))
				.andExpect(jsonPath("$.data.reservations[0].reservation_uid").value(is(OTHER_RESERVATION_UID)))
				.andExpect(jsonPath("$.data.reservations[0].status").value(is("EXPIRED")))
				.andExpect(jsonPath("$.data.reservations[0].created_at").value(is("2026-12-31T23:44:59Z")))
				.andExpect(jsonPath("$.data.reservations[0].check_in_date").value(is("2027-01-10")))
				.andExpect(jsonPath("$.data.reservations[1].reservation_uid").value(is(RESERVATION_UID)))
				.andExpect(jsonPath("$.data.reservations[1].status").value(is("CANCELLED")))
				.andExpect(jsonPath("$.data.reservations[1].created_at").value(is("2026-12-20T03:00:00.654321Z")))
				.andExpect(jsonPath("$.data.reservations[1].accommodation.thumbnail_url").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(is(nextCursor)))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(cursorParameters()).and(parameterWithName("filterType").optional().description(
						"UPCOMING·PAST·CANCELLED(대소문자 구분, 앞뒤 공백은 무시). 생략하거나 빈 값이면 모든 상태. 이름은 filter_type이 아님, 바꾸면 cursor 없이 처음부터")),
					successResponse(
						fieldWithPath("reservations[].reservation_id").description(
							"예약의 숫자 ID. 상세·보유·취소 경로에는 reservation_uid를 사용"),
						fieldWithPath("reservations[].reservation_uid").description("예약 UID"),
						fieldWithPath("reservations[].check_in_date").description("숙소 현지 체크인 날짜"),
						fieldWithPath("reservations[].check_out_date").description("숙소 현지 체크아웃 날짜"),
						fieldWithPath("reservations[].time_zone_id").description("예약에 저장한 IANA 시간대"),
						fieldWithPath("reservations[].status").description(
							"조회 시점의 상태. 기한이 지난 결제 대기는 정리 전에도 EXPIRED"),
						fieldWithPath("reservations[].created_at").optional().type(JsonFieldType.STRING)
							.description("예약 생성 UTC 시각. 목록 정렬 기준"),
						fieldWithPath("reservations[].accommodation.id").description("숙소 ID"),
						fieldWithPath("reservations[].accommodation.name").description("숙소의 현재 이름"),
						fieldWithPath("reservations[].accommodation.thumbnail_url").optional()
							.type(JsonFieldType.STRING).description("숙소 대표 이미지 URL. 없으면 null"))
						.andWithPrefix("data.", pageInfoFields())));
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"UPCOMING", "PAST", "CANCELLED"})
		@DisplayName("세션 회원과 함께 필터와 cursor를 마지막 예약의 ID와 생성 시각으로 풀어 넘긴다")
		void passesMemberFilterAndDecodedCursor(String filter) throws Exception {
			LocalDateTime createdAt = LocalDateTime.parse("2026-10-17T01:00:00.654321");
			var request = new CursorRequest.CursorPageRequest(50, 201L, createdAt);
			given(reservationQueryService.getMyReservations(MEMBER_ID, request, ReservationFilterType.valueOf(filter)))
				.willReturn(new GuestReservationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("size", "50").param("filterType", filter)
				.param("cursor", encode(new CursorData(201L, createdAt))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.reservations").isArray())
				.andExpect(jsonPath("$.data.reservations").isEmpty())
				.andExpect(jsonPath("$.data.page_info.has_next").value(is(false)))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.current_size").value(is(0)));

			then(reservationQueryService).should()
				.getMyReservations(MEMBER_ID, request, ReservationFilterType.valueOf(filter));
		}

		@Test
		@DisplayName("마지막 페이지에서는 다음 cursor 없이 응답하고 값이 없는 생성 시각과 이미지는 null로 응답한다")
		void returnsLastPageWithNulls() throws Exception {
			Instant now = Instant.parse("2027-01-01T00:00:00Z");
			given(reservationQueryService.getMyReservations(MEMBER_ID,
				new CursorRequest.CursorPageRequest(CURSOR_DEFAULT_SIZE, null, null), null))
				.willReturn(new GuestReservationPage(List.of(GuestReservationPage.Item.of(
					row(200L, RESERVATION_UID, ReservationStatus.CANCELLED, null, null, null), now)),
					new CursorResponse.PageInfo(false, null, 1)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.reservations[0].created_at").value(nullValue()))
				.andExpect(jsonPath("$.data.reservations[0].accommodation.thumbnail_url").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.has_next").value(is(false)))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()));
		}

		static Stream<Arguments> lenientFilters() {
			return Stream.of(Arguments.of("", null), Arguments.of(" UPCOMING ", ReservationFilterType.UPCOMING));
		}

		@ParameterizedTest(name = "[{index}] \"{0}\"")
		@MethodSource("lenientFilters")
		@DisplayName("빈 filterType은 필터 없음으로, 앞뒤 공백은 지우고 넘긴다")
		void passesBlankAndPaddedFilter(String filter, ReservationFilterType expected) throws Exception {
			var request = new CursorRequest.CursorPageRequest(CURSOR_DEFAULT_SIZE, null, null);
			given(reservationQueryService.getMyReservations(MEMBER_ID, request, expected))
				.willReturn(new GuestReservationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("filterType", filter)).andExpect(status().isOk());

			then(reservationQueryService).should().getMyReservations(MEMBER_ID, request, expected);
		}

		@Test
		@DisplayName("cursor·size·filterType을 생략하면 첫 페이지, 기본 크기, 필터 없음으로 넘긴다")
		void passesDefaults() throws Exception {
			var request = new CursorRequest.CursorPageRequest(CURSOR_DEFAULT_SIZE, null, null);
			given(reservationQueryService.getMyReservations(MEMBER_ID, request, null))
				.willReturn(new GuestReservationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION)).andExpect(status().isOk());

			then(reservationQueryService).should().getMyReservations(MEMBER_ID, request, null);
		}

		@Test
		@DisplayName("filter_type으로 보낸 필터는 읽지 않고 필터 없음으로 넘긴다")
		void ignoresSnakeCaseFilterName() throws Exception {
			var request = new CursorRequest.CursorPageRequest(CURSOR_DEFAULT_SIZE, null, null);
			given(reservationQueryService.getMyReservations(MEMBER_ID, request, null))
				.willReturn(new GuestReservationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("filter_type", "CANCELLED"))
				.andExpect(status().isOk());

			then(reservationQueryService).should().getMyReservations(MEMBER_ID, request, null);
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"unknown", "upcoming", "ALL"})
		@DisplayName("정의되지 않은 필터는 조회 없이 400(C004)으로 거절한다")
		void rejectsUnknownFilter(String filter) throws Exception {
			documentError(mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("filterType", filter)),
				ErrorType.INVALID_TYPE_VALUE, "filterType이 UPCOMING·PAST·CANCELLED가 아님(대소문자 구분)");

			then(reservationQueryService).shouldHaveNoInteractions();
		}
	}
}
