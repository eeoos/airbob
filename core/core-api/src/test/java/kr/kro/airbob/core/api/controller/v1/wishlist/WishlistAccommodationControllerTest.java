package kr.kro.airbob.core.api.controller.v1.wishlist;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;

import com.fasterxml.jackson.databind.ObjectMapper;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.accommodation.AccommodationNotFoundException;
import kr.kro.airbob.core.domain.wishlist.WishlistAccessDeniedException;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationAccessDeniedException;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationDuplicateException;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationItem;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationPage;
import kr.kro.airbob.core.domain.wishlist.WishlistMembership;
import kr.kro.airbob.core.domain.wishlist.WishlistNotFoundException;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorCode;

@DisplayName("위시리스트 숙소 API")
class WishlistAccommodationControllerTest extends ControllerDocsTest {

	private static final String MEMBERSHIP = "/api/v1/members/wishlists/membership";
	private static final String ITEMS = "/api/v1/members/wishlists/accommodations/{id}";
	private static final String INVALID_MEMOS = "kr.kro.airbob.core.api.controller.v1.wishlist.WishlistAccommodationControllerTest#invalidMemos";

	@Autowired
	private WishlistService wishlistService;

	@Autowired
	private ObjectMapper objectMapper;

	static Stream<String> invalidMemos() {
		return Stream.of("{}", "{\"memo\":null}", "{\"memo\":\"\"}", "{\"memo\":\"   \"}",
			"{\"memo\":\"" + "나".repeat(1025) + "\"}");
	}

	private static String toMemoJson(String memo) {
		return "{\"memo\":\"" + memo + "\"}";
	}

	@Nested
	@DisplayName("숙소 저장 여부 조회")
	class GetMembershipTest {

		static Stream<WishlistMembership> memberships() {
			return Stream.of(new WishlistMembership(true, true, true), new WishlistMembership(true, false, true),
				new WishlistMembership(false, null, false));
		}

		@Test
		@DisplayName("숙소가 내 목록 어딘가에 있는지와 지정한 목록에 있는지를 응답한다")
		void returnsMembershipOfAccommodation() throws Exception {
			given(wishlistService.getMembership(MEMBER_ID, 101L, 42L)).willReturn(new WishlistMembership(true, false,
				true));

			mockMvc.perform(get(MEMBERSHIP).cookie(SESSION).param("accommodationId", "101").param("wishlistId", "42"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.is_in_any_wishlist").value(true))
				.andExpect(jsonPath("$.data.target_wishlist_contains").value(false))
				.andExpect(jsonPath("$.data.target_wishlist_found").value(true))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(
						parameterWithName("accommodationId").description("저장 여부를 확인할 숙소 ID. 숙소의 존재와 공개 상태는 미확인"),
						parameterWithName("wishlistId").optional().description("포함 여부를 함께 확인할 내 목록 ID")),
					successResponse(
						fieldWithPath("is_in_any_wishlist").description("내 활성 목록 중 하나라도 이 숙소를 저장했는지 여부"),
						fieldWithPath("target_wishlist_contains").optional().type(JsonFieldType.BOOLEAN)
							.description("wishlistId 목록에 이 숙소가 있는지 여부. wishlistId를 생략했거나 내 활성 목록이 아니면 null"),
						fieldWithPath("target_wishlist_found")
							.description("wishlistId가 내 활성 목록인지 여부. 생략했거나 없거나 삭제됐거나 다른 회원의 목록이면 false"))));
		}

