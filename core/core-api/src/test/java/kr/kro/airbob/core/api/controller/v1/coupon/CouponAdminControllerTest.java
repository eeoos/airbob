package kr.kro.airbob.core.api.controller.v1.coupon;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.PathParametersSnippet;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.coupon.CouponPatch;
import kr.kro.airbob.core.domain.coupon.CouponService;
import kr.kro.airbob.core.domain.coupon.CouponStockPreparationService;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.NewCoupon;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("쿠폰 관리 API")
class CouponAdminControllerTest extends ControllerDocsTest {

	private static final String COUPONS = "/api/v1/admin/coupons";
	private static final String COUPON = COUPONS + "/{couponId}";
	private static final String QUANTITY = COUPON + "/quantity";
	private static final String PREPARE = COUPON + "/stock/prepare";
	private static final String TIME = "YYYY-MM-DDTHH:mm:ss(소수 초 1~9자리 선택)에 Z 또는 ±HH:MM을 붙인 문자열. "
		+ "UTC로 바꾸고 마이크로초로 반올림해 검증·저장, UTC 1000~9999년";
	private static final String UNCHANGED = "생략하거나 null이면 유지";
	private static final String VALID_CREATE = """
		{"name":"겨울 여행 할인","discount_type":"FIXED_AMOUNT","discount_value":1000,
		"issue_start_at":"2027-01-01T00:00:00Z","issue_end_at":"2027-01-31T00:00:00Z",
		"usable_from":"2027-01-01T00:00:00Z","usable_until":"2027-02-28T00:00:00Z",
		"is_active":true,"total_quantity":100}""";
	// UTF-16 코드 단위로 255자(이모지 하나는 2자)
	private static final String NAME_OF_255_UNITS = "😀".repeat(127) + "가";

	@Autowired
	private CouponService couponService;
	@Autowired
	private CouponStockPreparationService couponStockPreparationService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	private static PathParametersSnippet couponIdParameter() {
		return pathParameters(parameterWithName("couponId").description("캠페인 ID. 생성 응답의 data.id나 캠페인 목록의 id"));
	}

	static Stream<Arguments> unreadableValues() {
		return Stream.of(
			Arguments.of("오프셋 없는 시각", "{\"issue_end_at\":\"2027-01-01T00:30:00\"}", "issue_end_at"),
			Arguments.of("날짜만 있는 시각", "{\"issue_end_at\":\"2027-01-01\"}", "issue_end_at"),
			Arguments.of("콜론 없는 오프셋", "{\"issue_end_at\":\"2027-01-01T00:30:00+0900\"}", "issue_end_at"),
			Arguments.of("없는 할인 종류", "{\"discount_type\":\"UNKNOWN\"}", "discount_type"),
			Arguments.of("숫자 할인 종류", "{\"discount_type\":0}", "discount_type"),
			Arguments.of("소문자 할인 종류", "{\"discount_type\":\"percentage\"}", "discount_type"),
			Arguments.of("32비트를 넘는 수량", "{\"total_quantity\":2147483648}", "total_quantity"),
			Arguments.of("숫자가 아닌 할인 값", "{\"discount_value\":\"abc\"}", "discount_value"),
			Arguments.of("소수 할인 값", "{\"discount_value\":10.5}", "discount_value"),
			Arguments.of("true·false가 아닌 활성 여부", "{\"is_active\":\"yes\"}", "is_active"));
	}

	private static String fieldErrorSituation() {
		return "필수 9개(이름·할인 종류·할인 값·시각 4개·활성 여부·전체 수량) 누락·null, 이름 공백만·255자 초과, 설명 255자 초과, "
			+ "할인 값·전체 수량·최대 할인액이 1 미만, 최소 결제 금액 음수, error.data에 그 필드(길이는 UTF-16 코드 단위)";
	}

	private static String unreadableSituation() {
		return "값을 그 형으로 읽지 못함(오프셋 없거나 표기가 다른 시각, 정의되지 않았거나 숫자·소문자인 할인 종류, "
			+ "32비트를 넘거나 정수가 아닌 숫자, true·false로 읽히지 않는 활성 여부), error.data에 그 필드";
	}

