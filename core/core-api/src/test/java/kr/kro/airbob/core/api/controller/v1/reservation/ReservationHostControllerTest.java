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

import com.fasterxml.jackson.databind.ObjectMapper;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.reservation.HostReservationDetailProjection;
import kr.kro.airbob.core.domain.reservation.HostReservationListProjection;
import kr.kro.airbob.core.domain.reservation.HostReservationPage;
import kr.kro.airbob.core.domain.reservation.ReservationFilterType;
import kr.kro.airbob.core.domain.reservation.ReservationQueryService;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("호스트 예약 조회 API")
class ReservationHostControllerTest extends ControllerDocsTest {

	private static final String RESERVATIONS = "/api/v1/profile/host/reservations";
	private static final String RESERVATION = RESERVATIONS + "/{reservationUid}";
	private static final String RESERVATION_UID = "00000000-0000-0000-0000-000000000020";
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
	@DisplayName("호스트 예약 목록 조회")
	class GetHostReservationsTest {

		private HostReservationListProjection row(Long id, String reservationUid, String reservationCode,
			ReservationStatus status, LocalDateTime createdAt, String guestNickname, String thumbnailUrl) {
			return new HostReservationListProjection(id, UUID.fromString(reservationUid), reservationCode, 190000L,
				"KRW",
				2,
				LocalDate.parse("2027-01-10"), LocalDate.parse("2027-01-12"), "Asia/Seoul", status, createdAt, 20L,
				guestNickname, guestNickname == null ? null : "https://cdn.example.invalid/member/20.jpg", 101L,
				"서울 하우스",
				thumbnailUrl);
		}

