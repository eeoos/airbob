package kr.kro.airbob.core.api.controller.v1.search;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.comparesEqualTo;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;
import static org.springframework.restdocs.cookies.CookieDocumentation.cookieWithName;
import static org.springframework.restdocs.cookies.CookieDocumentation.requestCookies;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.restdocs.payload.JsonFieldType;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.search.AccommodationDocument;
import kr.kro.airbob.core.domain.search.AccommodationSearchCondition;
import kr.kro.airbob.core.domain.search.AccommodationSearchItem;
import kr.kro.airbob.core.domain.search.AccommodationSearchPage;
import kr.kro.airbob.core.domain.search.AccommodationSearchService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("숙소 검색 API")
class AccommodationSearchControllerTest extends ControllerDocsTest {

	private static final String SEARCH = "/api/v1/search/accommodations";
	private static final int PAGE_SIZE = 18;

	@Autowired
	private AccommodationSearchService accommodationSearchService;

	private static AccommodationSearchPage emptyPage() {
		return AccommodationSearchPage.empty(PageRequest.of(0, PAGE_SIZE));
	}

	static Stream<Arguments> invalidFilters() {
		return Stream.of(
			Arguments.of("100자를 넘는 목적지", "destination=" + "a".repeat(101)),
			Arguments.of("음수 최소 가격", "minPrice=-1"),
			Arguments.of("최대 가격보다 큰 최소 가격", "minPrice=100&maxPrice=99"),
			Arguments.of("음수 성인 수", "adultOccupancy=-1"),
			Arguments.of("음수 아동 수", "childOccupancy=-1"),
			Arguments.of("음수 유아 수", "infantOccupancy=-1"),
			Arguments.of("음수 반려동물 수", "petOccupancy=-1"),
			Arguments.of("체크인만 있음", "checkIn=2027-01-10"),
			Arguments.of("체크아웃만 있음", "checkOut=2027-01-12"),
			Arguments.of("체크인과 같은 체크아웃", "checkIn=2027-01-12&checkOut=2027-01-12"),
			Arguments.of("지도 좌표 일부만 있음", "topLeftLat=38"),
			Arguments.of("범위를 넘는 위도", "topLeftLat=91&topLeftLng=126&bottomRightLat=37&bottomRightLng=128"),
			Arguments.of("유한하지 않은 경도", "topLeftLat=38&topLeftLng=NaN&bottomRightLat=37&bottomRightLng=128"),
			Arguments.of("아래쪽보다 낮은 위쪽 위도", "topLeftLat=36&topLeftLng=126&bottomRightLat=37&bottomRightLng=128"));
	}

	static Stream<Arguments> unreadableFilters() {
		return Stream.of(
			Arguments.of("숫자가 아닌 최소 가격", "minPrice=not-a-number", "minPrice", "정수여야 합니다."),
			Arguments.of("32비트를 넘는 최소 가격", "minPrice=2147483648", "minPrice", "정수여야 합니다."),
			Arguments.of("없는 날짜", "checkIn=2027-02-30&checkOut=2027-03-01", "checkIn", "날짜(YYYY-MM-DD)여야 합니다."),
			Arguments.of("숫자가 아닌 지도 좌표", "topLeftLat=not-a-number", "topLeftLat", "숫자여야 합니다."));
	}