	@Nested
	@DisplayName("쿠폰 생성")
	class CreateCouponTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(Arguments.of(new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION),
				ErrorType.COUPON_INVALID_CONFIGURATION,
				"필드 사이 조건 위반: 정률 할인 값이 100 초과, 기간 순서 위반, 발급 시작이 현재 이후가 아님, 시각이 UTC 1000~9999년 밖(마이크로초 반올림 포함), 발급 시작이 한국 시간으로 event_date의 01:00:00부터 그날 끝까지가 아님"),
				Arguments.of(new CoreException(ErrorType.COUPON_EVENT_DATE_DUPLICATE),
					ErrorType.COUPON_EVENT_DATE_DUPLICATE,
					"event_date가 같은 캠페인이 이미 있음(비활성·종료된 캠페인 포함). 만들지 않음"));
		}

		static Stream<Arguments> invalidFields() {
			return Stream.of(
				Arguments.of("빈 이름", VALID_CREATE.replace("겨울 여행 할인", ""), "name"),
				Arguments.of("공백만 있는 이름", VALID_CREATE.replace("겨울 여행 할인", "   "), "name"),
				Arguments.of("UTF-16 256자 이름", VALID_CREATE.replace("겨울 여행 할인", "😀".repeat(128)), "name"),
				Arguments.of("256자 설명", VALID_CREATE.replace("{", "{\"description\":\"" + "설".repeat(256) + "\","),
					"description"),
				Arguments.of("0인 할인 값", VALID_CREATE.replace("\"discount_value\":1000", "\"discount_value\":0"),
					"discount_value"),
				Arguments.of("음수 할인 값", VALID_CREATE.replace("\"discount_value\":1000", "\"discount_value\":-1"),
					"discount_value"),
				Arguments.of("0인 전체 수량", VALID_CREATE.replace("\"total_quantity\":100", "\"total_quantity\":0"),
					"total_quantity"),
				Arguments.of("음수 최소 결제 금액", VALID_CREATE.replace("{", "{\"min_payment_price\":-1,"),
					"min_payment_price"),
				Arguments.of("음수 최대 할인액", VALID_CREATE.replace("{", "{\"max_discount_amount\":-1,"),
					"max_discount_amount"),
				Arguments.of("0인 정액 쿠폰 최대 할인액", VALID_CREATE.replace("{", "{\"max_discount_amount\":0,"),
					"max_discount_amount"),
				Arguments.of("0인 정률 쿠폰 최대 할인액",
					VALID_CREATE.replace("\"FIXED_AMOUNT\",\"discount_value\":1000",
						"\"PERCENTAGE\",\"discount_value\":10,\"max_discount_amount\":0"),
					"max_discount_amount"),
				Arguments.of("null 활성 여부", VALID_CREATE.replace("\"is_active\":true", "\"is_active\":null"),
					"is_active"),
				Arguments.of("발급 시작 누락", VALID_CREATE.replace("\"issue_start_at\":\"2027-01-01T00:00:00Z\",", ""),
					"issue_start_at"));
		}

		@Test
		@DisplayName("오프셋이 있는 시각을 UTC로 바꿔 캠페인을 만들고 201과 캠페인 ID를 Location 헤더 없이 응답한다")
		void createsCoupon() throws Exception {
			given(couponService.createCoupon(any())).willReturn(101L);

			mockMvc
				.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(
					"""
						{"name":"겨울 여행 할인","description":"숙박 예약 할인 쿠폰","discount_type":"PERCENTAGE","discount_value":10,
						"min_payment_price":10000,"max_discount_amount":5000,"issue_start_at":"2027-01-01T09:00:00.123456+09:00",
						"issue_end_at":"2027-01-31T00:00:00Z","usable_from":"2027-01-01T00:00:00Z","usable_until":"2027-02-28T00:00:00Z",
						"is_active":true,"total_quantity":100,"event_date":"2027-01-01"}"""))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(101)))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(),
					requestFields(
						fieldWithPath("name").description("쿠폰 이름. 공백만은 불가, 최대 255자(UTF-16 코드 단위라 이모지는 2자)"),
						fieldWithPath("description").optional().type(JsonFieldType.STRING)
							.description("쿠폰 안내. 최대 255자(UTF-16 코드 단위), 생략·null이면 없음"),
						fieldWithPath("discount_type").description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
						fieldWithPath("discount_value").description("할인 값. 정액은 원 단위 양수, 정률은 1~100"),
						fieldWithPath("min_payment_price").optional().type(JsonFieldType.NUMBER)
							.description("할인 전 숙박 금액의 하한. 지정하면 0 이상, 생략·null·0이면 하한 없음"),
						fieldWithPath("max_discount_amount").optional().type(JsonFieldType.NUMBER)
							.description("정률 할인액 상한. 지정하면 1 이상(정액 쿠폰도), 생략·null이면 상한 없음, 정액에는 적용하지 않음"),
						fieldWithPath("issue_start_at").description("발급 시작(포함). 현재보다 미래, 발급 종료보다 이전. " + TIME),
						fieldWithPath("issue_end_at").description("발급 종료(제외). " + TIME),
						fieldWithPath("usable_from").description("사용 시작(포함). 사용 종료보다 이전. " + TIME),
						fieldWithPath("usable_until").description("사용 종료(제외). 발급 종료와 같거나 이후. " + TIME),
						fieldWithPath("is_active").description("캠페인 활성 여부. 재고 준비·발급·사용에는 true가 필요"),
						fieldWithPath("total_quantity").description("전체 수량. 양수, 무제한(null)은 만들 수 없음"),
						fieldWithPath("event_date").optional().type(JsonFieldType.STRING).description(
							"매일 여는 이벤트 캠페인의 한국 날짜(YYYY-MM-DD). 한 날짜에 하나뿐이고 만든 뒤에는 바꿀 수 없음, 발급 시작은 한국 시간으로 이 날짜의 01:00:00 이후 그날 안. 생략·null이면 일반 캠페인")),
					successResponse(fieldWithPath("id").description("만든 캠페인 ID. 재고 준비·수정·삭제 경로의 couponId에 사용"))));

			then(couponService).should().createCoupon(new NewCoupon("겨울 여행 할인", "숙박 예약 할인 쿠폰",
				DiscountType.PERCENTAGE, 10, 10000, 5000, Instant.parse("2027-01-01T00:00:00.123456Z"),
				Instant.parse("2027-01-31T00:00:00Z"), Instant.parse("2027-01-01T00:00:00Z"),
				Instant.parse("2027-02-28T00:00:00Z"), true, 100, LocalDate.parse("2027-01-01")));
		}

		@ParameterizedTest(name = "[{index}] {0}")
		@ValueSource(strings = {"",
			",\"description\":null,\"min_payment_price\":null,\"max_discount_amount\":null,\"event_date\":null"})
		@DisplayName("선택 값 4개는 생략하든 명시적 null로 보내든 null로 넘긴다")
		void passesOmittedOrNullOptionalValuesAsNull(String optionalFields) throws Exception {
			given(couponService.createCoupon(any())).willReturn(101L);

			mockMvc.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"겨울 여행 할인","discount_type":"FIXED_AMOUNT","discount_value":1000,
				"issue_start_at":"2027-01-01T00:00:00Z","issue_end_at":"2027-01-31T00:00:00Z",
				"usable_from":"2027-01-01T00:00:00Z","usable_until":"2027-02-28T00:00:00Z",
				"is_active":true,"total_quantity":100""" + optionalFields + "}"))
				.andExpect(status().isCreated());

			then(couponService).should().createCoupon(new NewCoupon("겨울 여행 할인", null, DiscountType.FIXED_AMOUNT,
				1000, null, null, Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2027-01-31T00:00:00Z"),
				Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2027-02-28T00:00:00Z"), true, 100, null));
		}

		@Test
		@DisplayName("빈 본문은 서비스 호출 없이 400(C001)과 필수 9개 필드 항목으로 거절한다")
		void rejectsEmptyBodyWithEveryRequiredField() throws Exception {
			documentError(mockMvc.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(jsonPath("$.error.data[*].field").value(contains("discount_type", "discount_value",
					"is_active", "issue_end_at", "issue_start_at", "name", "total_quantity", "usable_from",
					"usable_until"))),
				ErrorType.INVALID_INPUT_VALUE, fieldErrorSituation());

			then(couponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidFields")
		@DisplayName("필드 하나만 보고 판정하는 조건을 어기면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsInvalidField(String label, String body, String field) throws Exception {
			documentError(mockMvc.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_INPUT_VALUE, fieldErrorSituation());

			then(couponService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("이름은 UTF-16 코드 단위로 255자(이모지 127개와 한 글자)까지 받는다")
		void acceptsNameOf255Utf16Units() throws Exception {
			given(couponService.createCoupon(any())).willReturn(101L);

			mockMvc.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(VALID_CREATE.replace("겨울 여행 할인", NAME_OF_255_UNITS)))
				.andExpect(status().isCreated());

			then(couponService).should().createCoupon(new NewCoupon(NAME_OF_255_UNITS, null, DiscountType.FIXED_AMOUNT,
				1000, null, null, Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2027-01-31T00:00:00Z"),
				Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2027-02-28T00:00:00Z"), true, 100, null));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.coupon.CouponAdminControllerTest#unreadableValues")
		@DisplayName("시각·할인 종류·숫자·활성 여부를 그 형으로 읽지 못하면 바꿔 받지 않고 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String label, String body, String field) throws Exception {
			documentError(mockMvc.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)).andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE, unreadableSituation());

			then(couponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"2027-02-30", "2027-1-1", "2027-01-01T00:00:00Z", ""})
		@DisplayName("이벤트 날짜를 YYYY-MM-DD 날짜로 읽지 못하면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableEventDate(String eventDate) throws Exception {
			documentError(mockMvc.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(VALID_CREATE.replace("{", "{\"event_date\":\"" + eventDate + "\",")))
				.andExpect(jsonPath("$.error.data[0].field").value(is("event_date"))),
				ErrorType.INVALID_TYPE_VALUE, "event_date가 YYYY-MM-DD 날짜가 아님(없는 날짜 포함), error.data에 그 필드");

			then(couponService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("본문이 JSON null이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsNullBody() throws Exception {
			documentError(mockMvc.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("null")), ErrorType.INVALID_INPUT_VALUE, "본문 null");

			then(couponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 설정을 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(couponService).createCoupon(any());

			documentError(mockMvc.perform(post(COUPONS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(VALID_CREATE)), expected, situation);
		}
	}

	@Nested
	@DisplayName("쿠폰 설정 수정")
	class UpdateCouponTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.COUPON_NOT_FOUND), ErrorType.COUPON_NOT_FOUND, "캠페인이 없음"),
				Arguments.of(new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION),
					ErrorType.COUPON_INVALID_CONFIGURATION,
					"보낸 값과 기존 값을 병합한 설정이 필드 사이 조건(정률 할인 값 100 이하, 기간 순서)에 맞지 않음, 기존과 다른 issue_start_at이 현재 이후가 아님(보내지 않거나 기존과 같으면 확인하지 않음), 시각이 UTC 1000~9999년 밖, 이벤트 캠페인의 발급 시작을 이벤트 날짜의 01:00:00부터 그날 끝까지(한국 시간)를 벗어나게 바꿈"),
				Arguments.of(new CoreException(ErrorType.COUPON_CONFIGURATION_LOCKED),
					ErrorType.COUPON_CONFIGURATION_LOCKED,
					"발급 시작 뒤나 발급 내역이 있는데 허용하지 않는 변경이 섞임: 할인 종류·발급 시작·활성 여부·전체 수량 변경, 발급 종료 늦추기, 회원에게 불리한 할인 조건·사용 기간. 함께 보낸 값도 바뀌지 않음"),
				Arguments.of(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE),
					ErrorType.COUPON_ISSUANCE_UNAVAILABLE,
					"준비된 캠페인의 시작 전 수정이나 발급 종료 앞당기기인데 발급 저장소가 응답하지 않음. 설정은 바뀌지 않았으므로 잠시 뒤 다시 요청. 발급이 잠깐 멈췄다가 원래 설정으로 저절로 다시 열릴 수 있음"));
		}

		@Test
		@DisplayName("보낸 항목만 바꾸도록 시각을 UTC로 바꿔 넘기고 data를 null로 응답한다")
		void updatesCoupon() throws Exception {
			mockMvc.perform(patch(COUPON, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("""
				{"description":"쿠폰 안내 수정","issue_end_at":"2027-02-01T00:00:00+09:00","total_quantity":200}"""))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), couponIdParameter(),
					requestFields(
						fieldWithPath("name").optional().type(JsonFieldType.STRING)
							.description("쿠폰 이름. 보내면 공백만은 불가, 최대 255자(UTF-16 코드 단위). " + UNCHANGED),
						fieldWithPath("description").optional().type(JsonFieldType.STRING)
							.description("쿠폰 안내. 최대 255자(UTF-16 코드 단위), 빈 문자열이면 안내를 비움. " + UNCHANGED),
						fieldWithPath("discount_type").optional().type(JsonFieldType.STRING)
							.description("할인 종류. 실제 값 변경은 발급 시작 전이며 발급 내역이 없을 때만. " + UNCHANGED),
						fieldWithPath("discount_value").optional().type(JsonFieldType.NUMBER)
							.description("할인 값. 병합한 할인 종류 기준으로 정액은 양수, 정률은 1~100. 발급 시작 뒤에는 올리기만. " + UNCHANGED),
						fieldWithPath("min_payment_price").optional().type(JsonFieldType.NUMBER)
							.description("할인 전 숙박 금액의 하한. 지정하면 0 이상, 0이면 하한 없음. 발급 시작 뒤에는 내리기만. " + UNCHANGED),
						fieldWithPath("max_discount_amount").optional().type(JsonFieldType.NUMBER)
							.description("정률 할인액 상한. 지정하면 1 이상, null로 상한을 없앨 수 없음. 발급 시작 뒤에는 올리기만, 없던 상한은 둘 수 없음. "
								+ UNCHANGED),
						fieldWithPath("issue_start_at").optional().type(JsonFieldType.STRING)
							.description("발급 시작. 기존과 다른 값은 현재보다 미래여야 하고, 실제 값 변경은 발급 시작 전이며 발급 내역이 없을 때만. " + TIME),
						fieldWithPath("issue_end_at").optional().type(JsonFieldType.STRING)
							.description("발급 종료. 발급 시작 뒤에는 앞당기기만, 이미 지난 시각도 발급 시작보다 뒤이면 받음. " + TIME),
						fieldWithPath("usable_from").optional().type(JsonFieldType.STRING)
							.description("사용 시작. 발급 시작 뒤에는 앞당기기만. " + TIME),
						fieldWithPath("usable_until").optional().type(JsonFieldType.STRING)
							.description("사용 종료. 발급 종료와 같거나 이후. 발급 시작 뒤에는 늦추기만. " + TIME),
						fieldWithPath("is_active").optional().type(JsonFieldType.BOOLEAN)
							.description("활성 여부. 실제 값 변경은 발급 시작 전이며 발급 내역이 없을 때만. " + UNCHANGED),
						fieldWithPath("total_quantity").optional().type(JsonFieldType.NUMBER)
							.description("목표 전체 수량. 실제 값 변경은 발급 시작 전이며 발급 내역이 없을 때만. 준비된 캠페인은 바뀐 수량까지만 발급. "
								+ UNCHANGED)),
					emptySuccessResponse()));

			then(couponService).should().updateCoupon(new CouponPatch(null, "쿠폰 안내 수정", null, null, null, null, null,
				Instant.parse("2027-01-31T15:00:00Z"), null, null, null, 200), 101L);
		}

		static Stream<Arguments> invalidPresentFields() {
			return Stream.of(
				Arguments.of("{\"name\":\"   \"}", "name"),
				Arguments.of("{\"name\":\"\"}", "name"),
				Arguments.of("{\"name\":\"" + "😀".repeat(128) + "\"}", "name"),
				Arguments.of("{\"description\":\"" + "설".repeat(256) + "\"}", "description"),
				Arguments.of("{\"discount_value\":0}", "discount_value"),
				Arguments.of("{\"total_quantity\":0}", "total_quantity"),
				Arguments.of("{\"min_payment_price\":-1}", "min_payment_price"),
				Arguments.of("{\"max_discount_amount\":-1}", "max_discount_amount"),
				Arguments.of("{\"max_discount_amount\":0}", "max_discount_amount"));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidPresentFields")
		@DisplayName("보낸 값이 필드 하나만 보고 판정하는 조건을 어기면 병합 전에 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsInvalidPresentField(String body, String field) throws Exception {
			documentError(mockMvc.perform(patch(COUPON, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_INPUT_VALUE,
				"보낸 이름이 비었거나 공백만이거나 255자 초과, 설명 255자 초과, 할인 값·전체 수량·최대 할인액이 1 미만, 최소 결제 금액이 음수, 본문 null");

			then(couponService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("이벤트 날짜는 만든 뒤 바꿀 수 없어, 보내면 등록되지 않은 필드로 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsEventDate() throws Exception {
			documentError(mockMvc.perform(patch(COUPON, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"새 이름\",\"event_date\":\"2027-01-02\"}"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("event_date"))),
				ErrorType.INVALID_INPUT_VALUE, "event_date를 보냄. 이벤트 날짜는 만든 뒤 바꿀 수 없음");

			then(couponService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("명시한 null은 생략과 같이 null로 넘기고 빈 설명은 빈 문자열로 넘긴다")
		void passesExplicitNullsAndEmptyDescription() throws Exception {
			mockMvc.perform(patch(COUPON, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":null,"description":"","discount_type":null,"discount_value":null,"min_payment_price":null,
				"max_discount_amount":null,"issue_start_at":null,"issue_end_at":null,"usable_from":null,
				"usable_until":null,"is_active":null,"total_quantity":null}"""))
				.andExpect(status().isOk());

			then(couponService).should().updateCoupon(
				new CouponPatch(null, "", null, null, null, null, null, null, null, null, null, null), 101L);
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("kr.kro.airbob.core.api.controller.v1.coupon.CouponAdminControllerTest#unreadableValues")
		@DisplayName("시각·할인 종류·숫자·활성 여부를 그 형으로 읽지 못하면 바꿔 받지 않고 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String label, String body, String field) throws Exception {
			documentError(mockMvc.perform(patch(COUPON, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)).andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE, unreadableSituation());

			then(couponService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("본문이 JSON null이면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsNullBody() throws Exception {
			documentError(mockMvc.perform(patch(COUPON, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("null")), ErrorType.INVALID_INPUT_VALUE,
				"보낸 이름이 비었거나 공백만이거나 255자 초과, 설명 255자 초과, 할인 값·전체 수량·최대 할인액이 1 미만, 최소 결제 금액이 음수, 본문 null");

			then(couponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(couponService).updateCoupon(any(), eq(101L));

			documentError(mockMvc.perform(patch(COUPON, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"total_quantity\":200}")), expected, situation);
		}

		@Test
		@DisplayName("캠페인 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(patch(COUPON, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{}")), ErrorType.INVALID_TYPE_VALUE, "경로의 캠페인 ID가 숫자가 아님");

			then(couponService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("쿠폰 수량 변경")
	class ChangeQuantityTest {

		static Stream<Arguments> invalidQuantities() {
			return Stream.of(
				Arguments.of("수량 누락", "{}"),
				Arguments.of("null 수량", "{\"total_quantity\":null}"),
				Arguments.of("0개", "{\"total_quantity\":0}"),
				Arguments.of("음수", "{\"total_quantity\":-1}"),
				Arguments.of("null 본문", "null"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.COUPON_NOT_FOUND), ErrorType.COUPON_NOT_FOUND, "캠페인이 없음"),
				Arguments.of(new CoreException(ErrorType.COUPON_CONFIGURATION_LOCKED),
					ErrorType.COUPON_CONFIGURATION_LOCKED,
					"발급 시작 뒤이거나 발급 내역이 있는데 다른 수량으로 바꿈"),
				Arguments.of(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE),
					ErrorType.COUPON_ISSUANCE_UNAVAILABLE,
					"준비된 캠페인인데 발급 저장소가 응답하지 않음. 수량은 바뀌지 않았으므로 잠시 뒤 다시 요청. 발급이 잠깐 멈췄다가 원래 수량으로 저절로 다시 열릴 수 있음"));
		}

		@Test
		@DisplayName("목표 전체 수량을 넘기고 data를 null로 응답한다")
		void changesQuantity() throws Exception {
			mockMvc.perform(patch(QUANTITY, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"total_quantity\":100}"))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), couponIdParameter(),
					requestFields(fieldWithPath("total_quantity")
						.description("목표 전체 수량. 1 이상, 기존 수량에 더할 값이 아님. 준비된 캠페인은 바뀐 수량까지만 발급")),
					emptySuccessResponse()));

			then(couponService).should().changeQuantity(101L, 100);
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"1.9", "1.0", "1e2", "\"abc\"", "\"\"", "2147483648", "true"})
		@DisplayName("수량이 32비트 정수가 아니면 바꿔 받지 않고 서비스 호출 없이 400(C004)과 total_quantity 항목으로 거절한다")
		void rejectsNonIntegerQuantity(String quantity) throws Exception {
			documentError(mockMvc.perform(patch(QUANTITY, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"total_quantity\":" + quantity + "}"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("total_quantity"))),
				ErrorType.INVALID_TYPE_VALUE,
				"수량이 32비트를 넘거나 정수가 아님(소수·지수·빈 문자열), error.data에 total_quantity");

			then(couponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidQuantities")
		@DisplayName("수량이 없거나 양수가 아니면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidQuantity(String label, String body) throws Exception {
			documentError(mockMvc.perform(patch(QUANTITY, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorType.INVALID_INPUT_VALUE, "수량 누락·null·0 이하, 본문 null");

			then(couponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(couponService).changeQuantity(101L, 100);

			documentError(mockMvc.perform(patch(QUANTITY, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"total_quantity\":100}")), expected, situation);
		}

		@Test
		@DisplayName("캠페인 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(patch(QUANTITY, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"total_quantity\":100}")), ErrorType.INVALID_TYPE_VALUE, "경로의 캠페인 ID가 숫자가 아님");

			then(couponService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("쿠폰 삭제")
	class DeleteCouponTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.COUPON_NOT_FOUND), ErrorType.COUPON_NOT_FOUND,
					"캠페인이 없거나 이미 삭제함"),
				Arguments.of(new CoreException(ErrorType.COUPON_CONFIGURATION_LOCKED),
					ErrorType.COUPON_CONFIGURATION_LOCKED,
					"발급 시작 뒤이거나 발급 내역이 있음"),
				Arguments.of(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE),
					ErrorType.COUPON_ISSUANCE_UNAVAILABLE,
					"준비된 캠페인인데 발급 저장소가 응답하지 않음. 지워지지 않았으므로 잠시 뒤 다시 요청. 발급이 잠깐 멈췄다가 저절로 다시 열릴 수 있음"));
		}

		@Test
		@DisplayName("캠페인을 지우고 data를 null로 응답한다")
		void deletesCoupon() throws Exception {
			mockMvc.perform(delete(COUPON, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), couponIdParameter(), emptySuccessResponse()));

			then(couponService).should().deleteCoupon(101L);
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(couponService).deleteCoupon(101L);

			documentError(mockMvc.perform(delete(COUPON, 101).cookie(SESSION)), expected, situation);
		}

		@Test
		@DisplayName("캠페인 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(delete(COUPON, "abc").cookie(SESSION))
				.andExpect(jsonPath("$.error.data[0].field").value(is("couponId"))),
				ErrorType.INVALID_TYPE_VALUE, "경로의 캠페인 ID가 숫자가 아님");

			then(couponService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("쿠폰 재고 준비")
	class PrepareStockTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.COUPON_NOT_FOUND), ErrorType.COUPON_NOT_FOUND, "캠페인이 없음"),
				Arguments.of(new CoreException(ErrorType.COUPON_ALREADY_PREPARED), ErrorType.COUPON_ALREADY_PREPARED,
					"이미 준비함. 다시 불러도 소비된 재고를 채우지 않음"),
				Arguments.of(new CoreException(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED),
					ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED, "미준비 상태인데 비활성, 발급 시작 시각 도달, 발급 내역 있음"),
				Arguments.of(new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION),
					ErrorType.COUPON_INVALID_CONFIGURATION,
					"전체 수량 등 설정이 준비할 수 없는 값"),
				Arguments.of(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE),
					ErrorType.COUPON_ISSUANCE_UNAVAILABLE,
					"서버 장애로 준비를 끝내지 못함. 미준비 상태로 남으므로 잠시 뒤 다시 요청"));
		}

		@Test
		@DisplayName("본문 없이 전체 수량만큼 재고를 준비하고 data를 null로 응답한다")
		void preparesStock() throws Exception {
			mockMvc.perform(post(PREPARE, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(), couponIdParameter(), emptySuccessResponse()));

			then(couponStockPreparationService).should().prepare(101L);
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(couponStockPreparationService).prepare(101L);

			documentError(mockMvc.perform(post(PREPARE, 101).cookie(SESSION)), expected, situation);
		}

		@Test
		@DisplayName("캠페인 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(post(PREPARE, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 캠페인 ID가 숫자가 아님");

			then(couponStockPreparationService).shouldHaveNoInteractions();
		}
	}
}
