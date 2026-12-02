package kr.kro.airbob.core.api.controller.v1.wishlist;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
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
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;

import com.fasterxml.jackson.databind.ObjectMapper;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.member.MemberNotFoundException;
import kr.kro.airbob.core.domain.wishlist.WishlistAccessDeniedException;
import kr.kro.airbob.core.domain.wishlist.WishlistNotFoundException;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.domain.wishlist.WishlistSummary;
import kr.kro.airbob.core.domain.wishlist.WishlistSummaryPage;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorCode;

@DisplayName("위시리스트 API")
class WishlistControllerTest extends ControllerDocsTest {

	private static final String WISHLISTS = "/api/v1/members/wishlists";
	private static final String WISHLIST = WISHLISTS + "/{wishlistId}";
	private static final String INVALID_NAMES = "kr.kro.airbob.core.api.controller.v1.wishlist.WishlistControllerTest#invalidNames";
	private static final String WISHLIST_ERRORS = "kr.kro.airbob.core.api.controller.v1.wishlist.WishlistControllerTest#wishlistErrors";

	@Autowired
	private WishlistService wishlistService;

	@Autowired
	private ObjectMapper objectMapper;

	static Stream<String> invalidNames() {
		return Stream.of("{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"   \"}",
			"{\"name\":\"" + "가".repeat(256) + "\"}");
	}

	static Stream<Arguments> wishlistErrors() {
		return Stream.of(
			Arguments.of(new WishlistNotFoundException(), "목록이 없거나 삭제됨"),
			Arguments.of(new WishlistAccessDeniedException(), "다른 회원의 목록"));
	}

	private static String toNameJson(String name) {
		return "{\"name\":\"" + name + "\"}";
	}

	private static FieldDescriptor nameField() {
		return fieldWithPath("name").description("위시리스트 이름. 1~255자(UTF-16 코드 단위), 공백만은 불가, 같은 이름 허용");
	}

	@Nested
	@DisplayName("위시리스트 생성")
	class CreateWishlistTest {

		@Test
		@DisplayName("세션 회원의 빈 위시리스트를 만들고 201과 위시리스트 ID로 응답한다")
		void createsEmptyWishlistOfSessionMember() throws Exception {
			given(wishlistService.createWishlist("서울 여행", MEMBER_ID)).willReturn(42L);

			mockMvc.perform(post(WISHLISTS).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toNameJson("서울 여행")))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.id").value(42))
				.andDo(documentHandler(sessionCookie(),
					requestFields(nameField()),
					successResponse(
						fieldWithPath("id")
							.description("만든 위시리스트 ID(wishlistId). 이름 변경·삭제·숙소 추가·위시리스트 숙소 조회·저장 여부 조회에 사용"))));
		}