		@Test
		@DisplayName("소유한 숙소의 예약을 저장된 상태와 게스트 정보로 응답하고 마지막 예약의 ID와 생성 시각으로 만든 다음 cursor를 응답한다")
		void returnsHostReservations() throws Exception {
			LocalDateTime lastCreatedAt = LocalDateTime.parse("2026-12-20T03:00:00.654321");
			String nextCursor = encode(new CursorData(200L, lastCreatedAt));
			given(reservationQueryService.getHostReservations(MEMBER_ID,
				new CursorRequest.CursorPageRequest(2, null, null),
				ReservationFilterType.UPCOMING))
				.willReturn(new HostReservationPage(List.of(
					row(201L, OTHER_RESERVATION_UID, "CD34EF", ReservationStatus.CONFIRMED,
						LocalDateTime.parse("2026-12-21T03:00:00"), "여행자",
						"https://cdn.example.invalid/accommodation/101.jpg"),
					row(200L, RESERVATION_UID, "AB12CD", ReservationStatus.CANCELLATION_PENDING, lastCreatedAt, null,
						null)),
					new CursorResponse.PageInfo(true, nextCursor, 2)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("size", "2").param("filterType", "UPCOMING"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.reservations[0].reservation_uid").value(is(OTHER_RESERVATION_UID)))
				.andExpect(jsonPath("$.data.reservations[0].reservation_code").value(is("CD34EF")))
				.andExpect(jsonPath("$.data.reservations[0].total_price").value(is(190000)))
				.andExpect(jsonPath("$.data.reservations[0].guest_count").value(is(2)))
				.andExpect(jsonPath("$.data.reservations[0].status").value(is("CONFIRMED")))
				.andExpect(jsonPath("$.data.reservations[0].created_at").value(is("2026-12-21T03:00:00Z")))
				.andExpect(jsonPath("$.data.reservations[0].guest.id").value(is(20)))
				.andExpect(jsonPath("$.data.reservations[0].guest.nickname").value(is("여행자")))
				.andExpect(jsonPath("$.data.reservations[0].reservation_id").doesNotExist())
				.andExpect(jsonPath("$.data.reservations[1].reservation_uid").value(is(RESERVATION_UID)))
				.andExpect(jsonPath("$.data.reservations[1].status").value(is("CANCELLATION_PENDING")))
				.andExpect(jsonPath("$.data.reservations[1].created_at").value(is("2026-12-20T03:00:00.654321Z")))
				.andExpect(jsonPath("$.data.reservations[1].guest.nickname").value(nullValue()))
				.andExpect(jsonPath("$.data.reservations[1].guest.thumbnail_image_url").value(nullValue()))
				.andExpect(jsonPath("$.data.reservations[1].accommodation.thumbnail_url").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(is(nextCursor)))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(cursorParameters()).and(parameterWithName("filterType").optional().description(
						"UPCOMING·PAST·CANCELLED(대소문자 구분, 앞뒤 공백은 무시). 생략하거나 빈 값이면 결제 대기·처리 중을 뺀 전체. 이름은 filter_type이 아님, 바꾸면 cursor 없이 처음부터")),
					successResponse(
						fieldWithPath("reservations[].reservation_uid").description("예약 UID. 호스트 상세 경로에 사용"),
						fieldWithPath("reservations[].reservation_code").description("화면에 표시하는 예약 코드"),
						fieldWithPath("reservations[].total_price").description("할인 후 예약 금액"),
						fieldWithPath("reservations[].currency").description("요금 통화"),
						fieldWithPath("reservations[].guest_count").description("예약 인원"),
						fieldWithPath("reservations[].check_in_date").description("숙소 현지 체크인 날짜"),
						fieldWithPath("reservations[].check_out_date").description("숙소 현지 체크아웃 날짜"),
						fieldWithPath("reservations[].time_zone_id").description("예약에 저장한 IANA 시간대"),
						fieldWithPath("reservations[].status").description(
							"저장된 예약 상태. 결제 대기·처리 중은 목록에 나오지 않음"),
						fieldWithPath("reservations[].created_at").optional().type(JsonFieldType.STRING)
							.description("예약 생성 UTC 시각. 목록 정렬 기준"),
						fieldWithPath("reservations[].guest.id").description("게스트 회원 ID"),
						fieldWithPath("reservations[].guest.nickname").optional().type(JsonFieldType.STRING)
							.description("게스트의 현재 닉네임. 과거 데이터는 null"),
						fieldWithPath("reservations[].guest.thumbnail_image_url").optional().type(JsonFieldType.STRING)
							.description("게스트 프로필 이미지 URL. 없으면 null"),
						fieldWithPath("reservations[].accommodation.id").description("숙소 ID"),
						fieldWithPath("reservations[].accommodation.name").description("숙소의 현재 이름"),
						fieldWithPath("reservations[].accommodation.thumbnail_url").optional()
							.type(JsonFieldType.STRING).description("숙소 대표 이미지 URL. 없으면 null"))
						.andWithPrefix("data.", pageInfoFields())));
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"UPCOMING", "PAST", "CANCELLED"})
		@DisplayName("세션 회원을 호스트로 필터와 cursor를 마지막 예약의 ID와 생성 시각으로 풀어 넘긴다")
		void passesHostFilterAndDecodedCursor(String filter) throws Exception {
			LocalDateTime createdAt = LocalDateTime.parse("2026-10-17T01:00:00.654321");
			var request = new CursorRequest.CursorPageRequest(50, 201L, createdAt);
			given(
				reservationQueryService.getHostReservations(MEMBER_ID, request, ReservationFilterType.valueOf(filter)))
				.willReturn(new HostReservationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("size", "50").param("filterType", filter)
				.param("cursor", encode(new CursorData(201L, createdAt))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.reservations").isArray())
				.andExpect(jsonPath("$.data.reservations").isEmpty())
				.andExpect(jsonPath("$.data.page_info.has_next").value(is(false)))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.current_size").value(is(0)));

			then(reservationQueryService).should()
				.getHostReservations(MEMBER_ID, request, ReservationFilterType.valueOf(filter));
		}

		@Test
		@DisplayName("마지막 페이지에서는 다음 cursor 없이 응답하고 값이 없는 생성 시각과 게스트 정보, 이미지는 null로 응답한다")
		void returnsLastPageWithNulls() throws Exception {
			given(reservationQueryService.getHostReservations(MEMBER_ID,
				new CursorRequest.CursorPageRequest(CURSOR_DEFAULT_SIZE, null, null), null))
				.willReturn(new HostReservationPage(List.of(
					row(200L, RESERVATION_UID, "AB12CD", ReservationStatus.CANCELLED, null, null, null)),
					new CursorResponse.PageInfo(false, null, 1)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.reservations[0].created_at").value(nullValue()))
				.andExpect(jsonPath("$.data.reservations[0].guest.nickname").value(nullValue()))
				.andExpect(jsonPath("$.data.reservations[0].guest.thumbnail_image_url").value(nullValue()))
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
			given(reservationQueryService.getHostReservations(MEMBER_ID, request, expected))
				.willReturn(new HostReservationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("filterType", filter)).andExpect(status().isOk());

			then(reservationQueryService).should().getHostReservations(MEMBER_ID, request, expected);
		}

		@Test
		@DisplayName("cursor·size·filterType을 생략하면 첫 페이지, 기본 크기, 필터 없음으로 넘긴다")
		void passesDefaults() throws Exception {
			var request = new CursorRequest.CursorPageRequest(CURSOR_DEFAULT_SIZE, null, null);
			given(reservationQueryService.getHostReservations(MEMBER_ID, request, null))
				.willReturn(new HostReservationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION)).andExpect(status().isOk());

			then(reservationQueryService).should().getHostReservations(MEMBER_ID, request, null);
		}

		@Test
		@DisplayName("filter_type으로 보낸 필터는 읽지 않고 필터 없음으로 넘긴다")
		void ignoresSnakeCaseFilterName() throws Exception {
			var request = new CursorRequest.CursorPageRequest(CURSOR_DEFAULT_SIZE, null, null);
			given(reservationQueryService.getHostReservations(MEMBER_ID, request, null))
				.willReturn(new HostReservationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(RESERVATIONS).cookie(SESSION).param("filter_type", "CANCELLED"))
				.andExpect(status().isOk());

			then(reservationQueryService).should().getHostReservations(MEMBER_ID, request, null);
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

	@Nested
	@DisplayName("호스트 예약 상세 조회")
	class GetHostReservationDetailTest {

		@Test
		@DisplayName("소유한 숙소의 예약 상세를 저장된 상태와 숙소 현지 일시, 결제 금액과 함께 응답한다")
		void returnsHostReservationDetail() throws Exception {
			given(reservationQueryService.getHostReservationDetail(RESERVATION_UID, MEMBER_ID))
				.willReturn(new HostReservationDetailProjection(UUID.fromString(RESERVATION_UID), "AB12CD",
					ReservationStatus.CONFIRMED, LocalDateTime.parse("2027-01-01T00:00:00.123456"), 2, CHECK_IN_AT,
					CHECK_OUT_AT, "Asia/Seoul", "늦은 체크인 예정입니다.", 101L, "서울 하우스",
					"https://cdn.example.invalid/accommodation/101.jpg", "대한민국", "서울특별시", "서울", "종로구", "가상로 123",
					"101호", "03000", 20L, "여행자", "https://cdn.example.invalid/member/20.jpg", 190000L));

			mockMvc.perform(get(RESERVATION, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.reservation_uid").value(is(RESERVATION_UID)))
				.andExpect(jsonPath("$.data.status").value(is("CONFIRMED")))
				.andExpect(jsonPath("$.data.created_at").value(is("2027-01-01T00:00:00.123456Z")))
				.andExpect(jsonPath("$.data.guest_count").value(is(2)))
				.andExpect(jsonPath("$.data.check_in_date_time").value(is("2027-01-10T15:00:00")))
				.andExpect(jsonPath("$.data.check_out_date_time").value(is("2027-01-12T11:00:00")))
				.andExpect(jsonPath("$.data.guest.id").value(is(20)))
				.andExpect(jsonPath("$.data.payment.total_amount").value(is(190000)))
				.andExpect(jsonPath("$.data.coordinate").doesNotExist())
				.andExpect(jsonPath("$.data.check_in_time").doesNotExist())
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("reservationUid").description(
						"호스트 목록의 reservation_uid. 해석할 수 없으면 404(R001)")),
					successResponse(
						fieldWithPath("reservation_uid").description("예약 UID"),
						fieldWithPath("reservation_code").description("화면에 표시하는 예약 코드"),
						fieldWithPath("status").description(
							"저장된 예약 상태. 정리 전에는 기한이 지난 결제 대기도 PAYMENT_PENDING, 목록에서 빠지는 결제 대기·처리 중도 조회됨"),
						fieldWithPath("created_at").optional().type(JsonFieldType.STRING)
							.description("예약 생성 UTC 시각"),
						fieldWithPath("guest_count").description("예약 인원"),
						fieldWithPath("check_in_date_time").description(
							"숙소 현지 체크인 일시(오프셋 없음). time_zone_id와 함께 읽음"),
						fieldWithPath("check_out_date_time").description(
							"숙소 현지 체크아웃 일시(오프셋 없음). time_zone_id와 함께 읽음"),
						fieldWithPath("time_zone_id").description("예약에 저장한 IANA 시간대"),
						fieldWithPath("request_message").optional().type(JsonFieldType.STRING)
							.description("게스트가 체크아웃 때 보낸 요청 사항. 없으면 null"),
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
							.description("도로명. 없으면 null"),
						fieldWithPath("address.detail").optional().type(JsonFieldType.STRING)
							.description("상세 주소. 없으면 null"),
						fieldWithPath("address.postal_code").optional().type(JsonFieldType.STRING)
							.description("우편번호. 없으면 null"),
						fieldWithPath("guest.id").description("게스트 회원 ID"),
						fieldWithPath("guest.nickname").optional().type(JsonFieldType.STRING)
							.description("게스트의 현재 닉네임. 과거 데이터는 null"),
						fieldWithPath("guest.thumbnail_image_url").optional().type(JsonFieldType.STRING)
							.description("게스트 프로필 이미지 URL. 없으면 null"),
						fieldWithPath("payment").optional().type(JsonFieldType.OBJECT)
							.description("결제 기록. 미결제·0원 예약처럼 기록이 없으면 null"),
						fieldWithPath("payment.total_amount").description("결제 금액"))));
		}

		@Test
		@DisplayName("기한이 지난 결제 대기 예약도 정리 전에는 저장된 결제 대기 상태로 응답한다")
		void returnsStoredPendingStatus() throws Exception {
			given(reservationQueryService.getHostReservationDetail(RESERVATION_UID, MEMBER_ID))
				.willReturn(new HostReservationDetailProjection(UUID.fromString(RESERVATION_UID), "AB12CD",
					ReservationStatus.PAYMENT_PENDING, LocalDateTime.parse("2026-12-31T23:44:59"), 2, CHECK_IN_AT,
					CHECK_OUT_AT, "Asia/Seoul", null, 101L, "서울 하우스", null, null, null, null, null, null, null, null,
					20L,
					null, null, null));

			mockMvc.perform(get(RESERVATION, RESERVATION_UID).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value(is("PAYMENT_PENDING")))
				.andExpect(jsonPath("$.data.hold_expires_at").doesNotExist())
				.andExpect(jsonPath("$.data.payment_allowed").doesNotExist());
		}

		@Test
		@DisplayName("값이 없는 필드와 결제 기록이 없는 예약은 null로 응답한다")
		void returnsNullsForMissingValues() throws Exception {
			given(reservationQueryService.getHostReservationDetail(RESERVATION_UID, MEMBER_ID))
				.willReturn(new HostReservationDetailProjection(UUID.fromString(RESERVATION_UID), "AB12CD",
					ReservationStatus.CONFIRMED, null, 2, CHECK_IN_AT, CHECK_OUT_AT, "Asia/Seoul", null, 101L, "서울 하우스",
					null, null, null, null, null, null, null, null, 20L, null, null, null));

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
				.andExpect(jsonPath("$.data.guest.nickname").value(nullValue()))
				.andExpect(jsonPath("$.data.guest.thumbnail_image_url").value(nullValue()))
				.andExpect(jsonPath("$.data.payment").value(nullValue()));
		}

		@Test
		@DisplayName("예약 UID를 그대로 넘기고 서비스의 404(R001)를 응답한다")
		void answersNotFound() throws Exception {
			willThrow(new CoreException(ErrorType.RESERVATION_NOT_FOUND)).given(reservationQueryService)
				.getHostReservationDetail("not-a-uuid", MEMBER_ID);

			documentError(mockMvc.perform(get(RESERVATION, "not-a-uuid").cookie(SESSION)),
				ErrorType.RESERVATION_NOT_FOUND, "예약 UID를 해석할 수 없음, 예약이 없음, 숙소의 현재 소유자가 아님");
		}
	}
}
