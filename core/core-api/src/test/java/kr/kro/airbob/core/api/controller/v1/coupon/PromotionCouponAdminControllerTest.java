package kr.kro.airbob.core.api.controller.v1.coupon;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.PathParametersSnippet;
import org.springframework.test.web.servlet.ResultActions;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.NewPromotionCoupon;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionCoupon;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionCouponService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("회차 관리 API")
class PromotionCouponAdminControllerTest extends ControllerDocsTest {

	private static final String COUPONS = "/api/v1/admin/promotions/{promotionId}/coupons";
	private static final String NOT_FOUND = "이벤트가 없음";
	private static final String NON_NUMERIC_ID = "경로의 이벤트 ID가 숫자가 아님";

	@Autowired
	private PromotionCouponService promotionCouponService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	@Nested
	@DisplayName("회차 만들기")
	class CreateCouponTest {

		private static final String INVALID_FIELD = "event_date가 없거나 null, 보낸 이름이 비었거나 공백만이거나 255자 초과, 할인 값·최대 할인액·전체 수량이 1 미만, 최소 결제 금액이 음수, 사용 일수가 1~365 밖, 본문 null. error.data에 그 필드";

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(ErrorType.COUPON_INVALID_CONFIGURATION,
					"event_date가 이벤트 기간 밖, 이벤트 값과 합친 회차가 정률 100% 초과이거나 발급 시작이 01:00:00 전이거나 발급 시작이 종료와 같거나 늦음, 발급 시작이 현재와 같거나 지남, 사용 종료가 9999-12-31 뒤"),
				Arguments.of(ErrorType.PROMOTION_NOT_FOUND, NOT_FOUND),
				Arguments.of(ErrorType.COUPON_EVENT_DATE_DUPLICATE, "이 이벤트에 event_date가 같은 회차가 이미 있음(비활성·종료된 회차 포함)"));
		}

		@Test
		@DisplayName("보낸 값으로 그 이벤트의 회차를 만들고 201과 회차 ID를 Location 헤더 없이 응답한다")
		void createsCoupon() throws Exception {
			NewPromotionCoupon coupon = new NewPromotionCoupon(LocalDate.parse("2027-01-01"), "새해 쿠폰",
				DiscountType.PERCENTAGE, 20, 30000, 50000, 500, LocalTime.of(10, 0), LocalTime.of(23, 59, 59), 7, true);
			given(promotionCouponService.createCoupon(7L, coupon)).willReturn(101L);

			create("""
				{"event_date":"2027-01-01","name":"새해 쿠폰","discount_type":"PERCENTAGE","discount_value":20,
				"max_discount_amount":30000,"min_payment_price":50000,"total_quantity":500,"issue_start_time":"10:00",
				"issue_end_time":"23:59:59","usable_days":7,"is_active":true}""")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(101)))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(), promotionIdParameter(),
					requestFields(
						fieldWithPath("event_date").description("회차를 여는 한국 날짜(YYYY-MM-DD). 이벤트 기간 안, 이벤트의 한 날짜에 회차 하나"),
						optionalField("name", JsonFieldType.STRING, "쿠폰 이름. 공백만은 불가, 최대 255자(UTF-16 코드 단위라 이모지는 2자)"),
						optionalField("discount_type", JsonFieldType.STRING, "할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
						optionalField("discount_value", JsonFieldType.NUMBER, "할인 값. 1 이상, 합친 할인 종류가 정률이면 100 이하"),
						optionalField("max_discount_amount", JsonFieldType.NUMBER, "정률 할인액 상한. 1 이상, 정액에는 적용하지 않음"),
						optionalField("min_payment_price", JsonFieldType.NUMBER, "할인 전 숙박 금액의 하한. 0 이상, 0이면 하한 없음"),
						optionalField("total_quantity", JsonFieldType.NUMBER, "전체 수량. 1 이상"),
						optionalField("issue_start_time", JsonFieldType.STRING,
							"발급 시작의 한국 시각(HH:mm 또는 HH:mm:ss). 01:00:00 이후, 발급 종료보다 앞이고 현재보다 미래"),
						optionalField("issue_end_time", JsonFieldType.STRING, "발급 종료의 한국 시각(HH:mm 또는 HH:mm:ss)"),
						optionalField("usable_days", JsonFieldType.NUMBER, "받은 쿠폰을 쓸 수 있는 날수. 이벤트 날짜를 포함해 1~365"),
						fieldWithPath("is_active").optional().type(JsonFieldType.BOOLEAN)
							.description("활성 여부. 생략·null이면 true, false면 그날은 쉼")),
					successResponse(
						fieldWithPath("id").description("만든 회차 ID. 재고 준비·수정·삭제 경로의 couponId에 사용"))));

			then(promotionCouponService).should().createCoupon(7L, coupon);
		}

		@ParameterizedTest
		@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"{\"event_date\":\"2027-01-01\"}",
			"{\"event_date\":\"2027-01-01\",\"name\":null,\"discount_type\":null,\"discount_value\":null,\"max_discount_amount\":null,\"min_payment_price\":null,\"total_quantity\":null,\"issue_start_time\":null,\"issue_end_time\":null,\"usable_days\":null,\"is_active\":null}"})
		@DisplayName("이벤트 날짜를 뺀 값은 생략하든 null로 보내든 null로 넘긴다")
		void passesOmittedOrNullValuesAsNull(String body) throws Exception {
			create(body).andExpect(status().isCreated());

			then(promotionCouponService).should().createCoupon(7L,
				NewPromotionCoupon.from(LocalDate.parse("2027-01-01")));
		}

		@ParameterizedTest
		@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"{}|event_date",
			"{\"event_date\":\"2027-01-01\",\"usable_days\":366}|usable_days"})
		@DisplayName("이벤트 날짜가 없거나 보낸 값이 필드의 범위를 벗어나면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsInvalidField(String body, String field) throws Exception {
			documentError(create(body)
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_INPUT_VALUE, INVALID_FIELD);

			then(promotionCouponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"{\"event_date\":\"2027-02-30\"}|event_date",
			"{\"event_date\":\"2027-01-01\",\"issue_start_time\":\"24:00\"}|issue_start_time"})
		@DisplayName("값을 그 형으로 읽지 못하면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String body, String field) throws Exception {
			documentError(create(body).andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE,
				"event_date가 YYYY-MM-DD가 아님(없는 날짜·시각이 붙은 값 포함), 발급 시각이 HH:mm이나 HH:mm:ss가 아님(24:00 포함), 할인 종류가 등록된 이름이 아님, 숫자 필드가 32비트 정수가 아님, 활성 여부가 true·false가 아님. error.data에 그 필드");

			then(promotionCouponService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("이벤트 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(post(COUPONS, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"event_date\":\"2027-01-01\"}")), ErrorType.INVALID_TYPE_VALUE, NON_NUMERIC_ID);

			then(promotionCouponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 회차를 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType errorType, String situation) throws Exception {
			willThrow(new CoreException(errorType)).given(promotionCouponService).createCoupon(eq(7L), any());

			documentError(create("{\"event_date\":\"2027-01-01\"}"), errorType, situation);
		}

		private ResultActions create(String body) throws Exception {
			return mockMvc
				.perform(post(COUPONS, 7).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}

		private FieldDescriptor optionalField(String path, JsonFieldType type, String description) {
			return fieldWithPath(path).optional().type(type).description(description + ". 생략하거나 null이면 이벤트 값");
		}
	}

	@Nested
	@DisplayName("회차 조회")
	class GetCouponsTest {

		@Test
		@DisplayName("기간의 회차를 저장된 발급 수, 활성·재고 준비 여부와 함께 응답하고 비어 있는 선택 값은 null로 응답한다")
		void returnsCoupons() throws Exception {
			LocalDateTime firstStart = LocalDateTime.parse("2026-12-28T03:00:00");
			LocalDateTime secondStart = LocalDateTime.parse("2027-01-01T03:00:00");
			given(promotionCouponService.getCoupons(7L, LocalDate.parse("2026-12-28"), LocalDate.parse("2027-01-27")))
				.willReturn(List.of(
					new PromotionCoupon(101L, LocalDate.parse("2026-12-28"), "고객 감사 쿠폰", null,
						DiscountType.PERCENTAGE, 10, 50000, 20000, firstStart, firstStart.plusHours(11), firstStart,
						firstStart.plusHours(11), 100, 70, true, true),
					new PromotionCoupon(98L, LocalDate.parse("2027-01-01"), "새해 쿠폰", "새해 첫날 쿠폰",
						DiscountType.FIXED_AMOUNT, 5000, null, null, secondStart, secondStart.plusHours(11),
						secondStart, secondStart.plusDays(7), 50, 0, false, false)));

			mockMvc.perform(get(COUPONS, 7).cookie(SESSION).param("from", "2026-12-28").param("to", "2027-01-27"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.infos[*].id").value(contains(101, 98)))
				.andExpect(jsonPath("$.data.infos[*].event_date").value(contains("2026-12-28", "2027-01-01")))
				.andExpect(jsonPath("$.data.infos[*].saved_count").value(contains(70, 0)))
				.andExpect(jsonPath("$.data.infos[*].is_active").value(contains(true, false)))
				.andExpect(jsonPath("$.data.infos[*].stock_prepared").value(contains(true, false)))
				.andExpect(jsonPath("$.data.infos[0].description").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[0].discount_type").value(is("PERCENTAGE")))
				.andExpect(jsonPath("$.data.infos[0].issue_start_at").value(is("2026-12-28T03:00:00Z")))
				.andExpect(jsonPath("$.data.infos[0].issue_end_at").value(is("2026-12-28T14:00:00Z")))
				.andExpect(jsonPath("$.data.infos[1].min_payment_price").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].max_discount_amount").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].usable_from").value(is("2027-01-01T03:00:00Z")))
				.andExpect(jsonPath("$.data.infos[1].usable_until").value(is("2027-01-08T03:00:00Z")))
				.andDo(documentHandler(sessionCookie(), promotionIdParameter(),
					queryParameters(
						parameterWithName("from").optional()
							.description("조회할 첫 이벤트 날짜(YYYY-MM-DD, 포함). to와 함께 생략하면 오늘의 한국 날짜, to를 보내면 필수"),
						parameterWithName("to").optional()
							.description("조회할 마지막 이벤트 날짜(YYYY-MM-DD, 포함). 두 날을 포함해 31일까지, 생략하면 from부터 30일 뒤")),
					successResponse(
						fieldWithPath("infos[].id").description("회차 ID. 재고 준비·수정·삭제 경로의 couponId에 사용"),
						fieldWithPath("infos[].event_date").description("회차를 여는 한국 날짜(YYYY-MM-DD). 목록 정렬 기준"),
						fieldWithPath("infos[].name").description("쿠폰 이름"),
						fieldWithPath("infos[].description").optional().type(JsonFieldType.STRING)
							.description("쿠폰 안내. 없으면 null"),
						fieldWithPath("infos[].discount_type").description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
						fieldWithPath("infos[].discount_value").description("할인 값. 정액은 원, 정률은 퍼센트"),
						fieldWithPath("infos[].min_payment_price").optional().type(JsonFieldType.NUMBER)
							.description("할인 전 숙박 금액의 하한. null이면 하한 없음"),
						fieldWithPath("infos[].max_discount_amount").optional().type(JsonFieldType.NUMBER)
							.description("정률 할인액 상한. null이면 상한 없음, 정액에는 적용하지 않음"),
						fieldWithPath("infos[].issue_start_at").description("발급 시작 UTC 시각(포함)"),
						fieldWithPath("infos[].issue_end_at").description("발급 종료 UTC 시각(제외)"),
						fieldWithPath("infos[].usable_from").description("사용 시작 UTC 시각(포함)"),
						fieldWithPath("infos[].usable_until").description("사용 종료 UTC 시각(제외)"),
						fieldWithPath("infos[].total_quantity").description("전체 수량. 남은 수량이 아님"),
						fieldWithPath("infos[].saved_count")
							.description("지금까지 저장된 발급 수. 없으면 0. 저장되기 전이거나 격리된 발급은 세지 않음"),
						fieldWithPath("infos[].is_active").description("회차 활성 여부"),
						fieldWithPath("infos[].stock_prepared")
							.description("재고 준비 여부. false면 회원의 이벤트 상세에 나오지 않고 발급되지 않음"))));
		}

		@ParameterizedTest
		@CsvSource({"''", "from=&to=", "from=%20&to=%20", "from%5B0%5D=2027-01-01", "from.year=2027"})
		@DisplayName("기간을 생략하면 기본 기간을 서비스가 정하도록 null로 넘기며, 빈 값은 생략한 것과 같고 등록되지 않은 쿼리는 무시한다")
		void passesOmittedPeriodAsNull(String query) throws Exception {
			given(promotionCouponService.getCoupons(7L, null, null)).willReturn(List.of());

			getCoupons(query).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.infos").isArray())
				.andExpect(jsonPath("$.data.infos").isEmpty());

			then(promotionCouponService).should().getCoupons(7L, null, null);
		}

		@Test
		@DisplayName("조회 기간은 쿼리로만 받고 같은 이름의 HTTP 헤더는 쓰지 않는다")
		void ignoresPeriodInHeaders() throws Exception {
			LocalDate from = LocalDate.parse("2027-01-01");
			given(promotionCouponService.getCoupons(7L, from, null)).willReturn(List.of());

			mockMvc.perform(get(COUPONS, 7).cookie(SESSION).param("from", "2027-01-01").header("To", "2027-01-06"))
				.andExpect(status().isOk());

			then(promotionCouponService).should().getCoupons(7L, from, null);
		}

		@ParameterizedTest
		@CsvSource({"from=2027-01-01&to=2027-02-01", "from=2027-01-02&to=2027-01-01", "to=2027-01-31",
			"from=%2B10000-01-01"})
		@DisplayName("조회 기간이 맞지 않으면 조회 없이 400(C001)으로 거절한다")
		void rejectsInvalidPeriod(String query) throws Exception {
			documentError(getCoupons(query), ErrorType.INVALID_INPUT_VALUE,
				"from 없이 to만 있음, from이 to보다 늦음, 두 날을 포함해 31일 초과, from이 9999-12-31보다 늦음. error.data의 field는 어긴 쿼리 이름");

			then(promotionCouponService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@CsvSource({"from=2027-02-30, from", "from=2027-01-01&to=20270131, to"})
		@DisplayName("날짜를 YYYY-MM-DD로 읽지 못하면 조회 없이 400(C004)과 그 매개변수로 거절한다")
		void rejectsUnreadableDate(String query, String field) throws Exception {
			documentError(getCoupons(query).andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE, "from이나 to가 YYYY-MM-DD 날짜가 아님(없는 날짜 포함)");

			then(promotionCouponService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("이벤트 ID가 숫자가 아니면 조회 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(get(COUPONS, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				NON_NUMERIC_ID);

			then(promotionCouponService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("없는 이벤트면 404(CP020)로 응답한다")
		void writesNotFound() throws Exception {
			willThrow(new CoreException(ErrorType.PROMOTION_NOT_FOUND)).given(promotionCouponService)
				.getCoupons(7L, null, null);

			documentError(getCoupons(""), ErrorType.PROMOTION_NOT_FOUND, NOT_FOUND);
		}

		private ResultActions getCoupons(String query) throws Exception {
			return mockMvc
				.perform(get(URI.create("/api/v1/admin/promotions/7/coupons?" + query)).cookie(SESSION));
		}
	}

	private static PathParametersSnippet promotionIdParameter() {
		return pathParameters(parameterWithName("promotionId").description("이벤트 ID. 이벤트 목록의 id나 만들기 응답의 data.id"));
	}
}