		@ParameterizedTest(name = "{0}자")
		@ValueSource(ints = {1, 255})
		@DisplayName("이름은 1자와 255자를 받는다")
		void acceptsNameLengthBoundaries(int length) throws Exception {
			given(wishlistService.createWishlist("가".repeat(length), MEMBER_ID)).willReturn(42L);

			mockMvc.perform(post(WISHLISTS).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toNameJson("가".repeat(length))))
				.andExpect(status().isCreated());
		}

		@ParameterizedTest
		@MethodSource(INVALID_NAMES)
		@DisplayName("이름이 없거나 null·빈 문자열·공백뿐이거나 255자를 넘으면 400(C001)으로 거절한다")
		void rejectsInvalidName(String body) throws Exception {
			documentError(mockMvc.perform(post(WISHLISTS).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorCode.INVALID_INPUT_VALUE, "이름이 없거나 공백뿐이거나 255자 초과");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("세션 회원이 활성 회원이 아니면 404(M001)로 응답한다")
		void rejectsInactiveMember() throws Exception {
			willThrow(new MemberNotFoundException()).given(wishlistService).createWishlist("서울 여행", MEMBER_ID);

			documentError(mockMvc.perform(post(WISHLISTS).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toNameJson("서울 여행"))), ErrorCode.MEMBER_NOT_FOUND, "세션 회원이 없거나 활성 상태가 아님");
		}
	}

	@Nested
	@DisplayName("위시리스트 이름 변경")
	class UpdateWishlistTest {

		@Test
		@DisplayName("본인 위시리스트의 이름을 바꾸고 위시리스트 ID로 응답한다")
		void renamesOwnWishlist() throws Exception {
			given(wishlistService.updateWishlist(42L, "부산 여행", MEMBER_ID)).willReturn(42L);

			mockMvc.perform(patch(WISHLIST, 42).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toNameJson("부산 여행")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.id").value(42))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("wishlistId").description("이름을 바꿀 위시리스트 ID")),
					requestFields(nameField()),
					successResponse(fieldWithPath("id").description("이름을 바꾼 위시리스트 ID"))));
		}

		@ParameterizedTest(name = "{0}자")
		@ValueSource(ints = {1, 255})
		@DisplayName("이름은 1자와 255자를 받는다")
		void acceptsNameLengthBoundaries(int length) throws Exception {
			given(wishlistService.updateWishlist(42L, "가".repeat(length), MEMBER_ID)).willReturn(42L);

			mockMvc.perform(patch(WISHLIST, 42).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toNameJson("가".repeat(length))))
				.andExpect(status().isOk());
		}

		@ParameterizedTest
		@MethodSource(INVALID_NAMES)
		@DisplayName("이름이 없거나 null·빈 문자열·공백뿐이거나 255자를 넘으면 400(C001)으로 거절한다")
		void rejectsInvalidName(String body) throws Exception {
			documentError(mockMvc.perform(patch(WISHLIST, 42).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorCode.INVALID_INPUT_VALUE, "이름이 없거나 공백뿐이거나 255자 초과");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("위시리스트 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericWishlistId() throws Exception {
			documentError(mockMvc.perform(patch(WISHLIST, "abc").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toNameJson("부산 여행"))), ErrorCode.INVALID_TYPE_VALUE, "wishlistId가 숫자가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource(WISHLIST_ERRORS)
		@DisplayName("없거나 삭제된 목록은 404(W001), 다른 회원의 목록은 403(W002)으로 응답한다")
		void rejectsUnavailableWishlist(BaseException error, String situation) throws Exception {
			willThrow(error).given(wishlistService).updateWishlist(42L, "부산 여행", MEMBER_ID);

			documentError(mockMvc.perform(patch(WISHLIST, 42).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON)
				.content(toNameJson("부산 여행"))), error.getErrorCode(), situation);
		}
	}

	@Nested
	@DisplayName("위시리스트 삭제")
	class DeleteWishlistTest {

		@Test
		@DisplayName("본인 위시리스트를 삭제하고 data 없이 성공으로 응답한다")
		void deletesOwnWishlist() throws Exception {
			mockMvc.perform(delete(WISHLIST, 42).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data").doesNotExist())
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("wishlistId").description("삭제할 위시리스트 ID")),
					emptySuccessResponse()));

			then(wishlistService).should().deleteWishlist(42L, MEMBER_ID);
		}

		@Test
		@DisplayName("위시리스트 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericWishlistId() throws Exception {
			documentError(mockMvc.perform(delete(WISHLIST, "abc").cookie(SESSION)), ErrorCode.INVALID_TYPE_VALUE,
				"wishlistId가 숫자가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource(WISHLIST_ERRORS)
		@DisplayName("없거나 이미 삭제된 목록은 404(W001), 다른 회원의 목록은 403(W002)으로 응답한다")
		void rejectsUnavailableWishlist(BaseException error, String situation) throws Exception {
			willThrow(error).given(wishlistService).deleteWishlist(42L, MEMBER_ID);

			documentError(mockMvc.perform(delete(WISHLIST, 42).cookie(SESSION)), error.getErrorCode(), situation);
		}
	}

	@Nested
	@DisplayName("내 위시리스트 목록 조회")
	class GetWishlistsTest {

		@Test
		@DisplayName("accommodationId를 주면 목록마다 그 숙소의 저장 여부와 연결 ID를 함께 응답한다")
		void includesSelectionOfAccommodation() throws Exception {
			String nextCursor = encodeCursor(43L, LocalDateTime.parse("2027-01-09T02:00:00"));
			given(wishlistService.getWishlists(any(), eq(MEMBER_ID), eq(101L))).willReturn(new WishlistSummaryPage(
				List.of(
					new WishlistSummary(42L, "서울 여행", LocalDateTime.parse("2027-01-10T02:00:00"), 2,
						"https://cdn.example.com/stay.jpg", 501L),
					new WishlistSummary(43L, "부산 여행", LocalDateTime.parse("2027-01-09T02:00:00"), 0, null, null)),
				new CursorResponse.PageInfo(true, nextCursor, 2)));

			mockMvc.perform(get(WISHLISTS).cookie(SESSION).param("accommodationId", "101").param("size", "2"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.wishlists[0].is_contained").value(true))
				.andExpect(jsonPath("$.data.wishlists[0].wishlist_accommodation_id").value(501))
				.andExpect(jsonPath("$.data.wishlists[1].is_contained").value(false))
				.andExpect(jsonPath("$.data.wishlists[1].wishlist_accommodation_id").value(nullValue()))
				.andExpect(jsonPath("$.data.wishlists[1].thumbnail_image_url").value(nullValue()))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(cursorParameters()).and(parameterWithName("accommodationId").optional()
						.description("목록마다 저장 여부를 함께 확인할 숙소 ID. 목록을 거르지 않음")),
					successResponse(
						fieldWithPath("wishlists[].id").description("위시리스트 ID"),
						fieldWithPath("wishlists[].name").description("현재 위시리스트 이름"),
						fieldWithPath("wishlists[].created_at").optional().type(JsonFieldType.STRING)
							.description("목록을 만든 UTC 시각. 과거 데이터는 null"),
						fieldWithPath("wishlists[].wishlist_item_count")
							.description("저장한 전체 숙소 수. 비공개 숙소도 포함해 위시리스트 숙소 조회의 항목 수와 다를 수 있음"),
						fieldWithPath("wishlists[].thumbnail_image_url").optional().type(JsonFieldType.STRING)
							.description("가장 최근에 추가한 대표 숙소의 현재 썸네일. 대표나 사진이 없으면 null, 숙소 공개 상태는 미확인"),
						fieldWithPath("wishlists[].is_contained").optional().type(JsonFieldType.BOOLEAN)
							.description("accommodationId 숙소가 이 목록에 있는지 여부. accommodationId 생략 시 null"),
						fieldWithPath("wishlists[].wishlist_accommodation_id").optional().type(JsonFieldType.NUMBER)
							.description("accommodationId 숙소의 연결 ID(wishlistAccommodationId). 생략했거나 이 목록에 없으면 null"))
						.andWithPrefix("data.", pageInfoFields())));

			then(wishlistService).should()
				.getWishlists(argThat(request -> request.size() == 2 && request.lastId() == null), eq(MEMBER_ID),
					eq(101L));
		}

		@Test
		@DisplayName("accommodationId를 생략하면 저장 여부와 연결 ID를 null로 응답하고 첫 페이지 20개를 조회한다")
		void leavesSelectionNullWithoutAccommodation() throws Exception {
			given(wishlistService.getWishlists(any(), eq(MEMBER_ID), isNull())).willReturn(new WishlistSummaryPage(
				List.of(new WishlistSummary(42L, "서울 여행", LocalDateTime.parse("2027-01-10T02:00:00.123456"), 2, null,
					null)),
				new CursorResponse.PageInfo(false, null, 1)));

			mockMvc.perform(get(WISHLISTS).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.wishlists[0].is_contained").value(nullValue()))
				.andExpect(jsonPath("$.data.wishlists[0].wishlist_accommodation_id").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.has_next").value(false))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()));

			then(wishlistService).should().getWishlists(
				argThat(request -> request.size() == 20 && request.lastId() == null && request.lastCreatedAt() == null),
				eq(MEMBER_ID), isNull());
		}

		@Test
		@DisplayName("생성 시각은 UTC(Z)로 응답하고 과거 데이터의 빈 생성 시각은 null로 응답한다")
		void writesCreatedAtInUtc() throws Exception {
			given(wishlistService.getWishlists(any(), eq(MEMBER_ID), isNull())).willReturn(new WishlistSummaryPage(
				List.of(
					new WishlistSummary(42L, "서울 여행", LocalDateTime.parse("2027-01-10T02:00:00.123456"), 2, null, null),
					new WishlistSummary(43L, "옛 목록", null, 0, null, null)),
				new CursorResponse.PageInfo(false, null, 2)));

			mockMvc.perform(get(WISHLISTS).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.wishlists[0].created_at").value("2027-01-10T02:00:00.123456Z"))
				.andExpect(jsonPath("$.data.wishlists[1].created_at").value(nullValue()));
		}

		@Test
		@DisplayName("cursor를 풀어 마지막 목록 ID와 생성 시각, size와 함께 서비스에 넘긴다")
		void passesDecodedCursor() throws Exception {
			LocalDateTime lastCreatedAt = LocalDateTime.parse("2027-01-09T02:00:00");
			given(wishlistService.getWishlists(any(), eq(MEMBER_ID), isNull()))
				.willReturn(new WishlistSummaryPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(WISHLISTS).cookie(SESSION)
				.param("cursor", encodeCursor(43L, lastCreatedAt))
				.param("size", "50"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.wishlists").isArray())
				.andExpect(jsonPath("$.data.wishlists").isEmpty());

			then(wishlistService).should().getWishlists(
				argThat(request -> request.size() == 50 && Objects.equals(request.lastId(), 43L)
					&& lastCreatedAt.equals(request.lastCreatedAt())),
				eq(MEMBER_ID), isNull());
		}

		@Test
		@DisplayName("accommodationId가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericAccommodationId() throws Exception {
			documentError(mockMvc.perform(get(WISHLISTS).cookie(SESSION).param("accommodationId", "abc")),
				ErrorCode.INVALID_TYPE_VALUE, "accommodationId가 숫자가 아님");

			then(wishlistService).shouldHaveNoInteractions();
		}

		// 커서 오류는 공통 오류 일괄 검사(R2c)에서 문서화, 그전까지 상태와 코드만 단언
		@ParameterizedTest(name = "size={0}")
		@ValueSource(strings = {"0", "51", "abc"})
		@DisplayName("size가 1~50 정수가 아니면 400(C006)으로 거절한다")
		void rejectsInvalidSize(String size) throws Exception {
			mockMvc.perform(get(WISHLISTS).cookie(SESSION).param("size", size))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(ErrorCode.CURSOR_PAGE_SIZE_INVALID.getCode()));

			then(wishlistService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("cursor를 풀 수 없으면 400(C010)으로 거절한다")
		void rejectsMalformedCursor() throws Exception {
			mockMvc.perform(get(WISHLISTS).cookie(SESSION).param("cursor", "not-a-cursor!"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(ErrorCode.CURSOR_DECODING_ERROR.getCode()));

			then(wishlistService).shouldHaveNoInteractions();
		}

		private String encodeCursor(long lastId, LocalDateTime lastCreatedAt) {
			return new CursorEncoder(objectMapper).encode(new CursorData(lastId, lastCreatedAt));
		}
	}
}
