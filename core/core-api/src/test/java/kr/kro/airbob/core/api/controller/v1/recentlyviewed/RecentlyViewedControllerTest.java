package kr.kro.airbob.core.api.controller.v1.recentlyviewed;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.comparesEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.PathParametersSnippet;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.RecentlyViewedAccommodationProjection;
import kr.kro.airbob.core.domain.recentlyviewed.RecentlyViewedAccommodation;
import kr.kro.airbob.core.domain.recentlyviewed.RecentlyViewedService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("최근 본 숙소 API")
class RecentlyViewedControllerTest extends ControllerDocsTest {

	private static final String RECENTLY_VIEWED = "/api/v1/members/recently-viewed";
	private static final String ITEM = RECENTLY_VIEWED + "/{accommodationId}";

	@Autowired
	private RecentlyViewedService recentlyViewedService;

	private static PathParametersSnippet accommodationIdParameter(String purpose, String check) {
		return pathParameters(parameterWithName("accommodationId")
			.description(purpose + " 숙소 ID. 기록 ID나 위시리스트 연결 ID가 아님, " + check));
	}

	@Nested
	@DisplayName("최근 본 숙소 기록")
	class AddRecentlyViewedTest {

		@Test
		@DisplayName("세션 회원의 기록에 숙소를 남기고 data를 null로 응답한다")
		void recordsAccommodation() throws Exception {
			mockMvc.perform(post(ITEM, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), accommodationIdParameter("기록할", "게시 숙소가 아니면 404(A001)"),
					emptySuccessResponse()));

			then(recentlyViewedService).should().addRecentlyViewed(101L, MEMBER_ID);
		}

		@Test
		@DisplayName("쿼리의 memberId는 무시하고 세션 회원의 기록에 남긴다")
		void ignoresMemberIdQuery() throws Exception {
			mockMvc.perform(post(ITEM, 999).cookie(SESSION).param("memberId", "777"))
				.andExpect(status().isOk());

			then(recentlyViewedService).should().addRecentlyViewed(999L, MEMBER_ID);
		}

		@Test
		@DisplayName("본문이 없는 API라 본문의 member_id는 통째로 무시하고 세션 회원의 기록에 남긴다")
		void ignoresMemberIdInBody() throws Exception {
			mockMvc.perform(post(ITEM, 999).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"member_id\":777}"))
				.andExpect(status().isOk());

