package kr.kro.airbob.core.api.controller.v1.accommodation;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.comparesEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.cookies.CookieDocumentation.cookieWithName;
import static org.springframework.restdocs.cookies.CookieDocumentation.requestCookies;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.PathParametersSnippet;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.accommodation.AccommodationDetailSnapshot;
import kr.kro.airbob.core.domain.accommodation.AccommodationQueryService;
import kr.kro.airbob.core.domain.accommodation.PublicAccommodationDetail;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationAvailability;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryNotReadyException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("숙소 공개 조회 API")
class AccommodationControllerTest extends ControllerDocsTest {

	private static final String ACCOMMODATION = "/api/v1/accommodations/{accommodationId}";
	private static final String AVAILABILITY = ACCOMMODATION + "/availability";

	@Autowired
	private AccommodationQueryService accommodationQueryService;

	private static PathParametersSnippet accommodationIdParameter() {
		return pathParameters(parameterWithName("accommodationId").description("게시된 숙소 ID"));
	}

	@Nested
	@DisplayName("숙소 상세 조회")
	class GetAccommodationTest {

		private static AccommodationDetailSnapshot snapshot() {
			return new AccommodationDetailSnapshot(101L, "서울 하우스", "대중교통으로 이동하기 편리한 숙소입니다.", "APARTMENT",
				100000L, "KRW", LocalTime.of(15, 0), LocalTime.of(11, 0), "Asia/Seoul",
				new AccommodationDetailSnapshot.AddressSummary("대한민국", "서울특별시", "서울", "종로구"),
				new AccommodationDetailSnapshot.Coordinate(37.5729, 126.9794),
				new AccommodationDetailSnapshot.Host(7L, "호스트", "https://cdn.example.com/host-7.jpg"),
				new AccommodationDetailSnapshot.Policy(4, 1, 0),
				List.of(new AccommodationDetailSnapshot.Amenity("WIFI", 1)),
				List.of(new StoredImage(301L, "https://cdn.example.com/accommodation-301.png")),
				new AccommodationDetailSnapshot.ReviewSummary(2, new BigDecimal("4.50")));
		}

