package kr.kro.airbob.core.api.controller.v1.review;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.ParameterDescriptor;
import org.springframework.test.web.servlet.ResultActions;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.image.ImageUpload;
import kr.kro.airbob.core.domain.image.ImageUploads;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.review.ReviewImageService;
import kr.kro.airbob.core.domain.review.ReviewItem;
import kr.kro.airbob.core.domain.review.ReviewPage;
import kr.kro.airbob.core.domain.review.ReviewService;
import kr.kro.airbob.core.domain.review.ReviewSortType;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.dto.ReviewCursorData;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.ObjectMapper;

@DisplayName("리뷰 API")
class ReviewControllerTest extends ControllerDocsTest {

	private static final String ACCOMMODATION_REVIEWS = "/api/v1/accommodations/{accommodationId}/reviews";
	private static final String REVIEW = "/api/v1/reviews/{reviewId}";
	private static final String IMAGES = REVIEW + "/images";
	private static final String IMAGE = IMAGES + "/{imageId}";
	private static final String IMAGE_UPLOADS = IMAGES + "/uploads";
	private static final String CONTENT = "숙소가 깨끗하고 교통이 편리했어요.";
	private static final String IDEOGRAPHIC_SPACE = "　";
	private static final String NO_BREAK_SPACE = "\\u00a0";
	private static final String EMOJI = "😀";

	@Autowired
	private ReviewService reviewService;
	@Autowired
	private ReviewImageService reviewImageService;
	@Autowired
	private ObjectMapper objectMapper;

	private static ParameterDescriptor reviewIdParameter() {
		return parameterWithName("reviewId").description("본인이 작성한 리뷰 ID. 리뷰 작성 응답의 id");
	}

	private static String contentDescription() {
		return "리뷰 본문. 빈 값·공백만은 불가(전각 공백 같은 유니코드 공백 포함), 1~1024자(이모지 등 일부 문자는 2자로 셈)";
	}

	@Nested
	@DisplayName("리뷰 작성")
	class CreateReviewTest {