			then(recentlyViewedService).should().addRecentlyViewed(999L, MEMBER_ID);
		}

		@ParameterizedTest
		@ValueSource(strings = {"invalid", "9223372036854775808"})
		@DisplayName("숙소 ID가 64비트 정수가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId(String accommodationId) throws Exception {
			documentError(mockMvc.perform(post(ITEM, accommodationId).cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 64비트 정수가 아님");

			then(recentlyViewedService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("게시 숙소가 아니면 서비스의 404(A001)로 응답한다")
		void answersNotFoundForAccommodationThatIsNotPublished() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(recentlyViewedService)
				.addRecentlyViewed(0L, MEMBER_ID);

			documentError(mockMvc.perform(post(ITEM, 0).cookie(SESSION)), ErrorType.ACCOMMODATION_NOT_FOUND,
				"숙소가 없거나 게시 상태가 아님(0 이하 ID 포함)");
		}
	}

	@Nested
	@DisplayName("최근 본 숙소 삭제")
	class RemoveRecentlyViewedTest {

		@Test
		@DisplayName("세션 회원의 기록에서 숙소를 지우고 data를 null로 응답한다")
		void removesAccommodation() throws Exception {
			mockMvc.perform(delete(ITEM, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), accommodationIdParameter("지울", "숙소의 존재·공개 여부는 확인하지 않음"),
					emptySuccessResponse()));

			then(recentlyViewedService).should().removeRecentlyViewed(101L, MEMBER_ID);
		}

		@Test
		@DisplayName("쿼리의 memberId는 무시하고 세션 회원의 기록에서 지운다")
		void ignoresMemberIdQuery() throws Exception {
			mockMvc.perform(delete(ITEM, 999).cookie(SESSION).param("memberId", "777"))
				.andExpect(status().isOk());

			then(recentlyViewedService).should().removeRecentlyViewed(999L, MEMBER_ID);
		}

		@Test
		@DisplayName("0 이하 숙소 ID도 확인 없이 서비스에 넘겨 200으로 응답한다")
		void passesNonPositiveIdWithoutCheck() throws Exception {
			mockMvc.perform(delete(ITEM, 0).cookie(SESSION))
				.andExpect(status().isOk());

			then(recentlyViewedService).should().removeRecentlyViewed(0L, MEMBER_ID);
		}

		@ParameterizedTest
		@ValueSource(strings = {"invalid", "9223372036854775808"})
		@DisplayName("숙소 ID가 64비트 정수가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId(String accommodationId) throws Exception {
			documentError(mockMvc.perform(delete(ITEM, accommodationId).cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 64비트 정수가 아님");

			then(recentlyViewedService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("최근 본 숙소 조회")
	class GetRecentlyViewedTest {

		@Test
		@DisplayName("세션 회원이 기록한 공개 숙소를 받은 순서대로 현재 값과 UTC 기록 시각으로 응답하고 과거 숙소의 빈 값은 null과 0건·0점으로 응답한다")
		void returnsRecentlyViewedAccommodations() throws Exception {
			given(recentlyViewedService.getRecentlyViewed(MEMBER_ID)).willReturn(List.of(
				new RecentlyViewedAccommodation(Instant.parse("2027-01-10T02:00:00.123Z"),
					new RecentlyViewedAccommodationProjection(101L, AccommodationStatus.PUBLISHED, "서울 하우스",
						"https://cdn.example.com/accommodation-301.png", "대한민국", "서울특별시", "서울", "종로구", 2,
						new BigDecimal("4.50")),
					true),
				new RecentlyViewedAccommodation(Instant.parse("2027-01-09T00:00:00Z"),
					new RecentlyViewedAccommodationProjection(102L, AccommodationStatus.PUBLISHED, null, null, null,
						null, null, null, null, null),
					false)));

			mockMvc.perform(get(RECENTLY_VIEWED).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.total_count").value(is(2)))
				.andExpect(jsonPath("$.data.accommodations[0].viewed_at").value(is("2027-01-10T02:00:00.123Z")))
				.andExpect(jsonPath("$.data.accommodations[0].accommodation_id").value(is(101)))
				.andExpect(jsonPath("$.data.accommodations[0].review_summary.total_count").value(is(2)))
				.andExpect(jsonPath("$.data.accommodations[0].review_summary.average_rating").isNumber())
				.andExpect(jsonPath("$.data.accommodations[0].review_summary.average_rating")
					.value(comparesEqualTo(new BigDecimal("4.5")), BigDecimal.class))
				.andExpect(jsonPath("$.data.accommodations[0].is_in_wishlist").value(is(true)))
				.andExpect(jsonPath("$.data.accommodations[1].accommodation_id").value(is(102)))
				.andExpect(jsonPath("$.data.accommodations[1].viewed_at").value(is("2027-01-09T00:00:00Z")))
				.andExpect(jsonPath("$.data.accommodations[1].accommodation_name").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].thumbnail_url").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].address_summary.country").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].address_summary.state").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].address_summary.city").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].address_summary.district").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].review_summary.total_count").value(is(0)))
				.andExpect(jsonPath("$.data.accommodations[1].review_summary.average_rating").isNumber())
				.andExpect(jsonPath("$.data.accommodations[1].review_summary.average_rating")
					.value(comparesEqualTo(BigDecimal.ZERO), BigDecimal.class))
				.andExpect(jsonPath("$.data.accommodations[1].is_in_wishlist").value(is(false)))
				.andDo(documentHandler(sessionCookie(),
					successResponse(
						fieldWithPath("accommodations[].viewed_at")
							.description("이 회원이 마지막으로 기록한 서버 UTC 시각(밀리초). 다시 기록하면 갱신, 조회로는 바뀌지 않음"),
						fieldWithPath("accommodations[].accommodation_id").description("숙소 ID. 상세 조회와 기록 삭제에 사용"),
						fieldWithPath("accommodations[].accommodation_name").optional().type(JsonFieldType.STRING)
							.description("현재 숙소 이름. 과거 데이터는 null"),
						fieldWithPath("accommodations[].thumbnail_url").optional().type(JsonFieldType.STRING)
							.description("현재 대표 사진 주소. 없으면 null"),
						fieldWithPath("accommodations[].address_summary.country").optional().type(JsonFieldType.STRING)
							.description("현재 주소의 국가. 주소가 없는 과거 숙소는 null"),
						fieldWithPath("accommodations[].address_summary.state").optional().type(JsonFieldType.STRING)
							.description("시·도 또는 주"),
						fieldWithPath("accommodations[].address_summary.city").optional().type(JsonFieldType.STRING)
							.description("도시"),
						fieldWithPath("accommodations[].address_summary.district").optional().type(JsonFieldType.STRING)
							.description("구·군"),
						fieldWithPath("accommodations[].review_summary.total_count").description("현재 게시된 리뷰 수. 없으면 0"),
						fieldWithPath("accommodations[].review_summary.average_rating")
							.description("현재 평균 평점(소수 둘째 자리까지 반올림). 리뷰가 없으면 0"),
						fieldWithPath("accommodations[].is_in_wishlist")
							.description("본인의 활성 위시리스트 중 하나라도 이 숙소를 포함하는지 여부"),
						fieldWithPath("total_count")
							.description("이번 accommodations 배열의 길이. 숨긴(게시 중단) 기록과 지운 기록은 세지 않음, 최대 100"))));
		}

		@Test
		@DisplayName("쿼리의 memberId는 무시하고 세션 회원의 기록을 응답한다")
		void ignoresMemberIdQuery() throws Exception {
			given(recentlyViewedService.getRecentlyViewed(MEMBER_ID)).willReturn(List.of());

			mockMvc.perform(get(RECENTLY_VIEWED).cookie(SESSION).param("memberId", "777"))
				.andExpect(status().isOk());

			then(recentlyViewedService).should().getRecentlyViewed(MEMBER_ID);
		}

		@Test
		@DisplayName("표시할 기록이 없으면 빈 배열과 0을 응답한다")
		void returnsEmptyHistory() throws Exception {
			given(recentlyViewedService.getRecentlyViewed(MEMBER_ID)).willReturn(List.of());

			mockMvc.perform(get(RECENTLY_VIEWED).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(
					content().json(
						"{\"result\":\"SUCCESS\",\"data\":{\"accommodations\":[],\"total_count\":0},\"error\":null}",
						true));
		}
	}

	@Nested
	@DisplayName("최근 본 숙소 저장소 장애")
	class StoreFailureTest {

		@Test
		@DisplayName("기록 저장소 명령이 제한 시간을 넘기거나 실패하면 기록·조회·삭제 모두 500(C003)이다")
		void answersInternalServerErrorOnStoreFailure() throws Exception {
			willThrow(new QueryTimeoutException("recently viewed store timed out")).given(recentlyViewedService)
				.addRecentlyViewed(101L, MEMBER_ID);
			willThrow(new QueryTimeoutException("recently viewed store timed out")).given(recentlyViewedService)
				.getRecentlyViewed(MEMBER_ID);
			willThrow(new RedisConnectionFailureException("recently viewed store down")).given(recentlyViewedService)
				.removeRecentlyViewed(101L, MEMBER_ID);

			for (var request : List.of(post(ITEM, 101), get(RECENTLY_VIEWED), delete(ITEM, 101))) {
				mockMvc.perform(request.cookie(SESSION))
					.andExpect(status().isInternalServerError())
					.andExpect(jsonPath("$.error.code").value(is(ErrorType.INTERNAL_SERVER_ERROR.getCode().name())));
			}
		}
	}
}