	@Test
	@DisplayName("로그인 회원의 검색 조건과 고정 크기 페이지로 검색해 결과와 페이지 정보를 응답한다")
	void returnsSearchResults() throws Exception {
		AccommodationDocument document = AccommodationDocument.builder().accommodationId(101L).name("서울 하우스")
			.thumbnailUrl("https://cdn.example.com/accommodation-301.png").type("APARTMENT").basePrice(150000L)
			.currency("KRW").country("대한민국").state("서울특별시").city("서울").district("종로구")
			.location(new AccommodationDocument.Location(37.5729, 126.9794)).averageRating(4.5).reviewCount(2).build();
		given(accommodationSearchService.getSearchResults(any(), any(), eq(MEMBER_ID)))
			.willReturn(new AccommodationSearchPage(List.of(new AccommodationSearchItem(document, true)), PAGE_SIZE, 0,
				1, 1L, false));

		mockMvc.perform(get(SEARCH).cookie(SESSION).param("destination", "서울").param("checkIn", "2027-01-10")
			.param("checkOut", "2027-01-12").param("minPrice", "100000").param("maxPrice", "200000")
			.param("adultOccupancy", "2").param("childOccupancy", "1").param("infantOccupancy", "1")
			.param("petOccupancy", "0").param("amenityTypes", "WIFI").param("accommodationTypes", "APARTMENT")
			.param("topLeftLat", "37.7").param("topLeftLng", "126.8").param("bottomRightLat", "37.4")
			.param("bottomRightLng", "127.2").param("page", "0").param("size", "18"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.result").value(is("SUCCESS")))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].id").value(is(101)))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].base_price").value(is(150000)))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].coordinate.latitude").isNumber())
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].coordinate.latitude")
				.value(comparesEqualTo(new BigDecimal("37.5729")), BigDecimal.class))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].review_summary.average_rating").isNumber())
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].review_summary.average_rating")
				.value(comparesEqualTo(new BigDecimal("4.5")), BigDecimal.class))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].is_in_wishlist").value(is(true)))
			.andExpect(jsonPath("$.data.page_info.page_size").value(is(PAGE_SIZE)))
			.andExpect(jsonPath("$.data.page_info.has_next").value(is(false)))
			.andDo(documentHandler(
				requestCookies(cookieWithName("SESSION_ID").optional()
					.description("선택. 로그인 응답으로 받은 세션 ID, 유효하면 is_in_wishlist에 찜 여부 반영")),
				queryParameters(
					parameterWithName("destination").optional().description(
						"목적지 텍스트, 최대 100자. 도시·구/군·도로·상세 주소·국가·숙소 이름·설명에서 검색, 공백만이면 생략과 같음. 목적지와 지도 좌표 4개가 모두 없으면 빈 결과"),
					parameterWithName("minPrice").optional()
						.description("1박 기본 가격 최솟값(포함). 0 이상의 32비트 정수, 통화 변환·할인·수수료 미반영"),
					parameterWithName("maxPrice").optional()
						.description("1박 기본 가격 최댓값(포함). 0 이상의 32비트 정수, minPrice 이상"),
					parameterWithName("checkIn").optional()
						.description("숙소 현지 체크인 날짜(YYYY-MM-DD). checkOut과 함께 입력"),
					parameterWithName("checkOut").optional().description(
						"숙소 현지 체크아웃 날짜(YYYY-MM-DD). checkIn보다 뒤, 체크아웃 날은 숙박일이 아님. 날짜를 모두 생략하면 예약 가능 여부로 거르지 않음"),
					parameterWithName("adultOccupancy").optional()
						.description("성인 수. 0 이상, 생략하거나 0이면 1명, 성인 + 아동을 최대 수용 인원과 비교"),
					parameterWithName("childOccupancy").optional().description("아동 수. 0 이상, 생략하면 0명"),
					parameterWithName("infantOccupancy").optional()
						.description("유아 수. 0 이상, 생략하면 0명, 유아 수용 인원과 따로 비교"),
					parameterWithName("petOccupancy").optional()
						.description("반려동물 수. 0 이상, 생략하면 0, 반려동물 수용 수와 따로 비교"),
					parameterWithName("amenityTypes").optional().description("미지원. 입력해도 검색 조건에 반영되지 않음"),
					parameterWithName("accommodationTypes").optional().description("미지원. 입력해도 검색 조건에 반영되지 않음"),
					parameterWithName("topLeftLat").optional()
						.description("지도 좌상단 위도. -90~90, 지도 좌표 4개를 함께 입력, bottomRightLat 이상"),
					parameterWithName("topLeftLng").optional()
						.description("지도 좌상단 경도. -180~180, 날짜 변경선을 지나는 범위에서는 bottomRightLng보다 클 수 있음"),
					parameterWithName("bottomRightLat").optional().description("지도 우하단 위도. -90~90, topLeftLat 이하"),
					parameterWithName("bottomRightLng").optional().description("지도 우하단 경도. -180~180, 유한한 숫자"),
					parameterWithName("page").optional()
						.description(
							"0부터 시작하는 페이지. 기본 0, 음수나 32비트 정수로 해석할 수 없는 값(2147483648 등)은 0, 32비트 정수로 읽은 값이 14를 넘으면 14"),
					parameterWithName("size").optional().description("입력과 관계없이 18")),
				successResponse(
					fieldWithPath("stay_search_result_listing[].id").description("숙소 ID"),
					fieldWithPath("stay_search_result_listing[].name").optional().type(JsonFieldType.STRING)
						.description("색인의 숙소 이름. 과거 데이터는 null"),
					fieldWithPath("stay_search_result_listing[].accommodation_thumbnail_url").optional()
						.type(JsonFieldType.STRING).description("색인의 대표 사진 주소. 없으면 null"),
					fieldWithPath("stay_search_result_listing[].type").optional().type(JsonFieldType.STRING)
						.description("색인의 숙소 유형 코드. 과거 데이터는 null"),
					fieldWithPath("stay_search_result_listing[].base_price").optional().type(JsonFieldType.NUMBER)
						.description("색인의 1박 기본 가격. 할인·수수료·숙박일 수를 반영한 총액이 아님, 과거 데이터는 null"),
					fieldWithPath("stay_search_result_listing[].currency").optional().type(JsonFieldType.STRING)
						.description("기본 가격의 통화. 과거 데이터는 null"),
					fieldWithPath("stay_search_result_listing[].address_summary.country").optional()
						.type(JsonFieldType.STRING).description("국가. 색인에 없으면 null"),
					fieldWithPath("stay_search_result_listing[].address_summary.state").optional()
						.type(JsonFieldType.STRING).description("시·도 또는 주"),
					fieldWithPath("stay_search_result_listing[].address_summary.city").optional()
						.type(JsonFieldType.STRING).description("도시"),
					fieldWithPath("stay_search_result_listing[].address_summary.district").optional()
						.type(JsonFieldType.STRING).description("구·군"),
					fieldWithPath("stay_search_result_listing[].coordinate.latitude").optional()
						.type(JsonFieldType.NUMBER).description("위도. 위치가 없으면 null"),
					fieldWithPath("stay_search_result_listing[].coordinate.longitude").optional()
						.type(JsonFieldType.NUMBER).description("경도. 위치가 없으면 null"),
					fieldWithPath("stay_search_result_listing[].review_summary.total_count")
						.description("색인의 리뷰 수. 없으면 0"),
					fieldWithPath("stay_search_result_listing[].review_summary.average_rating")
						.description("색인의 평균 평점. 없으면 0"),
					fieldWithPath("stay_search_result_listing[].is_in_wishlist")
						.description("본인의 활성 위시리스트 중 하나라도 이 숙소를 포함하는지 여부. 유효한 세션이 없으면 false"),
					fieldWithPath("page_info.page_size").description("페이지 크기. 항상 18"),
					fieldWithPath("page_info.current_page").description("보정된 현재 페이지. 0~14"),
					fieldWithPath("page_info.total_pages")
						.description("total_elements로 계산한 페이지 수. 접근할 수 있는 15페이지보다 클 수 있음"),
					fieldWithPath("page_info.total_elements").description(
						"검색에서 확인한 전체 일치 건수. 현재 페이지가 비어도 유지, 10,000건을 넘으면 하한값일 수 있음"),
					fieldWithPath("page_info.is_first").description("현재 페이지가 0인지 여부"),
					fieldWithPath("page_info.is_last").description("더 조회할 페이지가 없는지 여부. 14페이지에서는 항상 true"),
					fieldWithPath("page_info.has_next")
						.description("다음 페이지를 요청할 수 있는지 여부. 14페이지에서는 항상 false, 다음 요청 판단에 사용"),
					fieldWithPath("page_info.has_previous").description("현재 페이지가 0보다 큰지 여부"))));

		then(accommodationSearchService).should().getSearchResults(
			new AccommodationSearchCondition("서울", 100000, 200000, LocalDate.parse("2027-01-10"),
				LocalDate.parse("2027-01-12"), 2, 1, 1, 0, List.of("WIFI"), List.of("APARTMENT"),
				new AccommodationSearchCondition.MapArea(37.7, 126.8, 37.4, 127.2)),
			PageRequest.of(0, PAGE_SIZE), MEMBER_ID);
	}

	@Test
	@DisplayName("모든 필터와 지도 범위를 검색 조건으로 넘기고 쿼리의 memberId는 무시한다")
	void bindsEveryFilterAndIgnoresMemberIdQuery() throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), any())).willReturn(emptyPage());

		mockMvc.perform(get(SEARCH).param("destination", "서울").param("checkIn", "2027-01-10")
			.param("checkOut", "2027-01-12").param("minPrice", "0").param("maxPrice", "200000")
			.param("adultOccupancy", "2").param("childOccupancy", "1").param("infantOccupancy", "1")
			.param("petOccupancy", "1").param("amenityTypes", "WIFI", "PARKING").param("accommodationTypes", "APT")
			.param("topLeftLat", "38").param("topLeftLng", "126").param("bottomRightLat", "37")
			.param("bottomRightLng", "128").param("memberId", "999"))
			.andExpect(status().isOk());

		then(accommodationSearchService).should().getSearchResults(
			new AccommodationSearchCondition("서울", 0, 200000, LocalDate.parse("2027-01-10"),
				LocalDate.parse("2027-01-12"), 2, 1, 1, 1, List.of("WIFI", "PARKING"), List.of("APT"),
				new AccommodationSearchCondition.MapArea(38, 126, 37, 128)),
			PageRequest.of(0, PAGE_SIZE), null);
	}

	@Test
	@DisplayName("유효한 세션이면 쿼리의 memberId와 관계없이 세션 회원으로, 세션이 없거나 만료됐으면 회원 없이 검색한다")
	void passesSessionMemberOrNull() throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), any())).willReturn(emptyPage());

		mockMvc.perform(get(SEARCH).cookie(SESSION).param("memberId", "999")).andExpect(status().isOk());
		mockMvc.perform(get(SEARCH)).andExpect(status().isOk());
		mockMvc.perform(get(SEARCH).cookie(new Cookie("SESSION_ID", "expired-session"))).andExpect(status().isOk());

		then(accommodationSearchService).should().getSearchResults(any(), any(), eq(MEMBER_ID));
		then(accommodationSearchService).should(times(2)).getSearchResults(any(), any(), isNull());
	}

	@ParameterizedTest(name = "page={0}, size={1} → page {2}")
	@CsvSource({"-1, 0, 0", "invalid, invalid, 0", "15, 100, 14", "2147483647, 1, 14", "2147483648, 1, 0", "2, 18, 2"})
	@DisplayName("page는 0~14로 보정하고 size는 18로 고정한다")
	void normalizesPageAndFixesSize(String page, String size, int expectedPage) throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), any())).willReturn(emptyPage());

		mockMvc.perform(get(SEARCH).param("page", page).param("size", size).param("sort", "basePrice,asc"))
			.andExpect(status().isOk());

		then(accommodationSearchService).should().getSearchResults(any(),
			argThat(pageable -> pageable.getPageNumber() == expectedPage && pageable.getPageSize() == PAGE_SIZE),
			isNull());
	}

	@ParameterizedTest(name = "page={0} → page {1}")
	@CsvSource({"0x2, 0", "'1 2', 0", "' 2', 0", "'2 ', 0", "+2, 2", "\uFF12, 2"})
	@DisplayName("page는 경로·쿼리 정수와 따로 읽어 정수로 읽지 못하는 표기는 거절하지 않고 0쪽으로 본다")
	void readsUnparsablePageAsFirstPage(String page, int expectedPage) throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), any())).willReturn(emptyPage());

		mockMvc.perform(get(SEARCH).queryParam("page", page)).andExpect(status().isOk());

		then(accommodationSearchService).should().getSearchResults(any(),
			argThat(pageable -> pageable.getPageNumber() == expectedPage), isNull());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidFilters")
	@DisplayName("목적지 길이·가격·인원·날짜·지도 좌표가 맞지 않으면 검색 없이 400(C001)으로 거절한다")
	void rejectsInvalidFilters(String label, String query) throws Exception {
		documentError(mockMvc.perform(get(SEARCH + "?" + query)), ErrorType.INVALID_INPUT_VALUE,
			"100자를 넘는 목적지, 음수 가격·인원, 최소 가격 > 최대 가격, 날짜 한쪽만 있음·체크아웃이 체크인 이후가 아님, 지도 좌표 일부만 있음·범위 밖·유한하지 않음·위쪽 위도 < 아래쪽 위도");

		then(accommodationSearchService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("unreadableFilters")
	@DisplayName("가격·인원·날짜·지도 좌표를 그 형으로 읽지 못하면 검색 없이 400(C004)과 쿼리 이름·기대한 형으로 거절한다")
	void rejectsUnreadableFilters(String label, String query, String field, String reason) throws Exception {
		documentError(mockMvc.perform(get(SEARCH + "?" + query))
			.andExpect(jsonPath("$.error.data.length()").value(is(1)))
			.andExpect(jsonPath("$.error.data[0].field").value(is(field)))
			.andExpect(jsonPath("$.error.data[0].reason").value(is(reason))), ErrorType.INVALID_TYPE_VALUE,
			"숫자·날짜 해석 실패(32비트를 넘는 가격·인원, 없는 날짜 포함), error.data에 그 쿼리 이름");

		then(accommodationSearchService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "Accept-Language {0}: {1}~{2}")
	@CsvSource({"en-US, 1/2/27, 1/3/27", "de-DE, 02.01.27, 03.01.27"})
	@DisplayName("검색 날짜는 요청 지역과 관계없이 YYYY-MM-DD만 받고 지역의 짧은 날짜 형식은 400(C004)으로 거절한다")
	void rejectsLocalizedShortDates(String languageTag, String checkIn, String checkOut) throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), any())).willReturn(emptyPage());

		mockMvc.perform(get(SEARCH).header("Accept-Language", languageTag).param("checkIn", checkIn)
			.param("checkOut", checkOut))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is("C004")));

		then(accommodationSearchService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"amenityTypes[300]", "accommodationTypes[300]", "amenityTypes[0]"})
	@DisplayName("목록 조건의 인덱스 표기 쿼리 이름은 500 없이 무시하고 선언한 쿼리 이름만 검색 조건으로 받는다")
	void ignoresIndexedListQueryNames(String name) throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), any())).willReturn(emptyPage());

		mockMvc.perform(get(SEARCH).param(name, "WIFI")).andExpect(status().isOk());

		then(accommodationSearchService).should().getSearchResults(noCondition(), PageRequest.of(0, PAGE_SIZE), null);
	}

	@Test
	@DisplayName("검색 조건은 쿼리로만 받고 같은 이름의 HTTP 헤더는 검색 조건으로 쓰지 않는다")
	void ignoresSearchConditionsInHeaders() throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), any())).willReturn(emptyPage());

		mockMvc.perform(get(SEARCH).header("destination", "Seoul").header("minPrice", "100")
			.header("adultOccupancy", "2").header("amenityTypes", "WIFI").header("topLeftLat", "38")
			.header("topLeftLng", "126").header("bottomRightLat", "37").header("bottomRightLng", "128"))
			.andExpect(status().isOk());

		then(accommodationSearchService).should().getSearchResults(noCondition(), PageRequest.of(0, PAGE_SIZE), null);
	}

	private static AccommodationSearchCondition noCondition() {
		return new AccommodationSearchCondition(null, null, null, null, null, null, null, null, null, null, null, null);
	}

	@Test
	@DisplayName("숫자로 바꿀 수 없는 필터는 거절 값과 변환 메시지 없이 기대한 형을 사유로 응답하고 함께 어긴 검증은 담지 않는다")
	void rejectsUnconvertibleFilterWithoutEchoingIt() throws Exception {
		mockMvc.perform(get(SEARCH).param("minPrice", "not-a-number").param("maxPrice", "-1"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is("C004")))
			.andExpect(jsonPath("$.error.data.length()").value(is(1)))
			.andExpect(jsonPath("$.error.data[0].field").value(is("minPrice")))
			.andExpect(jsonPath("$.error.data[0].reason").value(is("정수여야 합니다.")))
			.andExpect(content().string(not(containsString("not-a-number"))));
	}

	@Test
	@DisplayName("색인에 값이 없는 숙소는 null과 0건·0점 리뷰 요약으로 응답한다")
	void writesMissingIndexedValuesAsNull() throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), isNull()))
			.willReturn(new AccommodationSearchPage(
				List.of(
					new AccommodationSearchItem(AccommodationDocument.builder().accommodationId(101L).build(), false)),
				PAGE_SIZE, 0, 1, 1L, false));

		mockMvc.perform(get(SEARCH).param("destination", "서울"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].name").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].accommodation_thumbnail_url").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].type").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].base_price").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].currency").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].address_summary.country").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].address_summary.state").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].address_summary.city").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].address_summary.district").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].coordinate.latitude").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].coordinate.longitude").value(nullValue()))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].review_summary.total_count").value(is(0)))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].review_summary.average_rating").isNumber())
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].review_summary.average_rating")
				.value(comparesEqualTo(BigDecimal.ZERO), BigDecimal.class))
			.andExpect(jsonPath("$.data.stay_search_result_listing[0].is_in_wishlist").value(is(false)))
			.andExpect(jsonPath("$.data.page_info.is_first").value(is(true)))
			.andExpect(jsonPath("$.data.page_info.is_last").value(is(true)));
	}

	@Test
	@DisplayName("일치하는 숙소가 없으면 빈 배열과 0건 페이지 정보를 응답한다")
	void returnsEmptyPage() throws Exception {
		given(accommodationSearchService.getSearchResults(any(), any(), isNull())).willReturn(emptyPage());

		mockMvc.perform(get(SEARCH))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.result").value(is("SUCCESS")))
			.andExpect(jsonPath("$.data.stay_search_result_listing").isArray())
			.andExpect(jsonPath("$.data.stay_search_result_listing").isEmpty())
			.andExpect(jsonPath("$.data.page_info.page_size").value(is(PAGE_SIZE)))
			.andExpect(jsonPath("$.data.page_info.current_page").value(is(0)))
			.andExpect(jsonPath("$.data.page_info.total_pages").value(is(0)))
			.andExpect(jsonPath("$.data.page_info.total_elements").value(is(0)))
			.andExpect(jsonPath("$.data.page_info.has_next").value(is(false)))
			.andExpect(jsonPath("$.data.page_info.has_previous").value(is(false)));
	}

	@Test
	@DisplayName("검색 엔진에 연결하지 못하면 Retry-After 없이 503(SE001)으로 응답한다")
	void rejectsWhenSearchIsUnavailable() throws Exception {
		willThrow(new CoreException(ErrorType.SEARCH_UNAVAILABLE, new IOException("synthetic unavailable")))
			.given(accommodationSearchService).getSearchResults(any(), any(), isNull());

		documentError(mockMvc.perform(get(SEARCH).param("destination", "서울"))
			.andExpect(header().doesNotExist("Retry-After")), ErrorType.SEARCH_UNAVAILABLE,
			"검색 엔진 연결·검색 처리 실패. 빈 결과와 구분, Retry-After 헤더 없음");
	}
}