		@Test
		@DisplayName("로그인 회원에게 게시 숙소의 상세와 찜 여부를 응답한다")
		void returnsDetailWithWishlistStateForMember() throws Exception {
			given(accommodationQueryService.getAccommodation(101L, MEMBER_ID))
				.willReturn(new PublicAccommodationDetail(snapshot(), true));

			mockMvc.perform(get(ACCOMMODATION, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.id").value(is(101)))
				.andExpect(jsonPath("$.data.check_in_time").value(is("15:00:00")))
				.andExpect(jsonPath("$.data.is_in_wishlist").value(is(true)))
				.andExpect(jsonPath("$.data.coordinate.latitude").isNumber())
				.andExpect(jsonPath("$.data.coordinate.latitude")
					.value(comparesEqualTo(new BigDecimal("37.5729")), BigDecimal.class))
				.andExpect(jsonPath("$.data.host.id").value(is(7)))
				.andExpect(jsonPath("$.data.amenities[0].type").value(is("WIFI")))
				.andExpect(jsonPath("$.data.images[0].id").value(is(301)))
				.andExpect(
					jsonPath("$.data.images[0].image_url").value(is("https://cdn.example.com/accommodation-301.png")))
				.andExpect(jsonPath("$.data.review_summary.average_rating").isNumber())
				.andExpect(jsonPath("$.data.review_summary.average_rating")
					.value(comparesEqualTo(new BigDecimal("4.5")), BigDecimal.class))
				.andDo(documentHandler(
					requestCookies(cookieWithName("SESSION_ID").optional()
						.description("선택. 로그인 응답으로 받은 세션 ID, 보내면 is_in_wishlist에 찜 여부 반영")),
					accommodationIdParameter(),
					successResponse(
						fieldWithPath("id").description("숙소 ID"),
						fieldWithPath("name").description("숙소 이름"),
						fieldWithPath("description").description("숙소 설명"),
						fieldWithPath("type").description("숙소 유형. ACCOMMODATION_TYPE 공통 코드"),
						fieldWithPath("base_price").description("1박 기본 요금(원)"),
						fieldWithPath("currency").optional().type(JsonFieldType.STRING)
							.description("저장된 통화. 미설정이면 null이며 예약 계산에서는 KRW 사용"),
						fieldWithPath("check_in_time").description("숙소 현지 체크인 시간(HH:mm:ss)"),
						fieldWithPath("check_out_time").description("숙소 현지 체크아웃 시간(HH:mm:ss)"),
						fieldWithPath("time_zone_id").description("주소에서 계산한 IANA 시간대. 체크인·체크아웃 시간의 기준"),
						fieldWithPath("is_in_wishlist")
							.description("로그인 회원의 위시리스트 중 하나라도 이 숙소를 저장했는지 여부. 비로그인이면 false"),
						fieldWithPath("address_summary.country").optional().type(JsonFieldType.STRING)
							.description("국가"),
						fieldWithPath("address_summary.state").optional().type(JsonFieldType.STRING)
							.description("시·도 또는 주"),
						fieldWithPath("address_summary.city").optional().type(JsonFieldType.STRING).description("도시"),
						fieldWithPath("address_summary.district").optional().type(JsonFieldType.STRING)
							.description("구·군"),
						fieldWithPath("coordinate.latitude").optional().type(JsonFieldType.NUMBER).description("위도"),
						fieldWithPath("coordinate.longitude").optional().type(JsonFieldType.NUMBER).description("경도"),
						fieldWithPath("host.id").description("호스트 회원 ID"),
						fieldWithPath("host.nickname").optional().type(JsonFieldType.STRING)
							.description("호스트 닉네임. 과거 데이터는 null"),
						fieldWithPath("host.thumbnail_image_url").optional().type(JsonFieldType.STRING)
							.description("호스트 프로필 이미지. 없으면 null"),
						fieldWithPath("policy.max_occupancy").optional().type(JsonFieldType.NUMBER)
							.description("최대 수용 인원"),
						fieldWithPath("policy.infant_occupancy").optional().type(JsonFieldType.NUMBER)
							.description("유아 수용 인원. 허용하지 않으면 0"),
						fieldWithPath("policy.pet_occupancy").optional().type(JsonFieldType.NUMBER)
							.description("반려동물 수용 수. 허용하지 않으면 0"),
						fieldWithPath("amenities[].type").description("편의시설 코드. AMENITY_TYPE 공통 코드"),
						fieldWithPath("amenities[].count").description("편의시설 개수"),
						fieldWithPath("images[].id").description("이미지 ID. 오름차순, 첫 이미지가 대표 이미지"),
						fieldWithPath("images[].image_url").description("이미지 주소"),
						fieldWithPath("review_summary.total_count").description("게시된 리뷰 수. 없으면 0"),
						fieldWithPath("review_summary.average_rating")
							.description("게시된 리뷰의 평균 평점(소수 둘째 자리까지 반올림). 리뷰가 없으면 0"))));
		}

		@Test
		@DisplayName("세션 쿠키가 없으면 회원 없이 조회해 찜 여부를 false로 응답한다")
		void returnsDetailForAnonymousVisitor() throws Exception {
			given(accommodationQueryService.getAccommodation(101L, null))
				.willReturn(new PublicAccommodationDetail(snapshot(), false));

			mockMvc.perform(get(ACCOMMODATION, 101))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value(is(101)))
				.andExpect(jsonPath("$.data.is_in_wishlist").value(is(false)));

			then(accommodationQueryService).should().getAccommodation(101L, null);
		}

		@Test
		@DisplayName("통화·주소 일부·좌표·호스트 프로필·인원 정책 값이 없으면 null로, 편의시설·이미지가 없으면 빈 배열로 응답한다")
		void writesMissingValuesAsNullAndEmptyArrays() throws Exception {
			given(accommodationQueryService.getAccommodation(101L, null))
				.willReturn(new PublicAccommodationDetail(new AccommodationDetailSnapshot(101L, "서울 하우스", "숙소 설명",
					"APARTMENT", 100000L, null, LocalTime.of(15, 0), LocalTime.of(11, 0), "Asia/Seoul",
					new AccommodationDetailSnapshot.AddressSummary(null, null, null, null),
					new AccommodationDetailSnapshot.Coordinate(null, null),
					new AccommodationDetailSnapshot.Host(7L, null, null),
					new AccommodationDetailSnapshot.Policy(null, null, null), List.of(), List.of(),
					new AccommodationDetailSnapshot.ReviewSummary(0, BigDecimal.ZERO)), false));

			mockMvc.perform(get(ACCOMMODATION, 101))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.currency").value(nullValue()))
				.andExpect(jsonPath("$.data.address_summary.country").value(nullValue()))
				.andExpect(jsonPath("$.data.address_summary.state").value(nullValue()))
				.andExpect(jsonPath("$.data.address_summary.city").value(nullValue()))
				.andExpect(jsonPath("$.data.address_summary.district").value(nullValue()))
				.andExpect(jsonPath("$.data.coordinate.latitude").value(nullValue()))
				.andExpect(jsonPath("$.data.coordinate.longitude").value(nullValue()))
				.andExpect(jsonPath("$.data.host.nickname").value(nullValue()))
				.andExpect(jsonPath("$.data.host.thumbnail_image_url").value(nullValue()))
				.andExpect(jsonPath("$.data.policy.max_occupancy").value(nullValue()))
				.andExpect(jsonPath("$.data.policy.infant_occupancy").value(nullValue()))
				.andExpect(jsonPath("$.data.policy.pet_occupancy").value(nullValue()))
				.andExpect(jsonPath("$.data.amenities").isArray())
				.andExpect(jsonPath("$.data.amenities").isEmpty())
				.andExpect(jsonPath("$.data.images").isArray())
				.andExpect(jsonPath("$.data.images").isEmpty())
				.andExpect(jsonPath("$.data.review_summary.total_count").value(is(0)))
				.andExpect(jsonPath("$.data.review_summary.average_rating").isNumber())
				.andExpect(jsonPath("$.data.review_summary.average_rating")
					.value(comparesEqualTo(BigDecimal.ZERO), BigDecimal.class));
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(get(ACCOMMODATION, "abc")), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 숫자가 아님");

			then(accommodationQueryService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("없거나 게시 상태가 아닌 숙소면 404(A001)로 응답한다")
		void rejectsUnavailableAccommodation() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(accommodationQueryService)
				.getAccommodation(101L,
					null);

			documentError(mockMvc.perform(get(ACCOMMODATION, 101)), ErrorType.ACCOMMODATION_NOT_FOUND,
				"숙소가 없거나 게시 상태가 아님(초안·게시 중단·삭제)");
		}
	}

	@Nested
	@DisplayName("예약 가능 정보 조회")
	class GetAccommodationAvailabilityTest {

		@Test
		@DisplayName("숙소 현지 오늘부터 3개월의 예약 기간 경계와 예약 불가 구간을 응답한다")
		void returnsBookingWindowAndUnavailableRanges() throws Exception {
			given(accommodationQueryService.getAccommodationAvailability(101L))
				.willReturn(new AccommodationAvailability(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-04-01"),
					List.of(new AccommodationAvailability.DateRange(LocalDate.parse("2027-01-10"),
						LocalDate.parse("2027-01-12")))));

			mockMvc.perform(get(AVAILABILITY, 101))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(is(true)))
				.andExpect(jsonPath("$.data.booking_window_start_inclusive").value(is("2027-01-01")))
				.andExpect(jsonPath("$.data.booking_window_end_exclusive").value(is("2027-04-01")))
				.andExpect(jsonPath("$.data.unavailable_ranges[0].start_date").value(is("2027-01-10")))
				.andExpect(jsonPath("$.data.unavailable_ranges[0].end_date_exclusive").value(is("2027-01-12")))
				.andDo(documentHandler(accommodationIdParameter(),
					successResponse(
						fieldWithPath("booking_window_start_inclusive")
							.description("예약 가능 기간의 첫 숙박 날짜(포함). 숙소 현지 오늘"),
						fieldWithPath("booking_window_end_exclusive")
							.description("예약 가능 기간의 종료 경계(제외). 시작일의 3개월 뒤, 이 날짜는 체크아웃 날짜로만 사용 가능"),
						fieldWithPath("unavailable_ranges[].start_date").description("예약 불가 구간의 첫 숙박 날짜(포함)"),
						fieldWithPath("unavailable_ranges[].end_date_exclusive")
							.description("예약 불가 구간의 종료 경계(제외). 이 날짜의 밤은 포함하지 않음"))));
		}

		@Test
		@DisplayName("점유된 날짜가 없으면 예약 불가 구간을 빈 배열로 응답한다")
		void returnsEmptyUnavailableRanges() throws Exception {
			given(accommodationQueryService.getAccommodationAvailability(101L))
				.willReturn(new AccommodationAvailability(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-04-01"),
					List.of()));

			mockMvc.perform(get(AVAILABILITY, 101))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.unavailable_ranges").isArray())
				.andExpect(jsonPath("$.data.unavailable_ranges").isEmpty());
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(get(AVAILABILITY, "abc")), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 숫자가 아님");

			then(accommodationQueryService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("없거나 게시 상태가 아닌 숙소면 404(A001)로 응답한다")
		void rejectsUnavailableAccommodation() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(accommodationQueryService)
				.getAccommodationAvailability(101L);

			documentError(mockMvc.perform(get(AVAILABILITY, 101)), ErrorType.ACCOMMODATION_NOT_FOUND,
				"숙소가 없거나 게시 상태가 아님");
		}

		@Test
		@DisplayName("조회 기간의 날짜 재고가 아직 준비되지 않았으면 503(R026)으로 응답한다")
		void rejectsWhenInventoryIsNotReady() throws Exception {
			willThrow(new ReservationInventoryNotReadyException()).given(accommodationQueryService)
				.getAccommodationAvailability(101L);

			documentError(mockMvc.perform(get(AVAILABILITY, 101)), ErrorType.RESERVATION_INVENTORY_NOT_READY,
				"조회 기간의 날짜 재고를 아직 준비하지 못함, 잠시 뒤 다시 조회");
		}
	}
}