		static Stream<Arguments> invalidReviews() {
			return Stream.of(
				Arguments.of("빈 본문", "{}"),
				Arguments.of("평점 누락", "{\"content\":\"본문\"}"),
				Arguments.of("본문 누락", "{\"rating\":5}"),
				Arguments.of("null 평점", "{\"rating\":null,\"content\":\"본문\"}"),
				Arguments.of("0점", "{\"rating\":0,\"content\":\"본문\"}"),
				Arguments.of("6점", "{\"rating\":6,\"content\":\"본문\"}"),
				Arguments.of("공백만 있는 본문", "{\"rating\":5,\"content\":\"  \"}"),
				Arguments.of("전각 공백만 있는 본문", "{\"rating\":5,\"content\":\"" + IDEOGRAPHIC_SPACE + "\"}"),
				Arguments.of("줄 바꿈 없는 공백만 있는 본문", "{\"rating\":5,\"content\":\"" + NO_BREAK_SPACE + "\"}"),
				Arguments.of("1025자 본문", "{\"rating\":5,\"content\":\"" + "가".repeat(1025) + "\"}"),
				Arguments.of("2자로 세는 이모지 513개", "{\"rating\":5,\"content\":\"" + EMOJI.repeat(513) + "\"}"),
				Arguments.of("null 본문", "null"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.UNAUTHORIZED_ACCESS), ErrorType.UNAUTHORIZED_ACCESS,
					"세션은 유효하지만 세션 회원이 없거나 활성 상태가 아님"),
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND), ErrorType.ACCOMMODATION_NOT_FOUND,
					"숙소가 없거나 초안·삭제 상태(게시 중단 숙소에는 쓸 수 있음)"),
				Arguments.of(new CoreException(ErrorType.REVIEW_CREATION_DENIED), ErrorType.REVIEW_CREATION_DENIED,
					"숙소 호스트 본인이거나, 이 숙소에 본인의 CONFIRMED·CANCELLATION_FAILED 예약이 없거나 체크아웃 시각 전"),
				Arguments.of(new CoreException(ErrorType.REVIEW_ALREADY_EXISTS), ErrorType.REVIEW_ALREADY_EXISTS,
					"이 숙소에 본인의 게시된 리뷰가 이미 있음(삭제된 리뷰는 세지 않음)"));
		}

		@Test
		@DisplayName("세션 회원의 리뷰를 만들고 201과 리뷰 ID를 Location 헤더 없이 응답한다")
		void createsReview() throws Exception {
			given(reviewService.createReview(101L, 5, CONTENT, MEMBER_ID)).willReturn(201L);

			mockMvc.perform(post(ACCOMMODATION_REVIEWS, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"rating\":5,\"content\":\"" + CONTENT + "\"}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(201)))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("accommodationId").description("리뷰를 작성할 숙소 ID")),
					requestFields(
						fieldWithPath("rating")
							.description(
								"평점. 1~5의 정수. 소수(5.0 포함)·지수는 거절"),
						fieldWithPath("content").description(contentDescription())),
					successResponse(fieldWithPath("id").description("만든 리뷰 ID. 수정·삭제·이미지 API의 reviewId에 사용"))));
		}

		@Test
		@DisplayName("본문은 1024자까지, 2자로 세는 이모지는 512개까지 받는다")
		void acceptsMaxLengthContent() throws Exception {
			given(reviewService.createReview(eq(101L), anyInt(), any(), eq(MEMBER_ID))).willReturn(201L);

			for (String content : List.of("가".repeat(1024), EMOJI.repeat(512))) {
				mockMvc.perform(post(ACCOMMODATION_REVIEWS, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(objectMapper.createObjectNode().put("rating", 1).put("content", content).toString()))
					.andExpect(status().isCreated());

				then(reviewService).should().createReview(101L, 1, content, MEMBER_ID);
			}
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"5.9", "5.0", "5e0", "\"5.9\"", "\"abc\"", "\"\"", "true"})
		@DisplayName("평점이 정수가 아니면 바꿔 받지 않고 서비스 호출 없이 400(C004)과 rating 항목으로 거절한다")
		void rejectsNonIntegerRating(String rating) throws Exception {
			documentError(mockMvc.perform(post(ACCOMMODATION_REVIEWS, 101).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"rating\":" + rating + ",\"content\":\"본문\"}"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("rating"))), ErrorType.INVALID_TYPE_VALUE,
				"평점이 정수가 아님(소수·지수·빈 문자열), error.data에 rating");

			then(reviewService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidReviews")
		@DisplayName("평점이나 본문이 없거나 범위·형식이 맞지 않으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidReview(String label, String body) throws Exception {
			documentError(mockMvc.perform(post(ACCOMMODATION_REVIEWS, 101).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body)), ErrorType.INVALID_INPUT_VALUE,
				"평점 누락·null·1~5 밖, 본문 누락·공백만(유니코드 공백 포함)·1024자 초과, 요청 본문이 JSON null");

			then(reviewService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(reviewService).createReview(101L, 5, CONTENT, MEMBER_ID);

			documentError(mockMvc.perform(post(ACCOMMODATION_REVIEWS, 101).cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"rating\":5,\"content\":\"" + CONTENT + "\"}")),
				expected, situation);
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(post(ACCOMMODATION_REVIEWS, "abc").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"rating\":5,\"content\":\"" + CONTENT + "\"}")),
				ErrorType.INVALID_TYPE_VALUE, "경로의 숙소 ID가 숫자가 아님");

			then(reviewService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("리뷰 수정")
	class UpdateReviewTest {

		static Stream<Arguments> invalidUpdates() {
			return Stream.of(
				Arguments.of("빈 본문 필드", "{\"content\":\"\"}"),
				Arguments.of("공백만 있는 본문", "{\"content\":\" \"}"),
				Arguments.of("전각 공백만 있는 본문", "{\"content\":\"" + IDEOGRAPHIC_SPACE + "\"}"),
				Arguments.of("줄 바꿈 없는 공백만 있는 본문", "{\"content\":\"" + NO_BREAK_SPACE + "\"}"),
				Arguments.of("1025자 본문", "{\"content\":\"" + "가".repeat(1025) + "\"}"),
				Arguments.of("0점", "{\"content\":\"본문\",\"rating\":0}"),
				Arguments.of("6점", "{\"content\":\"본문\",\"rating\":6}"),
				Arguments.of("null 본문", "null"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.REVIEW_NOT_FOUND), ErrorType.REVIEW_NOT_FOUND,
					"리뷰가 없거나 다른 회원의 것, 이미 삭제됨"));
		}

		@Test
		@DisplayName("본문과 평점을 넘기고 수정한 리뷰 ID를 응답한다")
		void updatesContentAndRating() throws Exception {
			given(reviewService.updateReview(201L, "수정한 리뷰 내용입니다.", 1, MEMBER_ID)).willReturn(201L);

			mockMvc.perform(patch(REVIEW, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"content\":\"수정한 리뷰 내용입니다.\",\"rating\":1}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(201)))
				.andDo(documentHandler(sessionCookie(), pathParameters(reviewIdParameter()),
					requestFields(
						fieldWithPath("content").optional().type(JsonFieldType.STRING)
							.description(contentDescription() + ". 생략하거나 null이면 유지"),
						fieldWithPath("rating").optional().type(JsonFieldType.NUMBER)
							.description(
								"바꿀 평점. 1~5의 정수, 생략하거나 null이면 유지. 소수(5.0 포함)·지수는 거절")),
					successResponse(fieldWithPath("id").description("수정한 리뷰 ID"))));
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"5.9", "5.0", "5e0", "\"5.9\"", "\"abc\"", "\"\"", "true"})
		@DisplayName("평점이 정수가 아니면 바꿔 받지 않고 서비스 호출 없이 400(C004)과 rating 항목으로 거절한다")
		void rejectsNonIntegerRating(String rating) throws Exception {
			documentError(mockMvc.perform(patch(REVIEW, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"content\":\"수정 본문\",\"rating\":" + rating + "}"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("rating"))), ErrorType.INVALID_TYPE_VALUE,
				"평점이 정수가 아님(소수·지수·빈 문자열), error.data에 rating");

			then(reviewService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("1024자 본문과 2자로 세는 이모지 512개 본문도 수정 요청으로 넘긴다")
		void acceptsBoundaryContent() throws Exception {
			for (String content : List.of("가".repeat(1024), EMOJI.repeat(512))) {
				given(reviewService.updateReview(201L, content, null, MEMBER_ID)).willReturn(201L);

				mockMvc.perform(patch(REVIEW, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(objectMapper.createObjectNode().put("content", content).toString()))
					.andExpect(status().isOk());

				then(reviewService).should().updateReview(201L, content, null, MEMBER_ID);
			}
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"{\"content\":\"수정 본문\"}", "{\"content\":\"수정 본문\",\"rating\":null}"})
		@DisplayName("평점을 생략하거나 null로 보내면 null로 넘겨 기존 평점을 유지하게 한다")
		void passesOmittedRatingAsNull(String body) throws Exception {
			given(reviewService.updateReview(201L, "수정 본문", null, MEMBER_ID)).willReturn(201L);

			mockMvc.perform(patch(REVIEW, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value(is(201)));

			then(reviewService).should().updateReview(201L, "수정 본문", null, MEMBER_ID);
		}

		@ParameterizedTest(name = "{0}")
		@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"{\"rating\":3}|3", "{\"content\":null,\"rating\":3}|3", "{}|", "{\"content\":null,\"rating\":null}|"})
		@DisplayName("본문을 생략하거나 null로 보내면 null로 넘겨 기존 본문을 유지하게 한다")
		void passesOmittedContentAsNull(String body, Integer rating) throws Exception {
			given(reviewService.updateReview(201L, null, rating, MEMBER_ID)).willReturn(201L);

			mockMvc.perform(patch(REVIEW, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value(is(201)));

			then(reviewService).should().updateReview(201L, null, rating, MEMBER_ID);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidUpdates")
		@DisplayName("보낸 본문의 공백·길이나 평점 범위가 맞지 않으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidUpdate(String label, String body) throws Exception {
			documentError(mockMvc.perform(patch(REVIEW, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorType.INVALID_INPUT_VALUE,
				"본문 빈 값·공백만(유니코드 공백 포함)·1024자 초과, 평점 1~5 밖, 요청 본문이 JSON null");

			then(reviewService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(reviewService).updateReview(201L, "수정 본문", null, MEMBER_ID);

			documentError(mockMvc.perform(patch(REVIEW, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"content\":\"수정 본문\"}")), expected, situation);
		}

		@Test
		@DisplayName("리뷰 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(patch(REVIEW, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"content\":\"수정 본문\"}")), ErrorType.INVALID_TYPE_VALUE, "경로의 리뷰 ID가 숫자가 아님");

			then(reviewService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("리뷰 삭제")
	class DeleteReviewTest {

		@Test
		@DisplayName("본인 리뷰를 삭제 상태로 바꾸고 data를 null로 응답한다")
		void deletesReview() throws Exception {
			mockMvc.perform(delete(REVIEW, 201).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), pathParameters(reviewIdParameter()), emptySuccessResponse()));

			then(reviewService).should().deleteReview(201L, MEMBER_ID);
		}

		@Test
		@DisplayName("없거나 다른 회원의 리뷰, 이미 삭제된 리뷰면 404(V001)로 응답한다")
		void rejectsUnavailableReview() throws Exception {
			willThrow(new CoreException(ErrorType.REVIEW_NOT_FOUND)).given(reviewService).deleteReview(201L, MEMBER_ID);

			documentError(mockMvc.perform(delete(REVIEW, 201).cookie(SESSION)), ErrorType.REVIEW_NOT_FOUND,
				"리뷰가 없거나 다른 회원의 것, 이미 삭제됨");
		}

		@Test
		@DisplayName("리뷰 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(delete(REVIEW, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 리뷰 ID가 숫자가 아님");

			then(reviewService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("리뷰 이미지 업로드 주소 발급")
	class IssueReviewImageUploadsTest {

		private static final String VALID_FILES = """
			{"files":[{"content_type":"image/png","size":348160},{"content_type":"image/jpeg","size":1048576}]}
			""";

		static Stream<Arguments> invalidFiles() {
			return Stream.of(
				Arguments.of("{}", "files"),
				Arguments.of("{\"files\":[]}", "files"),
				Arguments.of("{\"files\":[null]}", "files[0]"),
				Arguments.of("{\"files\":[{\"size\":1}]}", "files[0].content_type"),
				Arguments.of("{\"files\":[{\"content_type\":\"image/png\"}]}", "files[0].size"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(ErrorType.REVIEW_NOT_FOUND, "리뷰가 없거나 다른 회원의 것, 이미 삭제됨"),
				Arguments.of(ErrorType.EMPTY_IMAGE_FILE, "size가 1보다 작은 파일이 있음"),
				Arguments.of(ErrorType.INVALID_IMAGE_FORMAT, "content_type이 image/jpeg·image/png가 아닌 파일이 있음"),
				Arguments.of(ErrorType.UPLOAD_SIZE_EXCEEDED, "size가 10MiB(10,485,760)를 넘는 파일이 있음"),
				Arguments.of(ErrorType.IMAGE_LIMIT_EXCEEDED, "이번 파일까지 더하면 리뷰의 이미지가 10장을 넘음"));
		}

		@Test
		@DisplayName("파일들의 형식과 크기를 보낸 순서로 넘기고 200과 같은 순서의 업로드 주소, UTC 만료 시각을 응답한다")
		void issuesImageUploads() throws Exception {
			UUID first = UUID.fromString("7f0c8a52-6f0b-4a43-9c39-0d6a1f5b2e11");
			UUID second = UUID.fromString("1c5de0c4-2a0e-4d43-8a5e-6f2b9d3c7a22");
			given(reviewImageService.issueImageUploads(201L, List.of(new NewImageUpload("image/png", 348_160),
				new NewImageUpload("image/jpeg", 1_048_576)), MEMBER_ID))
				.willReturn(new ImageUploads(
					List.of(new ImageUpload(first, uploadUrl(first)), new ImageUpload(second, uploadUrl(second))),
					Instant.parse("2026-12-28T03:10:00Z")));

			issue(VALID_FILES)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.uploads[0].upload_id").value(is(first.toString())))
				.andExpect(jsonPath("$.data.uploads[0].upload_url").value(is(uploadUrl(first))))
				.andExpect(jsonPath("$.data.uploads[1].upload_id").value(is(second.toString())))
				.andExpect(jsonPath("$.data.expires_at").value(is("2026-12-28T03:10:00Z")))
				.andDo(documentHandler(sessionCookie(), pathParameters(reviewIdParameter()),
					requestFields(
						fieldWithPath("files").description("올릴 파일 목록. 1개 이상, 리뷰의 이미지는 기존 것과 합쳐 최대 10장"),
						fieldWithPath("files[].content_type").description("올릴 파일의 형식. image/jpeg 또는 image/png"),
						fieldWithPath("files[].size").description("올릴 파일의 크기(바이트). 1 이상, 최대 10MiB(10,485,760)")),
					successResponse(
						fieldWithPath("uploads[].upload_id").description("올린 뒤 확정할 때 보내는 업로드 ID. files와 같은 순서"),
						fieldWithPath("uploads[].upload_url").description("파일을 PUT으로 보낼 이미지 저장소의 주소"),
						fieldWithPath("expires_at").description("업로드 주소가 모두 만료되는 시각(UTC). 발급한 지 10분 뒤"))));
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource("invalidFiles")
		@DisplayName("파일 목록이 없거나 비었거나 파일 정보가 빠지면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsMissingFileInfo(String body, String field) throws Exception {
			documentError(issue(body).andExpect(jsonPath("$.error.data[*].field").value(contains(field))),
				ErrorType.INVALID_INPUT_VALUE,
				"files가 없거나 비었거나, 파일의 content_type이나 size가 없거나 null");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("본문이 null이면 서비스 호출 없이 필드를 담지 않은 400(C001)으로 거절한다")
		void rejectsNullBody() throws Exception {
			documentError(issue("null").andExpect(jsonPath("$.error.data").value(nullValue())),
				ErrorType.INVALID_INPUT_VALUE, "본문 null(error.data도 null)");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("파일이 100개를 넘으면 파일마다의 오류를 쌓지 않고 개수 오류 하나로 400(C001) 응답한다")
		void rejectsTooManyFilesWithoutValidatingItems() throws Exception {
			documentError(issue("{\"files\":[" + "{},".repeat(100) + "{}]}")
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("files")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("100개 이하여야 합니다."))),
				ErrorType.INVALID_INPUT_VALUE, "files가 100개 초과(파일은 검증하지 않고 error.data에 files 한 항목)");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("크기가 정수가 아니면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableSize() throws Exception {
			documentError(issue("{\"files\":[{\"content_type\":\"image/png\",\"size\":1.5}]}")
				.andExpect(jsonPath("$.error.data[0].field").value(is("files[0].size"))),
				ErrorType.INVALID_TYPE_VALUE, "size가 정수가 아님. error.data에 그 필드");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType errorType, String situation) throws Exception {
			willThrow(new CoreException(errorType)).given(reviewImageService)
				.issueImageUploads(eq(201L), anyList(), eq(MEMBER_ID));

			documentError(issue(VALID_FILES), errorType, situation);
		}

		@Test
		@DisplayName("리뷰 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(
				mockMvc.perform(post(IMAGE_UPLOADS, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(VALID_FILES)),
				ErrorType.INVALID_TYPE_VALUE, "경로의 리뷰 ID가 숫자가 아님");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		private ResultActions issue(String body) throws Exception {
			return mockMvc.perform(
				post(IMAGE_UPLOADS, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}

		private static String uploadUrl(UUID uploadId) {
			return "https://storage.example.com/uploads/reviews/201/" + uploadId
				+ "?X-Amz-Expires=600&X-Amz-Signature=example";
		}
	}

	@Nested
	@DisplayName("리뷰 이미지 확정")
	class ConfirmReviewImagesTest {

		private static final UUID FIRST = UUID.fromString("7f0c8a52-6f0b-4a43-9c39-0d6a1f5b2e11");
		private static final UUID SECOND = UUID.fromString("1c5de0c4-2a0e-4d43-8a5e-6f2b9d3c7a22");
		private static final String VALID_CONFIRMATION = "{\"upload_ids\":[\"" + FIRST + "\",\"" + SECOND + "\"]}";

		static Stream<Arguments> invalidUploadIds() {
			return Stream.of(
				Arguments.of("{}", "upload_ids"),
				Arguments.of("{\"upload_ids\":[]}", "upload_ids"),
				Arguments.of("{\"upload_ids\":[null]}", "upload_ids[0]"),
				Arguments.of("{\"upload_ids\":[\"" + FIRST + "\",\"" + FIRST + "\"]}", "upload_ids"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(ErrorType.REVIEW_NOT_FOUND, "리뷰가 없거나 다른 회원의 것, 이미 삭제됨"),
				Arguments.of(ErrorType.INVALID_IMAGE_FORMAT, "올라온 파일 중에 내용이 JPEG·PNG가 아닌 것이 있음"),
				Arguments.of(ErrorType.UPLOADED_IMAGE_NOT_FOUND,
					"올린 파일이 없거나, 만료돼 지워졌거나, 이미 확정했거나, 다른 리뷰에서 발급했거나, 검사하는 사이에 바뀐 것이 있음"),
				Arguments.of(ErrorType.IMAGE_LIMIT_EXCEEDED, "이번 이미지까지 더하면 리뷰의 이미지가 10장을 넘음"));
		}

		@Test
		@DisplayName("업로드 ID를 보낸 순서로 넘기고 201과 이번에 붙인 이미지를 Location 헤더 없이 응답한다")
		void confirmsImages() throws Exception {
			given(reviewImageService.confirmImages(201L, List.of(FIRST, SECOND), MEMBER_ID))
				.willReturn(List.of(new StoredImage(301L, "https://cdn.example.com/review-301.png"),
					new StoredImage(302L, "https://cdn.example.com/review-302.jpg")));

			confirm(VALID_CONFIRMATION)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.uploaded_images[0].id").value(is(301)))
				.andExpect(jsonPath("$.data.uploaded_images[0].image_url")
					.value(is("https://cdn.example.com/review-301.png")))
				.andExpect(jsonPath("$.data.uploaded_images[1].id").value(is(302)))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(), pathParameters(reviewIdParameter()),
					requestFields(fieldWithPath("upload_ids")
						.description("발급받아 파일을 올린 업로드 ID(UUID) 목록. 1개 이상, 같은 값은 한 번만, 보낸 순서대로 붙음")),
					successResponse(
						fieldWithPath("uploaded_images[].id").description("이번에 붙인 이미지 ID. 이미지 삭제 경로의 imageId에 사용"),
						fieldWithPath("uploaded_images[].image_url").description("이미지 주소. upload_ids와 같은 순서"))));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidUploadIds")
		@DisplayName("업로드 ID가 없거나 비었거나 같은 값이 두 번 있으면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsInvalidUploadIds(String body, String field) throws Exception {
			documentError(confirm(body).andExpect(jsonPath("$.error.data[*].field").value(contains(field))),
				ErrorType.INVALID_INPUT_VALUE, "upload_ids가 없거나 비었거나, null이나 같은 값이 두 번 있음");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("본문이 null이면 서비스 호출 없이 필드를 담지 않은 400(C001)으로 거절한다")
		void rejectsNullBody() throws Exception {
			documentError(confirm("null").andExpect(jsonPath("$.error.data").value(nullValue())),
				ErrorType.INVALID_INPUT_VALUE, "본문 null(error.data도 null)");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("업로드 ID가 100개를 넘으면 값마다의 오류를 쌓지 않고 개수 오류 하나로 400(C001) 응답한다")
		void rejectsTooManyUploadIdsWithoutValidatingItems() throws Exception {
			documentError(confirm("{\"upload_ids\":[" + "null,".repeat(100) + "null]}")
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("upload_ids")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("100개 이하여야 합니다."))),
				ErrorType.INVALID_INPUT_VALUE, "upload_ids가 100개 초과(값은 검증하지 않고 error.data에 upload_ids 한 항목)");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("업로드 ID가 UUID가 아니면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableUploadId() throws Exception {
			documentError(confirm("{\"upload_ids\":[\"room.png\"]}")
				.andExpect(jsonPath("$.error.data[0].field").value(is("upload_ids[0]"))),
				ErrorType.INVALID_TYPE_VALUE, "upload_ids에 UUID가 아닌 값이 있음. error.data에 그 필드");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType errorType, String situation) throws Exception {
			willThrow(new CoreException(errorType)).given(reviewImageService)
				.confirmImages(201L, List.of(FIRST, SECOND), MEMBER_ID);

			documentError(confirm(VALID_CONFIRMATION), errorType, situation);
		}

		@Test
		@DisplayName("리뷰 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(
				mockMvc.perform(post(IMAGES, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(VALID_CONFIRMATION)),
				ErrorType.INVALID_TYPE_VALUE, "경로의 리뷰 ID가 숫자가 아님");

			then(reviewImageService).shouldHaveNoInteractions();
		}

		private ResultActions confirm(String body) throws Exception {
			return mockMvc
				.perform(post(IMAGES, 201).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}
	}

	@Nested
	@DisplayName("리뷰 이미지 삭제")
	class DeleteReviewImageTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.REVIEW_NOT_FOUND), ErrorType.REVIEW_NOT_FOUND,
					"경로의 리뷰가 없거나 다른 회원의 것(숙소 호스트 포함), 이미 삭제됨, 이미지보다 먼저 확인"),
				Arguments.of(new CoreException(ErrorType.IMAGE_NOT_FOUND), ErrorType.IMAGE_NOT_FOUND,
					"본인 리뷰 경로지만 이미지가 없거나 다른 회원의 것, 이미 삭제함"),
				Arguments.of(new CoreException(ErrorType.INVALID_INPUT), ErrorType.INVALID_INPUT,
					"본인 이미지지만 본인의 다른 리뷰 것"));
		}

		static Stream<Arguments> nonNumericIdPairs() {
			return Stream.of(Arguments.of("abc", "301"), Arguments.of("201", "abc"));
		}

		@Test
		@DisplayName("본인 리뷰의 이미지를 지우고 data를 null로 응답한다")
		void deletesImage() throws Exception {
			mockMvc.perform(delete(IMAGE, 201, 301).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("reviewId").description("이미지가 속한 리뷰 ID"),
						parameterWithName("imageId")
							.description("삭제할 이미지 ID. 확정 응답의 uploaded_images[].id나 리뷰 목록의 images[].id")),
					emptySuccessResponse()));

			then(reviewImageService).should().deleteReviewImage(201L, 301L, MEMBER_ID);
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(reviewImageService).deleteReviewImage(201L, 301L, MEMBER_ID);

			documentError(mockMvc.perform(delete(IMAGE, 201, 301).cookie(SESSION)), expected, situation);
		}

		@ParameterizedTest(name = "{0}/{1}")
		@MethodSource("nonNumericIdPairs")
		@DisplayName("리뷰 ID나 이미지 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericIds(String reviewId, String imageId) throws Exception {
			documentError(mockMvc.perform(delete(IMAGE, reviewId, imageId).cookie(SESSION)),
				ErrorType.INVALID_TYPE_VALUE, "경로의 리뷰 ID나 이미지 ID가 숫자가 아님");

			then(reviewImageService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("숙소 리뷰 조회")
	class GetReviewsTest {

		@Test
		@DisplayName("로그인 없이 숙소의 게시된 리뷰를 작성자·이미지와 함께 응답한다")
		void returnsReviews() throws Exception {
			LocalDateTime secondReviewedAt = LocalDateTime.parse("2027-01-09T08:00:00");
			String nextCursor = encodeCursor(202L, secondReviewedAt, 3);
			given(reviewService.getReviews(eq(101L), any(), eq(ReviewSortType.LATEST))).willReturn(new ReviewPage(
				List.of(
					new ReviewItem(201, 5, CONTENT, LocalDateTime.parse("2027-01-10T02:00:00.123456"), "여행자",
						"https://cdn.example.com/member-10.png",
						List.of(new StoredImage(301L, "https://cdn.example.com/review-301.png"))),
					new ReviewItem(202, 3, "조용하고 좋았어요.", secondReviewedAt, "숙박객", null, List.of())),
				new CursorResponse.PageInfo(true, nextCursor, 2)));

			mockMvc.perform(get(ACCOMMODATION_REVIEWS, 101).param("size", "2"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.reviews[0].id").value(is(201)))
				.andExpect(jsonPath("$.data.reviews[0].rating").value(is(5)))
				.andExpect(jsonPath("$.data.reviews[0].reviewed_at").value(is("2027-01-10T02:00:00.123456Z")))
				.andExpect(jsonPath("$.data.reviews[0].reviewer.id").doesNotExist())
				.andExpect(jsonPath("$.data.reviews[0].images[0].id").value(is(301)))
				.andExpect(jsonPath("$.data.reviews[0].images[0].image_url")
					.value(is("https://cdn.example.com/review-301.png")))
				.andExpect(jsonPath("$.data.reviews[1].reviewer.thumbnail_image_url").value(nullValue()))
				.andExpect(jsonPath("$.data.reviews[1].images").isArray())
				.andExpect(jsonPath("$.data.reviews[1].images").isEmpty())
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(is(nextCursor)))
				.andDo(documentHandler(
					pathParameters(
						parameterWithName("accommodationId").description("조회할 게시 숙소 ID. 없거나 게시 상태가 아니면 404(A001)")),
					queryParameters(parameterWithName("sortType").optional().description(
						"정렬. LATEST(기본, 작성 시각 내림차순, 같은 시각은 리뷰 ID 내림차순)·HIGHEST_RATING(높은 평점순)·LOWEST_RATING(낮은 평점순), 두 평점순은 평점이 같으면 작성 시각 내림차순 그다음 리뷰 ID 내림차순. 바꾸면 cursor 없이 처음부터"))
						.and(cursorParameters()),
					successResponse(
						fieldWithPath("reviews[].id").description("리뷰 ID"),
						fieldWithPath("reviews[].rating").description("현재 평점. 1~5"),
						fieldWithPath("reviews[].content").description("현재 본문"),
						fieldWithPath("reviews[].reviewed_at")
							.description("최초 작성 UTC 시각(마이크로초까지). 수정해도 바뀌지 않음"),
						fieldWithPath("reviews[].reviewer.nickname")
							.description("작성자의 현재 닉네임. 탈퇴한 작성자는 \"탈퇴한 회원\", 휴면 작성자는 원래 닉네임"),
						fieldWithPath("reviews[].reviewer.thumbnail_image_url").optional().type(JsonFieldType.STRING)
							.description("작성자의 현재 프로필 이미지. 없거나 탈퇴한 작성자면 null(휴면 작성자는 원래 이미지)"),
						fieldWithPath("reviews[].images").description("첨부 이미지. 없으면 빈 배열, 이미지 ID 오름차순"),
						fieldWithPath("reviews[].images[].id").description("이미지 ID. 이미지 삭제 경로의 imageId에 사용"),
						fieldWithPath("reviews[].images[].image_url").description("이미지 주소"))
						.andWithPrefix("data.", pageInfoFields())));

			then(reviewService).should().getReviews(eq(101L),
				argThat(request -> request.size() == 2 && request.lastId() == null), eq(ReviewSortType.LATEST));
		}

		@ParameterizedTest
		@EnumSource(ReviewSortType.class)
		@DisplayName("sortType을 그대로 넘기고 cursor는 마지막 리뷰의 ID·작성 시각·평점으로 풀어 넘긴다")
		void passesSortTypeAndDecodedCursor(ReviewSortType sortType) throws Exception {
			LocalDateTime lastCreatedAt = LocalDateTime.parse("2027-01-01T12:30:00");
			given(reviewService.getReviews(eq(101L), any(), eq(sortType)))
				.willReturn(new ReviewPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(ACCOMMODATION_REVIEWS, 101).param("sortType", sortType.name())
				.param("cursor", encodeCursor(80L, lastCreatedAt, 4)).param("size", "7"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.reviews").isArray())
				.andExpect(jsonPath("$.data.reviews").isEmpty());

			then(reviewService).should().getReviews(eq(101L),
				argThat(request -> request.size() == 7 && request.lastId() == 80L
					&& lastCreatedAt.equals(request.lastCreatedAt()) && request.lastRating() == 4),
				eq(sortType));
		}

		@Test
		@DisplayName("정렬과 크기를 생략하면 LATEST와 기본 크기로 넘긴다")
		void passesDefaults() throws Exception {
			given(reviewService.getReviews(eq(101L), any(), eq(ReviewSortType.LATEST)))
				.willReturn(new ReviewPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(ACCOMMODATION_REVIEWS, 101)).andExpect(status().isOk());

			then(reviewService).should().getReviews(eq(101L),
				argThat(request -> request.size() == CURSOR_DEFAULT_SIZE && request.lastId() == null
					&& request.lastCreatedAt() == null && request.lastRating() == null),
				eq(ReviewSortType.LATEST));
		}

		@Test
		@DisplayName("프로필 이미지가 없는 작성자의 리뷰는 이미지를 null로 응답한다")
		void writesMissingThumbnailAsNull() throws Exception {
			given(reviewService.getReviews(eq(101L), any(), eq(ReviewSortType.LATEST))).willReturn(new ReviewPage(
				List.of(new ReviewItem(203, 4, CONTENT, LocalDateTime.parse("2027-01-09T08:00:00"), "여행자", null,
					List.of())),
				new CursorResponse.PageInfo(false, null, 1)));

			mockMvc.perform(get(ACCOMMODATION_REVIEWS, 101))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.reviews[0].content").value(is(CONTENT)))
				.andExpect(jsonPath("$.data.reviews[0].reviewer.nickname").value(is("여행자")))
				.andExpect(jsonPath("$.data.reviews[0].reviewer.thumbnail_image_url").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()));
		}

		@Test
		@DisplayName("게시된 리뷰가 없으면 빈 배열을 응답한다")
		void returnsEmptyReviews() throws Exception {
			given(reviewService.getReviews(eq(999L), any(), eq(ReviewSortType.LATEST)))
				.willReturn(new ReviewPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(ACCOMMODATION_REVIEWS, 999))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.reviews").isArray())
				.andExpect(jsonPath("$.data.reviews").isEmpty())
				.andExpect(jsonPath("$.data.page_info.current_size").value(is(0)));
		}

		@Test
		@DisplayName("숙소가 없거나 게시 상태가 아니면 리뷰가 있어도 404(A001)로 응답한다")
		void rejectsUnpublishedAccommodation() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(reviewService)
				.getReviews(eq(101L), any(), eq(ReviewSortType.LATEST));

			documentError(mockMvc.perform(get(ACCOMMODATION_REVIEWS, 101)), ErrorType.ACCOMMODATION_NOT_FOUND,
				"숙소가 없거나 게시 상태가 아님(초안·게시 중단·삭제)");
		}

		@ParameterizedTest
		@ValueSource(strings = {"latest", "UNKNOWN"})
		@DisplayName("sortType이 정렬 이름으로 변환되지 않으면 400(C004)으로 거절한다")
		void rejectsUnknownSortType(String sortType) throws Exception {
			documentError(mockMvc.perform(get(ACCOMMODATION_REVIEWS, 101).param("sortType", sortType)),
				ErrorType.INVALID_TYPE_VALUE, "sortType이 LATEST·HIGHEST_RATING·LOWEST_RATING 중 하나로 변환되지 않음(대소문자 구분)");

			then(reviewService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(get(ACCOMMODATION_REVIEWS, "abc")), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 숫자가 아님");

			then(reviewService).shouldHaveNoInteractions();
		}

		private String encodeCursor(long lastId, LocalDateTime lastCreatedAt, int lastRating) {
			return new CursorEncoder(objectMapper).encode(new ReviewCursorData(lastId, lastCreatedAt, lastRating));
		}
	}
}