		@ParameterizedTest
		@MethodSource("memberships")
		@DisplayName("서비스가 돌려준 저장 상태를 그대로 응답한다")
		void writesMembershipAsReturned(WishlistMembership membership) throws Exception {
			given(wishlistService.getMembership(MEMBER_ID, 101L, 42L)).willReturn(membership);

			mockMvc.perform(get(MEMBERSHIP).cookie(SESSION).param("accommodationId", "101").param("wishlistId", "42"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.is_in_any_wishlist").value(membership.inAnyWishlist()))
				.andExpect(
					jsonPath("$.data.target_wishlist_contains").value(equalTo(membership.targetWishlistContains())))
				.andExpect(jsonPath("$.data.target_wishlist_found").value(membership.targetWishlistFound()));
		}

		@Test
		@DisplayName("wishlistId를 생략하면 null로 넘기고 지정 목록 포함 여부를 null로 응답한다")
		void acceptsOmittedWishlist() throws Exception {
			given(wishlistService.getMembership(MEMBER_ID, 101L, null)).willReturn(new WishlistMembership(true, null,
				false));

			mockMvc.perform(get(MEMBERSHIP).cookie(SESSION).param("accommodationId", "101"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.is_in_any_wishlist").value(true))
				.andExpect(jsonPath("$.data.target_wishlist_contains").value(nullValue()))
				.andExpect(jsonPath("$.data.target_wishlist_found").value(false));
		}

		@Test
		@DisplayName("요청의 memberId 대신 세션 회원으로 조회한다")
		void usesSessionMemberInsteadOfRequestedMemberId() throws Exception {
			given(wishlistService.getMembership(MEMBER_ID, 101L, 42L)).willReturn(new WishlistMembership(true, false,
				true));

			mockMvc.perform(get(MEMBERSHIP).cookie(SESSION)
				.param("accommodationId", "101")
				.param("wishlistId", "42")
				.param("memberId", "999"))
				.andExpect(status().isOk());

			then(wishlistService).should().getMembership(MEMBER_ID, 101L, 42L);
			then(wishlistService).shouldHaveNoMoreInteractions();
		}

		@Test
		@DisplayName("accommodationId가 없으면 400(C001)으로 거절한다")
		void rejectsMissingAccommodationId() throws Exception {
			documentError(mockMvc.perform(get(MEMBERSHIP).cookie(SESSION)), ErrorCode.INVALID_INPUT_VALUE,
				"accommodationId 누락");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "accommodationId={0}, wishlistId={1}")
		@CsvSource({"abc, 42", "101, abc"})
		@DisplayName("accommodationId나 wishlistId가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId(String accommodationId, String wishlistId) throws Exception {
			documentError(mockMvc.perform(get(MEMBERSHIP).cookie(SESSION)
				.param("accommodationId", accommodationId)
				.param("wishlistId", wishlistId)), ErrorCode.INVALID_TYPE_VALUE, "accommodationId나 wishlistId가 숫자가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("위시리스트에 숙소 추가")
	class CreateWishlistAccommodationTest {

		static Stream<Arguments> creationErrors() {
			return Stream.of(
				Arguments.of(new WishlistNotFoundException(), "목록이 없거나 삭제됨"),
				Arguments.of(new WishlistAccessDeniedException(), "다른 회원의 목록"),
				Arguments.of(new WishlistAccommodationDuplicateException(), "같은 목록에 이미 저장한 숙소(동시 요청 포함)"),
				Arguments.of(new AccommodationNotFoundException(), "숙소가 없거나 공개 상태가 아님"));
		}

		@Test
		@DisplayName("본인 목록에 숙소를 추가하고 200과 숙소 연결 ID로 응답한다")
		void addsAccommodationToOwnWishlist() throws Exception {
			given(wishlistService.createWishlistAccommodation(42L, 101L, MEMBER_ID)).willReturn(501L);

			mockMvc.perform(post(ITEMS, 42).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"accommodation_id\":101}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.id").value(501))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("id").description("숙소를 추가할 위시리스트 ID")),
					requestFields(fieldWithPath("accommodation_id").description("추가할 공개 숙소 ID. 양수")),
					successResponse(fieldWithPath("id")
						.description("숙소 연결 ID(wishlistAccommodationId). 메모 변경·숙소 삭제에 사용, 숙소 ID나 목록 ID와 다름"))));
		}

		@ParameterizedTest
		@ValueSource(strings = {"{}", "{\"accommodation_id\":null}", "{\"accommodation_id\":0}",
			"{\"accommodation_id\":-1}"})
		@DisplayName("accommodation_id가 없거나 양수가 아니면 400(C001)으로 거절한다")
		void rejectsInvalidAccommodationId(String body) throws Exception {
			documentError(mockMvc.perform(post(ITEMS, 42).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorCode.INVALID_INPUT_VALUE, "accommodation_id가 없거나 양수가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("위시리스트 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericWishlistId() throws Exception {
			documentError(mockMvc.perform(post(ITEMS, "abc").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"accommodation_id\":101}")), ErrorCode.INVALID_TYPE_VALUE, "경로의 위시리스트 ID가 숫자가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource("creationErrors")
		@DisplayName("목록·숙소를 쓸 수 없거나 이미 저장했으면 서비스 예외의 상태와 코드로 응답한다")
		void rejectsUnavailableWishlistOrAccommodation(BaseException error, String situation) throws Exception {
			willThrow(error).given(wishlistService).createWishlistAccommodation(42L, 101L, MEMBER_ID);

			documentError(mockMvc.perform(post(ITEMS, 42).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"accommodation_id\":101}")), error.getErrorCode(), situation);
		}
	}

	@Nested
	@DisplayName("저장한 숙소 메모 변경")
	class UpdateWishlistAccommodationTest {

		@Test
		@DisplayName("본인 목록에 저장한 숙소의 메모를 바꾸고 숙소 연결 ID로 응답한다")
		void changesMemoOfOwnItem() throws Exception {
			given(wishlistService.updateWishlistAccommodation(501L, "역에서 가까운 숙소", MEMBER_ID)).willReturn(501L);

			mockMvc.perform(patch(ITEMS, 501).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toMemoJson("역에서 가까운 숙소")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.id").value(501))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("id").description("메모를 바꿀 숙소 연결 ID(wishlistAccommodationId)")),
					requestFields(fieldWithPath("memo")
						.description("저장한 숙소의 메모. 1~1,024자(UTF-16 코드 단위), 공백만은 불가. null·빈 문자열로 지울 수 없음")),
					successResponse(fieldWithPath("id").description("메모를 바꾼 숙소 연결 ID"))));
		}

		@ParameterizedTest(name = "{0}자")
		@ValueSource(ints = {1, 1024})
		@DisplayName("메모는 1자와 1,024자를 받는다")
		void acceptsMemoLengthBoundaries(int length) throws Exception {
			given(wishlistService.updateWishlistAccommodation(501L, "나".repeat(length), MEMBER_ID)).willReturn(501L);

			mockMvc.perform(patch(ITEMS, 501).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toMemoJson("나".repeat(length))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value(501));
		}

		@ParameterizedTest
		@MethodSource(INVALID_MEMOS)
		@DisplayName("메모가 없거나 null·빈 문자열·공백뿐이거나 1,024자를 넘으면 400(C001)으로 거절한다")
		void rejectsInvalidMemo(String body) throws Exception {
			documentError(mockMvc.perform(patch(ITEMS, 501).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorCode.INVALID_INPUT_VALUE, "메모가 없거나 공백뿐이거나 1,024자 초과");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("숙소 연결 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericItemId() throws Exception {
			documentError(mockMvc.perform(patch(ITEMS, "abc").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toMemoJson("메모"))), ErrorCode.INVALID_TYPE_VALUE, "경로의 숙소 연결 ID가 숫자가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("없거나 다른 회원의 숙소 연결이면 403(W005)으로 응답한다")
		void rejectsUnavailableItem() throws Exception {
			willThrow(new WishlistAccommodationAccessDeniedException()).given(wishlistService)
				.updateWishlistAccommodation(501L, "메모", MEMBER_ID);

			documentError(mockMvc.perform(patch(ITEMS, 501).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toMemoJson("메모"))), ErrorCode.WISHLIST_ACCOMMODATION_ACCESS_DENIED,
				"숙소 연결이 없거나 삭제됐거나 다른 회원의 것");
		}
	}

	@Nested
	@DisplayName("위시리스트에서 숙소 삭제")
	class DeleteWishlistAccommodationTest {

		@Test
		@DisplayName("본인 목록에서 숙소 연결을 삭제하고 data 없이 성공으로 응답한다")
		void deletesOwnItem() throws Exception {
			mockMvc.perform(delete(ITEMS, 501).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data").doesNotExist())
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("id").description("삭제할 숙소 연결 ID(wishlistAccommodationId)")),
					emptySuccessResponse()));

			then(wishlistService).should().deleteWishlistAccommodation(501L, MEMBER_ID);
		}

		@Test
		@DisplayName("숙소 연결 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericItemId() throws Exception {
			documentError(mockMvc.perform(delete(ITEMS, "abc").cookie(SESSION)), ErrorCode.INVALID_TYPE_VALUE,
				"경로의 숙소 연결 ID가 숫자가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("없거나 이미 삭제됐거나 다른 회원의 숙소 연결이면 403(W005)으로 응답한다")
		void rejectsUnavailableItem() throws Exception {
			willThrow(new WishlistAccommodationAccessDeniedException()).given(wishlistService)
				.deleteWishlistAccommodation(501L, MEMBER_ID);

			documentError(mockMvc.perform(delete(ITEMS, 501).cookie(SESSION)),
				ErrorCode.WISHLIST_ACCOMMODATION_ACCESS_DENIED, "숙소 연결이 없거나 이미 삭제됐거나 다른 회원의 것");
		}
	}

	@Nested
	@DisplayName("위시리스트 숙소 조회")
	class GetWishlistAccommodationsTest {

		static Stream<Arguments> wishlistErrors() {
			return Stream.of(
				Arguments.of(new WishlistNotFoundException(), "목록이 없거나 삭제됨"),
				Arguments.of(new WishlistAccessDeniedException(), "다른 회원의 목록"));
		}

		@Test
		@DisplayName("목록 이름과 저장한 공개 숙소의 현재 정보를 응답한다")
		void returnsCurrentAccommodationsOfOwnWishlist() throws Exception {
			LocalDateTime addedAt = LocalDateTime.parse("2027-01-10T02:00:00");
			String nextCursor = encodeCursor(501L, addedAt);
			given(wishlistService.getWishlistAccommodations(eq(42L), any(), eq(MEMBER_ID)))
				.willReturn(new WishlistAccommodationPage("서울 여행",
					List.of(
						new WishlistAccommodationItem(501L, "창가 방", 101L, "서울 하우스", "https://cdn.example.com/stay.jpg",
							"대한민국", null, "서울", "마포구", new BigDecimal("4.67"), 3, addedAt)),
					new CursorResponse.PageInfo(true, nextCursor, 1)));

			mockMvc.perform(get(ITEMS, 42).cookie(SESSION).param("size", "1"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.wishlist_name").value("서울 여행"))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].address_summary.state").value(nullValue()))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].is_in_wishlist").value(true))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("id").description("조회할 위시리스트 ID")),
					queryParameters(cursorParameters()),
					successResponse(
						fieldWithPath("wishlist_name").description("현재 위시리스트 이름. 빈 목록에서도 응답"),
						fieldWithPath("wishlist_accommodations[].wishlist_accommodation_id")
							.description("숙소 연결 ID(wishlistAccommodationId). 메모 변경·숙소 삭제에 사용"),
						fieldWithPath("wishlist_accommodations[].memo").optional().type(JsonFieldType.STRING)
							.description("저장한 메모. 처음 추가하면 null"),
						fieldWithPath("wishlist_accommodations[].created_at").optional().type(JsonFieldType.STRING)
							.description("숙소를 목록에 추가한 UTC 시각. 메모를 바꿔도 그대로, 과거 데이터는 null"),
						fieldWithPath("wishlist_accommodations[].accommodation.id").description("숙소 ID"),
						fieldWithPath("wishlist_accommodations[].accommodation.name").description("현재 숙소 이름"),
						fieldWithPath("wishlist_accommodations[].accommodation.thumbnail_url").optional()
							.type(JsonFieldType.STRING).description("현재 숙소 썸네일. 없으면 null"),
						fieldWithPath("wishlist_accommodations[].address_summary.country").optional()
							.type(JsonFieldType.STRING).description("현재 주소의 국가"),
						fieldWithPath("wishlist_accommodations[].address_summary.state").optional()
							.type(JsonFieldType.STRING).description("현재 주소의 주·도"),
						fieldWithPath("wishlist_accommodations[].address_summary.city").optional()
							.type(JsonFieldType.STRING).description("현재 주소의 도시"),
						fieldWithPath("wishlist_accommodations[].address_summary.district").optional()
							.type(JsonFieldType.STRING).description("현재 주소의 구·군"),
						fieldWithPath("wishlist_accommodations[].review_summary.total_count")
							.description("게시된 리뷰 수. 없으면 0"),
						fieldWithPath("wishlist_accommodations[].review_summary.average_rating")
							.description("게시된 리뷰의 평균 평점(소수 둘째 자리까지 반올림). 리뷰가 없으면 0"),
						fieldWithPath("wishlist_accommodations[].is_in_wishlist").description("이 목록에 저장한 항목이라 항상 true"))
						.andWithPrefix("data.", pageInfoFields())));
		}

		@Test
		@DisplayName("공개 숙소가 없어도 목록 이름과 빈 배열을 응답한다")
		void returnsNameOfEmptyWishlist() throws Exception {
			given(wishlistService.getWishlistAccommodations(eq(42L), any(), eq(MEMBER_ID)))
				.willReturn(
					new WishlistAccommodationPage("서울 여행", List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(ITEMS, 42).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.wishlist_name").value("서울 여행"))
				.andExpect(jsonPath("$.data.wishlist_accommodations").isArray())
				.andExpect(jsonPath("$.data.wishlist_accommodations").isEmpty())
				.andExpect(jsonPath("$.data.page_info.current_size").value(0));
		}

		@Test
		@DisplayName("리뷰·메모·썸네일·주소 값이 없는 숙소는 0건·0점 리뷰 요약과 null 값으로 응답한다")
		void writesZeroReviewSummaryAndNullValues() throws Exception {
			given(wishlistService.getWishlistAccommodations(eq(42L), any(), eq(MEMBER_ID)))
				.willReturn(new WishlistAccommodationPage("서울 여행",
					List.of(
						new WishlistAccommodationItem(501L, null, 101L, "서울 하우스", null, null, null, null, null, null,
							null, LocalDateTime.parse("2027-01-10T02:00:00"))),
					new CursorResponse.PageInfo(false, null, 1)));

			mockMvc.perform(get(ITEMS, 42).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].memo").value(nullValue()))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].accommodation.thumbnail_url").value(nullValue()))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].address_summary.country").value(nullValue()))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].address_summary.city").value(nullValue()))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].address_summary.district").value(nullValue()))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].review_summary.total_count").value(0))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].review_summary.average_rating").value(0))
				.andExpect(jsonPath("$.data.wishlist_accommodations[0].is_in_wishlist").value(true));
		}

		@Test
		@DisplayName("추가 시각은 UTC(Z)로 응답하고 과거 데이터의 빈 추가 시각은 null로 응답한다")
		void writesCreatedAtInUtc() throws Exception {
			given(wishlistService.getWishlistAccommodations(eq(42L), any(), eq(MEMBER_ID)))
				.willReturn(new WishlistAccommodationPage("서울 여행",
					List.of(
						new WishlistAccommodationItem(502L, null, 102L, "부산 하우스", null, "대한민국", null, "부산", null,
							null, null, LocalDateTime.parse("2027-01-10T02:00:00.123456")),
						new WishlistAccommodationItem(501L, null, 101L, "서울 하우스", null, "대한민국", null, "서울", null,
							null, null, null)),
					new CursorResponse.PageInfo(false, null, 2)));

			mockMvc.perform(get(ITEMS, 42).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(
					jsonPath("$.data.wishlist_accommodations[0].created_at").value("2027-01-10T02:00:00.123456Z"))
				.andExpect(jsonPath("$.data.wishlist_accommodations[1].created_at").value(nullValue()));
		}

		@Test
		@DisplayName("cursor를 풀어 마지막 연결 ID와 추가 시각, size와 함께 서비스에 넘긴다")
		void passesDecodedCursor() throws Exception {
			LocalDateTime lastCreatedAt = LocalDateTime.parse("2027-01-09T02:00:00");
			given(wishlistService.getWishlistAccommodations(eq(42L), any(), eq(MEMBER_ID)))
				.willReturn(
					new WishlistAccommodationPage("서울 여행", List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(ITEMS, 42).cookie(SESSION)
				.param("cursor", encodeCursor(500L, lastCreatedAt))
				.param("size", "50"))
				.andExpect(status().isOk());

			then(wishlistService).should().getWishlistAccommodations(eq(42L),
				argThat(request -> request.size() == 50 && Objects.equals(request.lastId(), 500L)
					&& lastCreatedAt.equals(request.lastCreatedAt())),
				eq(MEMBER_ID));
		}

		@Test
		@DisplayName("위시리스트 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericWishlistId() throws Exception {
			documentError(mockMvc.perform(get(ITEMS, "abc").cookie(SESSION)), ErrorCode.INVALID_TYPE_VALUE,
				"경로의 위시리스트 ID가 숫자가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource("wishlistErrors")
		@DisplayName("없거나 삭제된 목록은 404(W001), 다른 회원의 목록은 403(W002)으로 응답한다")
		void rejectsUnavailableWishlist(BaseException error, String situation) throws Exception {
			willThrow(error).given(wishlistService).getWishlistAccommodations(eq(42L), any(), eq(MEMBER_ID));

			documentError(mockMvc.perform(get(ITEMS, 42).cookie(SESSION)), error.getErrorCode(), situation);
		}

		// 커서 오류는 공통 오류 일괄 검사(R2c)에서 문서화, 그전까지 상태와 코드만 단언
		@ParameterizedTest(name = "size={0}")
		@ValueSource(strings = {"0", "51", "abc"})
		@DisplayName("size가 1~50 정수가 아니면 400(C006)으로 거절한다")
		void rejectsInvalidSize(String size) throws Exception {
			mockMvc.perform(get(ITEMS, 42).cookie(SESSION).param("size", size))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(ErrorCode.CURSOR_PAGE_SIZE_INVALID.getCode()));

			then(wishlistService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("cursor를 풀 수 없으면 400(C010)으로 거절한다")
		void rejectsMalformedCursor() throws Exception {
			mockMvc.perform(get(ITEMS, 42).cookie(SESSION).param("cursor", "not-a-cursor!"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(ErrorCode.CURSOR_DECODING_ERROR.getCode()));

			then(wishlistService).shouldHaveNoInteractions();
		}

		private String encodeCursor(long lastId, LocalDateTime lastCreatedAt) {
			return new CursorEncoder(objectMapper).encode(new CursorData(lastId, lastCreatedAt));
		}
	}
}
