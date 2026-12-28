package kr.kro.airbob.core.api.controller.v1.coupon;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.multipart;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.partWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.requestParts;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.ParameterDescriptor;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.NewPromotion;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionDetail;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionImageService;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionItem;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionPatch;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionService;
import kr.kro.airbob.core.domain.image.ImageUpload;
import kr.kro.airbob.core.domain.image.ImageUploads;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("쿠폰 이벤트 관리 API")
class PromotionAdminControllerTest extends ControllerDocsTest {

	private static final String PROMOTIONS = "/api/v1/admin/promotions";
	private static final String PROMOTION = PROMOTIONS + "/{promotionId}";
	private static final String IMAGE = PROMOTION + "/image";
	private static final String IMAGE_UPLOADS = IMAGE + "/uploads";
	private static final String IMAGE_URL = "https://cdn.example.com/promotions/7/noon.png";
	private static final String UNCHANGED = "생략하거나 null이면 유지";
	private static final String NOT_FOUND = "이벤트가 없음";
	private static final String NON_NUMERIC_ID = "경로의 이벤트 ID가 숫자가 아님";
	private static final String OUT_OF_RANGE = "이름·쿠폰 이름이 비었거나 공백만이거나 255자 초과, 설명이 1,000자 초과, 할인 값·최대 할인액·전체 수량이 1 미만, 최소 결제 금액·노출 순서가 음수, 사용 일수가 1~365 밖";
	private static final String UNREADABLE = "날짜가 YYYY-MM-DD가 아님(없는 날짜·시각이 붙은 값 포함), 발급 시각이 HH:mm이나 HH:mm:ss가 아님(24:00 포함), 할인 종류가 등록된 이름이 아님, 숫자 필드가 32비트 정수가 아님. error.data에 그 필드";
	private static final String CANNOT_OPEN = "정률 100% 초과, 발급 시작이 01:00:00 전, 발급 시작이 종료와 같거나 늦음, 종료일이 시작일보다 앞, 날짜가 1000-01-01~9999-12-31 밖";
	private static final String VALID_CREATE = """
		{"name":"매일 정오 쿠폰","coupon_name":"고객 감사 쿠폰","start_date":"2026-12-25","discount_type":"PERCENTAGE",\
		"discount_value":10,"total_quantity":100,"issue_start_time":"12:00","issue_end_time":"23:59:59","usable_days":1}""";

	@Autowired
	private PromotionService promotionService;
	@Autowired
	private PromotionImageService promotionImageService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	@Nested
	@DisplayName("이벤트 만들기")
	class CreatePromotionTest {

		@Test
		@DisplayName("보낸 값으로 이벤트를 만들고 201과 이벤트 ID를 Location 헤더 없이 응답한다")
		void createsPromotion() throws Exception {
			given(promotionService.createPromotion(any())).willReturn(7L);

			create("""
				{"name":"매일 정오 쿠폰","coupon_name":"고객 감사 쿠폰","description":"매일 정오에 100장을 드립니다.",
				"start_date":"2026-12-25","end_date":"2027-01-31","display_order":1,"discount_type":"PERCENTAGE",
				"discount_value":10,"max_discount_amount":20000,"min_payment_price":50000,"total_quantity":100,
				"issue_start_time":"12:00","issue_end_time":"23:59:59","usable_days":7}""")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(7)))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(),
					requestFields(
						fieldWithPath("name").description("이벤트 이름. 공백만은 불가, 최대 255자(UTF-16 코드 단위라 이모지는 2자)"),
						fieldWithPath("coupon_name").description("회차 쿠폰의 이름. 공백만은 불가, 최대 255자(UTF-16 코드 단위)"),
						fieldWithPath("description").optional().type(JsonFieldType.STRING)
							.description("이벤트 안내. 최대 1,000자(UTF-16 코드 단위), 생략·null이면 없음"),
						fieldWithPath("start_date").description("이벤트를 여는 첫 한국 날짜(YYYY-MM-DD)"),
						fieldWithPath("end_date").optional().type(JsonFieldType.STRING).description(
							"이벤트를 여는 마지막 한국 날짜(YYYY-MM-DD, 포함). 시작일과 같거나 이후, 생략·null이면 상시 이벤트로 9999-12-31"),
						fieldWithPath("display_order").optional().type(JsonFieldType.NUMBER).description(
							"노출 순서. 0 이상, 작은 값이 먼저이고 겹쳐도 됨. 생략·null이면 가장 큰 값보다 1 큰 값(이벤트가 없으면 1)"),
						fieldWithPath("discount_type").description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
						fieldWithPath("discount_value").description("할인 값. 정액은 원 단위 양수, 정률은 1~100"),
						fieldWithPath("max_discount_amount").optional().type(JsonFieldType.NUMBER)
							.description("정률 할인액 상한. 지정하면 1 이상, 생략·null이면 상한 없음, 정액에는 적용하지 않음"),
						fieldWithPath("min_payment_price").optional().type(JsonFieldType.NUMBER)
							.description("할인 전 숙박 금액의 하한. 지정하면 0 이상, 생략·null·0이면 하한 없음"),
						fieldWithPath("total_quantity").description("회차 하나의 전체 수량. 1 이상"),
						fieldWithPath("issue_start_time")
							.description("발급 시작의 한국 시각(HH:mm 또는 HH:mm:ss). 01:00:00 이후, 발급 종료보다 앞"),
						fieldWithPath("issue_end_time").description("발급 종료의 한국 시각(HH:mm 또는 HH:mm:ss)"),
						fieldWithPath("usable_days").description("받은 쿠폰을 쓸 수 있는 날수. 받은 날을 포함해 1~365")),
					successResponse(fieldWithPath("id").description("만든 이벤트 ID. 상세·수정·이미지 경로의 promotionId에 사용"))));

			then(promotionService).should().createPromotion(new NewPromotion("매일 정오 쿠폰", "고객 감사 쿠폰",
				"매일 정오에 100장을 드립니다.", LocalDate.parse("2026-12-25"), LocalDate.parse("2027-01-31"), 1,
				DiscountType.PERCENTAGE, 10, 20000, 50000, 100, LocalTime.of(12, 0), LocalTime.of(23, 59, 59), 7));
		}

		@ParameterizedTest
		@ValueSource(strings = {"",
			"\"description\":null,\"end_date\":null,\"display_order\":null,\"max_discount_amount\":null,\"min_payment_price\":null,"})
		@DisplayName("선택 값 다섯은 생략하든 null로 보내든 null로 넘긴다")
		void passesOmittedOrNullOptionalValuesAsNull(String optionalFields) throws Exception {
			given(promotionService.createPromotion(any())).willReturn(7L);

			create(VALID_CREATE.replace("{", "{" + optionalFields)).andExpect(status().isCreated());

			then(promotionService).should().createPromotion(new NewPromotion("매일 정오 쿠폰", "고객 감사 쿠폰", null,
				LocalDate.parse("2026-12-25"), null, null, DiscountType.PERCENTAGE, 10, null, null, 100,
				LocalTime.of(12, 0), LocalTime.of(23, 59, 59), 1));
		}

		@Test
		@DisplayName("빈 본문은 서비스 호출 없이 400(C001)과 필수 9개 필드 항목으로 거절한다")
		void rejectsEmptyBodyWithEveryRequiredField() throws Exception {
			documentError(create("{}")
				.andExpect(jsonPath("$.error.data[*].field").value(contains("coupon_name", "discount_type",
					"discount_value", "issue_end_time", "issue_start_time", "name", "start_date", "total_quantity",
					"usable_days"))),
				ErrorType.INVALID_INPUT_VALUE, "필수 필드가 없거나 null, 본문 null");

			then(promotionService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("값이 필드의 범위를 벗어나면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsOutOfRangeField() throws Exception {
			documentError(create(VALID_CREATE.replace("\"usable_days\":1", "\"usable_days\":366"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("usable_days"))),
				ErrorType.INVALID_INPUT_VALUE, OUT_OF_RANGE);

			then(promotionService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("켜짐 여부는 만들 때 받지 않아, 보내면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsActivation() throws Exception {
			documentError(create(VALID_CREATE.replace("{", "{\"is_active\":true,"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("is_active"))),
				ErrorType.INVALID_INPUT_VALUE, "is_active를 보냄. 이벤트는 늘 꺼진 채로 만들고 수정으로 켬");

			then(promotionService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("값을 그 형으로 읽지 못하면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue() throws Exception {
			documentError(create(VALID_CREATE.replace("\"2026-12-25\"", "\"2027-02-30\""))
				.andExpect(jsonPath("$.error.data[0].field").value(is("start_date"))),
				ErrorType.INVALID_TYPE_VALUE, UNREADABLE);

			then(promotionService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("서비스가 회차를 열 수 없는 값이라고 거절하면 400(CP013)으로 응답한다")
		void writesInvalidConfiguration() throws Exception {
			willThrow(new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION)).given(promotionService)
				.createPromotion(any());

			documentError(create(VALID_CREATE), ErrorType.COUPON_INVALID_CONFIGURATION, CANNOT_OPEN
				+ ", 노출 순서를 생략했는데 가장 큰 값이 이미 2147483647");
		}

		private ResultActions create(String body) throws Exception {
			return mockMvc
				.perform(post(PROMOTIONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}
	}

	@Nested
	@DisplayName("이벤트 목록 조회")
	class GetPromotionsTest {

		@Test
		@DisplayName("서비스가 정한 순서대로 모든 이벤트를 응답하고 비어 있는 선택 값은 null로 응답한다")
		void returnsPromotions() throws Exception {
			given(promotionService.getPromotions()).willReturn(List.of(promotion(true), minimalPromotion()));

			mockMvc.perform(get(PROMOTIONS).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.infos[*].id").value(contains(7, 9)))
				.andExpect(jsonPath("$.data.infos[*].is_active").value(contains(true, false)))
				.andExpect(jsonPath("$.data.infos[1].description").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].image_url").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].max_discount_amount").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].min_payment_price").value(nullValue()))
				.andDo(documentHandler(sessionCookie(), successResponse(promotionFields("infos[]."))));
		}
	}

	@Nested
	@DisplayName("이벤트 상세 조회")
	class GetPromotionTest {

		@Test
		@DisplayName("이벤트의 모든 값을 응답하고 발급 시각은 초가 0이어도 HH:mm:ss로 응답한다")
		void returnsPromotion() throws Exception {
			given(promotionService.getPromotion(7L)).willReturn(detail(false));

			mockMvc.perform(get(PROMOTION, 7).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(7)))
				.andExpect(jsonPath("$.data.name").value(is("매일 정오 쿠폰")))
				.andExpect(jsonPath("$.data.coupon_name").value(is("고객 감사 쿠폰")))
				.andExpect(jsonPath("$.data.image_url").value(is(IMAGE_URL)))
				.andExpect(jsonPath("$.data.start_date").value(is("2026-12-25")))
				.andExpect(jsonPath("$.data.end_date").value(is("9999-12-31")))
				.andExpect(jsonPath("$.data.is_active").value(is(false)))
				.andExpect(jsonPath("$.data.discount_type").value(is("PERCENTAGE")))
				.andExpect(jsonPath("$.data.issue_start_time").value(is("12:00:00")))
				.andExpect(jsonPath("$.data.issue_end_time").value(is("23:59:59")))
				.andExpect(jsonPath("$.data.usable_days").value(is(7)))
				.andExpect(jsonPath("$.data.applies_from").value(is("2026-12-28")))
				.andDo(documentHandler(sessionCookie(), pathParameters(promotionId()),
					successResponse(detailFields())));
		}

		@Test
		@DisplayName("비어 있는 선택 값과 새로 만들 날이 없는 이벤트의 적용 날짜는 null로 응답한다")
		void returnsNullForEmptyOptionalValues() throws Exception {
			given(promotionService.getPromotion(9L)).willReturn(new PromotionDetail(minimalPromotion(), null));

			mockMvc.perform(get(PROMOTION, 9).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.description").value(nullValue()))
				.andExpect(jsonPath("$.data.image_url").value(nullValue()))
				.andExpect(jsonPath("$.data.max_discount_amount").value(nullValue()))
				.andExpect(jsonPath("$.data.min_payment_price").value(nullValue()))
				.andExpect(jsonPath("$.data.applies_from").value(nullValue()));
		}

		@Test
		@DisplayName("없는 이벤트면 404(CP020)로 응답한다")
		void writesNotFound() throws Exception {
			willThrow(new CoreException(ErrorType.PROMOTION_NOT_FOUND)).given(promotionService).getPromotion(7L);

			documentError(mockMvc.perform(get(PROMOTION, 7).cookie(SESSION)), ErrorType.PROMOTION_NOT_FOUND, NOT_FOUND);
		}

		@Test
		@DisplayName("이벤트 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(get(PROMOTION, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				NON_NUMERIC_ID);

			then(promotionService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("이벤트 수정")
	class UpdatePromotionTest {

		private static final PromotionPatch EMPTY_PATCH = new PromotionPatch(null, null, null, null, null, null, null,
			null, null, null, null, null, null, null, null);

		static Stream<Arguments> serviceErrors() {
			return Stream.of(Arguments.of(ErrorType.PROMOTION_NOT_FOUND, NOT_FOUND),
				Arguments.of(ErrorType.COUPON_INVALID_CONFIGURATION,
					"수정한 뒤의 이벤트가 " + CANNOT_OPEN + ". 함께 보낸 값도 바뀌지 않음"),
				Arguments.of(ErrorType.PROMOTION_IMAGE_REQUIRED, "이미지가 없는 이벤트를 켬. 함께 보낸 값도 바뀌지 않음"),
				Arguments.of(ErrorType.PROMOTION_PERIOD_EXCLUDES_COUPON,
					"이미 만든 회차가 기간 밖에 남게 시작일이나 종료일을 바꿈. 함께 보낸 값도 바뀌지 않음"),
				Arguments.of(ErrorType.COUPON_ISSUANCE_UNAVAILABLE,
					"재고를 준비한 회차가 있는 이벤트를 켜거나 끄는데 발급 저장소에서 발급이 멈춘 것을 확인하지 못함. 함께 보낸 값도 바뀌지 않음"));
		}

		@Test
		@DisplayName("보낸 필드만 서비스에 넘기고 수정된 이벤트를 상세 조회와 같은 모양으로 응답한다")
		void updatesPromotion() throws Exception {
			given(promotionService.updatePromotion(7L, new PromotionPatch(null, null, null, null,
				LocalDate.parse("9999-12-31"), true, null, null, null, null, null, null, LocalTime.of(12, 0), null, 7)))
				.willReturn(detail(true));

			update("{\"end_date\":\"9999-12-31\",\"is_active\":true,\"issue_start_time\":\"12:00\",\"usable_days\":7}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.is_active").value(is(true)))
				.andExpect(jsonPath("$.data.end_date").value(is("9999-12-31")))
				.andDo(documentHandler(sessionCookie(), pathParameters(promotionId()),
					requestFields(
						optionalField("name", JsonFieldType.STRING, "이벤트 이름. 공백만은 불가, 최대 255자(UTF-16 코드 단위)"),
						optionalField("coupon_name", JsonFieldType.STRING, "회차 쿠폰의 이름. 공백만은 불가, 최대 255자(UTF-16 코드 단위)"),
						optionalField("description", JsonFieldType.STRING,
							"이벤트 안내. 최대 1,000자(UTF-16 코드 단위), 비우려면 빈 문자열"),
						optionalField("start_date", JsonFieldType.STRING, "이벤트를 여는 첫 한국 날짜(YYYY-MM-DD)"),
						optionalField("end_date", JsonFieldType.STRING,
							"이벤트를 여는 마지막 한국 날짜(YYYY-MM-DD, 포함). 상시 이벤트로 바꾸려면 9999-12-31"),
						optionalField("is_active", JsonFieldType.BOOLEAN,
							"이벤트의 켜짐 여부. 켜려면 이미지가 있어야 함. 끄면 회차의 발급이 멈추고, 켜면 이어서 발급"),
						optionalField("display_order", JsonFieldType.NUMBER, "노출 순서. 0 이상, 겹쳐도 됨"),
						optionalField("discount_type", JsonFieldType.STRING, "할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
						optionalField("discount_value", JsonFieldType.NUMBER, "할인 값. 1 이상, 수정 뒤 할인 종류가 정률이면 100 이하"),
						optionalField("max_discount_amount", JsonFieldType.NUMBER,
							"정률 할인액 상한. 1 이상, null로 상한을 없앨 수 없음"),
						optionalField("min_payment_price", JsonFieldType.NUMBER, "할인 전 숙박 금액의 하한. 0 이상, 0이면 하한 없음"),
						optionalField("total_quantity", JsonFieldType.NUMBER, "회차 하나의 전체 수량. 1 이상"),
						optionalField("issue_start_time", JsonFieldType.STRING,
							"발급 시작의 한국 시각(HH:mm 또는 HH:mm:ss). 01:00:00 이후, 발급 종료보다 앞"),
						optionalField("issue_end_time", JsonFieldType.STRING, "발급 종료의 한국 시각(HH:mm 또는 HH:mm:ss)"),
						optionalField("usable_days", JsonFieldType.NUMBER, "받은 쿠폰을 쓸 수 있는 날수. 받은 날을 포함해 1~365")),
					successResponse(detailFields())));
		}

		@Test
		@DisplayName("명시한 null은 생략과 같이 null로 넘긴다")
		void passesExplicitNulls() throws Exception {
			given(promotionService.updatePromotion(7L, EMPTY_PATCH)).willReturn(detail(false));

			update("""
				{"name":null,"coupon_name":null,"description":null,"start_date":null,"end_date":null,"is_active":null,
				"display_order":null,"discount_type":null,"discount_value":null,"max_discount_amount":null,
				"min_payment_price":null,"total_quantity":null,"issue_start_time":null,"issue_end_time":null,
				"usable_days":null}""")
				.andExpect(status().isOk());

			then(promotionService).should().updatePromotion(7L, EMPTY_PATCH);
		}

		@Test
		@DisplayName("보낸 값이 필드의 범위를 벗어나면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsOutOfRangeField() throws Exception {
			documentError(update("{\"name\":\"   \"}").andExpect(jsonPath("$.error.data[0].field").value(is("name"))),
				ErrorType.INVALID_INPUT_VALUE, OUT_OF_RANGE + ", 본문 null");

			then(promotionService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("이미지 주소는 업로드로만 바뀌어, 보내면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsImageUrl() throws Exception {
			documentError(update("{\"image_url\":\"" + IMAGE_URL + "\"}")
				.andExpect(jsonPath("$.error.data[0].field").value(is("image_url"))),
				ErrorType.INVALID_INPUT_VALUE, "image_url을 보냄. 이미지는 업로드 API로 바꿈");

			then(promotionService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@CsvSource(delimiter = '|', value = {"{\"is_active\":\"on\"}|is_active", "{\"end_date\":\"\"}|end_date"})
		@DisplayName("보낸 값을 그 형으로 읽지 못하면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String body, String field) throws Exception {
			documentError(update(body).andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE, UNREADABLE + ", 켜짐 여부가 true·false가 아님");

			then(promotionService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 수정을 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType errorType, String situation) throws Exception {
			willThrow(new CoreException(errorType)).given(promotionService).updatePromotion(eq(7L), any());

			documentError(update("{\"is_active\":true}"), errorType, situation);
		}

		@Test
		@DisplayName("이벤트 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(
				mockMvc.perform(
					patch(PROMOTION, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("{}")),
				ErrorType.INVALID_TYPE_VALUE, NON_NUMERIC_ID);

			then(promotionService).shouldHaveNoInteractions();
		}

		private ResultActions update(String body) throws Exception {
			return mockMvc
				.perform(patch(PROMOTION, 7).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}

		private FieldDescriptor optionalField(String path, JsonFieldType type, String description) {
			return fieldWithPath(path).optional().type(type).description(description + ". " + UNCHANGED);
		}
	}

	@Nested
	@DisplayName("이벤트 삭제")
	class DeletePromotionTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(ErrorType.PROMOTION_NOT_FOUND, "이벤트가 없거나 이미 삭제함"),
				Arguments.of(ErrorType.PROMOTION_STILL_ACTIVE, "이벤트가 켜져 있음. 회차가 있어도 이 오류로 응답"),
				Arguments.of(ErrorType.PROMOTION_HAS_COUPON, "꺼진 이벤트에 회차가 있음. 비활성이거나 끝난 회차 포함"));
		}

		@Test
		@DisplayName("이벤트를 지우고 data를 null로 응답한다")
		void deletesPromotion() throws Exception {
			mockMvc.perform(delete(PROMOTION, 7).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), pathParameters(promotionId()), emptySuccessResponse()));

			then(promotionService).should().deletePromotion(7L);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType errorType, String situation) throws Exception {
			willThrow(new CoreException(errorType)).given(promotionService).deletePromotion(7L);

			documentError(mockMvc.perform(delete(PROMOTION, 7).cookie(SESSION)), errorType, situation);
		}

		@Test
		@DisplayName("이벤트 ID가 숫자가 아니면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(delete(PROMOTION, "abc").cookie(SESSION))
				.andExpect(jsonPath("$.error.data[0].field").value(is("promotionId"))),
				ErrorType.INVALID_TYPE_VALUE, NON_NUMERIC_ID);

			then(promotionService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("이벤트 이미지 업로드 주소 발급")
	class IssueImageUploadTest {

		private static final String VALID_FILE = "{\"content_type\":\"image/png\",\"size\":348160}";

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(ErrorType.PROMOTION_NOT_FOUND, NOT_FOUND),
				Arguments.of(ErrorType.EMPTY_IMAGE_FILE, "size가 1보다 작음"),
				Arguments.of(ErrorType.INVALID_IMAGE_FORMAT, "content_type이 image/jpeg·image/png가 아님"),
				Arguments.of(ErrorType.UPLOAD_SIZE_EXCEEDED, "size가 10MiB(10,485,760)를 넘음"));
		}

		@Test
		@DisplayName("파일의 형식과 크기를 넘기고 200과 업로드 ID, 업로드 주소, UTC 만료 시각을 응답한다")
		void issuesImageUpload() throws Exception {
			UUID uploadId = UUID.fromString("7f0c8a52-6f0b-4a43-9c39-0d6a1f5b2e11");
			String uploadUrl = "https://storage.example.com/uploads/promotions/7/" + uploadId
				+ "?X-Amz-Expires=600&X-Amz-Signature=example";
			given(promotionImageService.issueImageUpload(7L, new NewImageUpload("image/png", 348_160)))
				.willReturn(new ImageUploads(List.of(new ImageUpload(uploadId, uploadUrl)),
					Instant.parse("2026-12-28T03:10:00Z")));

			issue(VALID_FILE)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.upload_id").value(is(uploadId.toString())))
				.andExpect(jsonPath("$.data.upload_url").value(is(uploadUrl)))
				.andExpect(jsonPath("$.data.expires_at").value(is("2026-12-28T03:10:00Z")))
				.andDo(documentHandler(sessionCookie(), pathParameters(promotionId()),
					requestFields(
						fieldWithPath("content_type").description("올릴 파일의 형식. image/jpeg 또는 image/png"),
						fieldWithPath("size").description("올릴 파일의 크기(바이트). 1 이상, 최대 10MiB(10,485,760)")),
					successResponse(
						fieldWithPath("upload_id").description("올린 뒤 확정할 때 보내는 업로드 ID"),
						fieldWithPath("upload_url").description("파일을 PUT으로 보낼 이미지 저장소의 주소"),
						fieldWithPath("expires_at").description("업로드 주소가 만료되는 시각(UTC). 발급한 지 10분 뒤"))));
		}

		@Test
		@DisplayName("빈 본문은 서비스 호출 없이 400(C001)과 빠진 두 필드로 거절한다")
		void rejectsEmptyBody() throws Exception {
			documentError(issue("{}")
				.andExpect(jsonPath("$.error.data[*].field").value(contains("content_type", "size"))),
				ErrorType.INVALID_INPUT_VALUE, "content_type이나 size가 없거나 null, 본문 null");

			then(promotionImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("크기가 정수가 아니면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableSize() throws Exception {
			documentError(issue("{\"content_type\":\"image/png\",\"size\":1.5}")
				.andExpect(jsonPath("$.error.data[0].field").value(is("size"))),
				ErrorType.INVALID_TYPE_VALUE, "size가 정수가 아님. error.data에 그 필드");

			then(promotionImageService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType errorType, String situation) throws Exception {
			willThrow(new CoreException(errorType)).given(promotionImageService).issueImageUpload(eq(7L), any());

			documentError(issue(VALID_FILE), errorType, situation);
		}

		@Test
		@DisplayName("이벤트 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(
				mockMvc.perform(post(IMAGE_UPLOADS, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(VALID_FILE)),
				ErrorType.INVALID_TYPE_VALUE, NON_NUMERIC_ID);

			then(promotionImageService).shouldHaveNoInteractions();
		}

		private ResultActions issue(String body) throws Exception {
			return mockMvc.perform(
				post(IMAGE_UPLOADS, 7).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}
	}

	@Nested
	@DisplayName("이벤트 이미지 업로드")
	class UploadImageTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.PROMOTION_NOT_FOUND), ErrorType.PROMOTION_NOT_FOUND,
					NOT_FOUND),
				Arguments.of(new CoreException(ErrorType.EMPTY_IMAGE_FILE), ErrorType.EMPTY_IMAGE_FILE, "빈 파일"),
				Arguments.of(new CoreException(ErrorType.INVALID_IMAGE_FORMAT), ErrorType.INVALID_IMAGE_FORMAT,
					"파일 파트의 Content-Type이 image/jpeg·image/png가 아니거나 내용이 JPEG·PNG가 아님. 이벤트의 이미지는 그대로"),
				Arguments.of(new MaxUploadSizeExceededException(10 * 1024 * 1024), ErrorType.UPLOAD_SIZE_EXCEEDED,
					"파일이 10MiB를 넘거나 요청 전체가 20MiB를 넘음"));
		}

		@Test
		@DisplayName("image 파트를 넘기고 200과 새 이미지 주소를 응답한다")
		void uploadsImage() throws Exception {
			given(promotionImageService.uploadImage(eq(7L), any())).willReturn(IMAGE_URL);

			mockMvc.perform(multipart(IMAGE, 7).file(image()).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.image_url").value(is(IMAGE_URL)))
				.andDo(documentHandler(sessionCookie(), pathParameters(promotionId()),
					requestParts(partWithName("image")
						.description("이미지 파일 하나. 파트의 Content-Type은 image/jpeg 또는 image/png, 최대 10MiB")),
					successResponse(fieldWithPath("image_url").description("새 이미지 주소"))));

			then(promotionImageService).should().uploadImage(eq(7L),
				argThat(file -> "noon.png".equals(file.getOriginalFilename())));
		}

		@Test
		@DisplayName("image 파트가 없으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsMissingImagePart() throws Exception {
			documentError(mockMvc.perform(multipart(IMAGE, 7).cookie(SESSION))
				.andExpect(jsonPath("$.error.data[0].field").value(is("image"))),
				ErrorType.INVALID_INPUT_VALUE, "image 파트가 없음");

			then(promotionImageService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스나 multipart 처리가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(Exception exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(promotionImageService).uploadImage(eq(7L), any());

			documentError(mockMvc.perform(multipart(IMAGE, 7).file(image()).cookie(SESSION)), expected, situation);
		}

		@Test
		@DisplayName("이벤트 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(multipart(IMAGE, "abc").file(image()).cookie(SESSION)),
				ErrorType.INVALID_TYPE_VALUE, NON_NUMERIC_ID);

			then(promotionImageService).shouldHaveNoInteractions();
		}

		private static MockMultipartFile image() {
			return new MockMultipartFile("image", "noon.png", MediaType.IMAGE_PNG_VALUE,
				new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1});
		}
	}

	/** 선택 값까지 모두 있는 상시 이벤트 */
	private static PromotionItem promotion(boolean active) {
		return new PromotionItem(7L, "매일 정오 쿠폰", "고객 감사 쿠폰", "매일 정오에 100장을 드립니다.", IMAGE_URL,
			LocalDate.parse("2026-12-25"), LocalDate.parse("9999-12-31"), active, 1, DiscountType.PERCENTAGE, 10, 20000,
			50000, 100, LocalTime.of(12, 0), LocalTime.of(23, 59, 59), 7);
	}

	private static PromotionDetail detail(boolean active) {
		return new PromotionDetail(promotion(active), LocalDate.parse("2026-12-28"));
	}

	/** 선택 값이 모두 비어 있는 이벤트 */
	private static PromotionItem minimalPromotion() {
		return new PromotionItem(9L, "새해 쿠폰", "새해 감사 쿠폰", null, null, LocalDate.parse("2027-01-01"),
			LocalDate.parse("2027-01-03"), false, 2, DiscountType.FIXED_AMOUNT, 5000, null, null, 50,
			LocalTime.of(10, 0),
			LocalTime.of(18, 0), 1);
	}

	private static ParameterDescriptor promotionId() {
		return parameterWithName("promotionId").description("이벤트 ID");
	}

	private static FieldDescriptor[] detailFields() {
		return Stream.concat(Stream.of(promotionFields("")), Stream.of(
			fieldWithPath("applies_from").optional().type(JsonFieldType.STRING).description(
				"지금 이벤트 값으로 회차를 만들 수 있는 첫 한국 날짜(YYYY-MM-DD). 기간 밖의 날, 회차가 있는 날, 이벤트의 발급 시작 시각이 된 오늘은 건너뜀. 없으면 null")))
			.toArray(FieldDescriptor[]::new);
	}

	private static FieldDescriptor[] promotionFields(String prefix) {
		return new FieldDescriptor[] {
			fieldWithPath(prefix + "id").description("이벤트 ID"),
			fieldWithPath(prefix + "name").description("이벤트 이름"),
			fieldWithPath(prefix + "coupon_name").description("회차 쿠폰의 이름"),
			fieldWithPath(prefix + "description").optional().type(JsonFieldType.STRING)
				.description("이벤트 안내. 없으면 null, 비웠으면 빈 문자열"),
			fieldWithPath(prefix + "image_url").optional().type(JsonFieldType.STRING)
				.description("이미지 주소. 올리기 전이면 null"),
			fieldWithPath(prefix + "start_date").description("이벤트를 여는 첫 한국 날짜(YYYY-MM-DD)"),
			fieldWithPath(prefix + "end_date")
				.description("이벤트를 여는 마지막 한국 날짜(YYYY-MM-DD, 포함). 상시 이벤트면 9999-12-31"),
			fieldWithPath(prefix + "is_active").description("이벤트의 켜짐 여부"),
			fieldWithPath(prefix + "display_order").description("노출 순서. 작은 값이 먼저, 같으면 나중에 만든 이벤트가 먼저"),
			fieldWithPath(prefix + "discount_type").description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
			fieldWithPath(prefix + "discount_value").description("할인 값. 정액은 원, 정률은 퍼센트"),
			fieldWithPath(prefix + "max_discount_amount").optional().type(JsonFieldType.NUMBER)
				.description("정률 할인액 상한. null이면 상한 없음, 정액에는 적용하지 않음"),
			fieldWithPath(prefix + "min_payment_price").optional().type(JsonFieldType.NUMBER)
				.description("할인 전 숙박 금액의 하한. null이면 하한 없음"),
			fieldWithPath(prefix + "total_quantity").description("회차 하나의 전체 수량"),
			fieldWithPath(prefix + "issue_start_time").description("발급 시작의 한국 시각(HH:mm:ss, 포함)"),
			fieldWithPath(prefix + "issue_end_time").description("발급 종료의 한국 시각(HH:mm:ss, 제외)"),
			fieldWithPath(prefix + "usable_days").description("받은 쿠폰을 쓸 수 있는 날수. 받은 날 포함")};
	}
}
