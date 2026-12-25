package kr.kro.airbob.core.api.controller.v1.coupon;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.test.web.servlet.MvcResult;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.coupon.CouponCampaignPage;
import kr.kro.airbob.core.domain.coupon.CouponCampaignProjection;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceStatus;
import kr.kro.airbob.core.domain.coupon.CouponIssueService;
import kr.kro.airbob.core.domain.coupon.CouponIssueStatus;
import kr.kro.airbob.core.domain.coupon.CouponIssueStatusService;
import kr.kro.airbob.core.domain.coupon.CouponQueryService;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.MemberCouponFilterType;
import kr.kro.airbob.core.domain.coupon.MemberCouponPage;
import kr.kro.airbob.core.domain.coupon.MemberCouponProjection;
import kr.kro.airbob.core.domain.coupon.MemberCouponStatus;
import kr.kro.airbob.core.support.cursor.dto.CouponCampaignCursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorPayload;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.ObjectMapper;

@DisplayName("쿠폰 API")
class CouponControllerTest extends ControllerDocsTest {

	private static final String CAMPAIGNS = "/api/v1/coupons";
	private static final String MY_COUPONS = "/api/v1/members/me/coupons";
	private static final String ISSUE = CAMPAIGNS + "/{couponId}/issue";

	@Autowired
	private CouponQueryService couponQueryService;
	@Autowired
	private CouponIssueService couponIssueService;
	@Autowired
	private CouponIssueStatusService couponIssueStatusService;
	@Autowired
	private ObjectMapper objectMapper;

	private String encode(CursorPayload cursor) {
		return new CursorEncoder(objectMapper).encode(cursor);
	}

	private static FieldDescriptor[] discountFields(String prefix) {
		return new FieldDescriptor[] {
			fieldWithPath(prefix + "name").description("쿠폰 이름"),
			fieldWithPath(prefix + "description").optional().type(JsonFieldType.STRING).description("쿠폰 안내. 없으면 null"),
			fieldWithPath(prefix + "discount_type").description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
			fieldWithPath(prefix + "discount_value").description("할인 값. 정액은 원, 정률은 퍼센트"),
			fieldWithPath(prefix + "min_payment_price").optional().type(JsonFieldType.NUMBER)
				.description("할인 전 숙박 금액의 하한. null이면 하한 없음"),
			fieldWithPath(prefix + "max_discount_amount").optional().type(JsonFieldType.NUMBER)
				.description("정률 할인액 상한. null이면 상한 없음, 정액에는 적용하지 않음"),
			fieldWithPath(prefix + "usable_from").description("사용 시작 UTC 시각(포함)"),
			fieldWithPath(prefix + "usable_until").description("사용 종료 UTC 시각(제외)")};
	}

	@Nested
	@DisplayName("쿠폰 캠페인 조회")
	class GetCouponCampaignsTest {

		@Test
		@DisplayName("준비된 활성 캠페인을 발급 상태와 함께 응답하고 비어 있는 선택 값은 null로 응답한다")
		void returnsCampaigns() throws Exception {
			LocalDateTime upcomingStart = LocalDateTime.parse("2027-02-01T00:00:00");
			LocalDateTime openStart = LocalDateTime.parse("2027-01-01T00:00:00.123456");
			String nextCursor = encode(new CouponCampaignCursorData(101L, openStart));
			given(
				couponQueryService.getCouponCampaigns(new CursorRequest.CouponCampaignCursorPageRequest(2, null, null)))
				.willReturn(new CouponCampaignPage(List.of(
					new CouponCampaignPage.Item(new CouponCampaignProjection(102L, "겨울 여행 할인", "숙박 예약 할인 쿠폰",
						DiscountType.PERCENTAGE, 10, 10000, 5000, upcomingStart, upcomingStart.plusDays(30),
						upcomingStart,
						upcomingStart.plusDays(60), 100, 0, LocalDate.parse("2027-02-01")),
						CouponIssuanceStatus.UPCOMING),
					new CouponCampaignPage.Item(new CouponCampaignProjection(101L, "첫 여행 할인", null,
						DiscountType.FIXED_AMOUNT, 1000, null, null, openStart, openStart.plusDays(30), openStart,
						openStart.plusDays(60), 50, 0, null), CouponIssuanceStatus.OPEN)),
					new CursorResponse.PageInfo(true, nextCursor, 2)));

			mockMvc.perform(get(CAMPAIGNS).cookie(SESSION).param("size", "2"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.infos[0].id").value(is(102)))
				.andExpect(jsonPath("$.data.infos[0].issue_start_at").value(is("2027-02-01T00:00:00Z")))
				.andExpect(jsonPath("$.data.infos[0].issuance_status").value(is("UPCOMING")))
				.andExpect(jsonPath("$.data.infos[0].discount_type").value(is("PERCENTAGE")))
				.andExpect(jsonPath("$.data.infos[0].discount_value").value(is(10)))
				.andExpect(jsonPath("$.data.infos[0].max_discount_amount").value(is(5000)))
				.andExpect(jsonPath("$.data.infos[0].event_date").value(is("2027-02-01")))
				.andExpect(jsonPath("$.data.infos[1].event_date").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].issue_start_at").value(is("2027-01-01T00:00:00.123456Z")))
				.andExpect(jsonPath("$.data.infos[1].description").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].min_payment_price").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].max_discount_amount").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].total_quantity").value(is(50)))
				.andExpect(jsonPath("$.data.infos[1].issuance_status").value(is("OPEN")))
				.andExpect(jsonPath("$.data.infos[0].has_remaining_stock").doesNotExist())
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(is(nextCursor)))
				.andDo(documentHandler(sessionCookie(), queryParameters(cursorParameters()),
					successResponse(fieldWithPath("infos[].id").description("캠페인 ID. 발급 API의 couponId"))
						.andWithPrefix("data.", discountFields("infos[]."))
						.andWithPrefix("data.",
							fieldWithPath("infos[].issue_start_at").description("발급 시작 UTC 시각(포함). 목록 정렬 기준"),
							fieldWithPath("infos[].issue_end_at").description("발급 종료 UTC 시각(제외)"),
							fieldWithPath("infos[].total_quantity").description("전체 수량. 남은 수량이 아님"),
							fieldWithPath("infos[].issuance_status").description(
								"발급 상태. 시작 전이면 UPCOMING이 우선, 시작 후 total_quantity만큼 모두 저장되면 SOLD_OUT, 그 밖은 OPEN. 실제 발급은 다시 확인"),
							fieldWithPath("infos[].event_date").optional().type(JsonFieldType.STRING).description(
								"매일 여는 이벤트 캠페인의 한국 날짜(YYYY-MM-DD). 일반 캠페인이면 null"))
						.andWithPrefix("data.", pageInfoFields())));
		}

		@Test
		@DisplayName("cursor를 마지막 캠페인의 ID와 발급 시작 시각으로 풀어 크기와 함께 넘긴다")
		void passesDecodedCursor() throws Exception {
			LocalDateTime issueStartAt = LocalDateTime.parse("2026-10-17T01:00:00.123456");
			var request = new CursorRequest.CouponCampaignCursorPageRequest(5, 17L, issueStartAt);
			given(couponQueryService.getCouponCampaigns(request))
				.willReturn(new CouponCampaignPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(CAMPAIGNS).cookie(SESSION).param("size", "5")
				.param("cursor", encode(new CouponCampaignCursorData(17L, issueStartAt))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.infos").isArray())
				.andExpect(jsonPath("$.data.infos").isEmpty())
				.andExpect(jsonPath("$.data.page_info.has_next").value(is(false)))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.current_size").value(is(0)));

			then(couponQueryService).should().getCouponCampaigns(request);
		}

		@Test
		@DisplayName("cursor와 size를 생략하면 첫 페이지와 기본 크기로 넘긴다")
		void passesDefaults() throws Exception {
			var request = new CursorRequest.CouponCampaignCursorPageRequest(CURSOR_DEFAULT_SIZE, null, null);
			given(couponQueryService.getCouponCampaigns(request))
				.willReturn(new CouponCampaignPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(CAMPAIGNS).cookie(SESSION)).andExpect(status().isOk());

			then(couponQueryService).should().getCouponCampaigns(request);
		}

		@Test
		@DisplayName("내 쿠폰 목록의 cursor를 보내면 조회 없이 400(C010)으로 거절한다")
		void rejectsMemberCouponCursor() throws Exception {
			mockMvc.perform(get(CAMPAIGNS).cookie(SESSION)
				.param("cursor", encode(new CursorData(1L, LocalDateTime.parse("2026-10-17T01:00:00")))))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is(ErrorType.CURSOR_DECODING_ERROR.getCode().name())));

			then(couponQueryService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("내 쿠폰 조회")
	class GetMyCouponsTest {

		@Test
		@DisplayName("세션 회원이 발급받은 쿠폰을 캠페인 ID와 사용 상태로 응답하고 보유 내역 ID는 응답하지 않는다")
		void returnsMyCoupons() throws Exception {
			LocalDateTime usableFrom = LocalDateTime.parse("2027-01-01T00:00:00");
			LocalDateTime usedCreatedAt = LocalDateTime.parse("2026-12-20T03:00:00.654321");
			String nextCursor = encode(new CursorData(200L, usedCreatedAt));
			given(couponQueryService.getMyCoupons(MEMBER_ID, new CursorRequest.CursorPageRequest(2, null, null), null))
				.willReturn(new MemberCouponPage(List.of(
					new MemberCouponProjection(201L, LocalDateTime.parse("2026-12-21T03:00:00"),
						102L, "겨울 여행 할인", "숙박 예약 할인 쿠폰", DiscountType.PERCENTAGE, 10, 10000, 5000, usableFrom,
						usableFrom.plusDays(60), MemberCouponStatus.AVAILABLE),
					new MemberCouponProjection(200L, usedCreatedAt, 101L, "과거 쿠폰", null,
						DiscountType.FIXED_AMOUNT, 1000, null, null, usableFrom, usableFrom.plusDays(60),
						MemberCouponStatus.USED)),
					new CursorResponse.PageInfo(true, nextCursor, 2)));

			mockMvc.perform(get(MY_COUPONS).cookie(SESSION).param("size", "2"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.infos[0].coupon_id").value(is(102)))
				.andExpect(jsonPath("$.data.infos[0].usable_from").value(is("2027-01-01T00:00:00Z")))
				.andExpect(jsonPath("$.data.infos[0].status").value(is("AVAILABLE")))
				.andExpect(jsonPath("$.data.infos[0].discount_type").value(is("PERCENTAGE")))
				.andExpect(jsonPath("$.data.infos[0].discount_value").value(is(10)))
				.andExpect(jsonPath("$.data.infos[0].max_discount_amount").value(is(5000)))
				.andExpect(jsonPath("$.data.infos[1].description").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].min_payment_price").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].max_discount_amount").value(nullValue()))
				.andExpect(jsonPath("$.data.infos[1].status").value(is("USED")))
				.andExpect(jsonPath("$.data.infos[0].member_coupon_id").doesNotExist())
				.andExpect(jsonPath("$.data.infos[0].created_at").doesNotExist())
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(is(nextCursor)))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(cursorParameters()).and(parameterWithName("filterType").optional().description(
						"AVAILABLE·CURRENT·HISTORY(대소문자 구분, 앞뒤 공백은 무시). 생략하거나 빈 값이면 모든 상태. 이름은 filter_type이 아님, 바꾸면 cursor 없이 처음부터")),
					successResponse(fieldWithPath("infos[].coupon_id")
						.description("캠페인 ID. 예약 견적의 coupon_id에 사용, 보유 내역 ID가 아님"))
						.andWithPrefix("data.", discountFields("infos[]."))
						.andWithPrefix("data.", fieldWithPath("infos[].status").description(
							"사용 상태. 위에서부터 적용: USED(사용 처리됨), EXPIRED(사용 종료 도달), UPCOMING(사용 시작 전), AVAILABLE. AVAILABLE도 금액 조건은 견적에서 다시 확인"))
						.andWithPrefix("data.", pageInfoFields())));
		}

		@ParameterizedTest(name = "{0}")
		@EnumSource(MemberCouponFilterType.class)
		@DisplayName("세션 회원, 필터와 함께 cursor를 마지막 보유 내역의 ID와 생성 시각으로 풀어 넘긴다")
		void passesMemberFilterAndDecodedCursor(MemberCouponFilterType filter) throws Exception {
			LocalDateTime createdAt = LocalDateTime.parse("2026-10-17T01:00:00.654321");
			var request = new CursorRequest.CursorPageRequest(50, 201L, createdAt);
			given(couponQueryService.getMyCoupons(MEMBER_ID, request, filter))
				.willReturn(new MemberCouponPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(MY_COUPONS).cookie(SESSION).param("size", "50").param("filterType", filter.name())
				.param("cursor", encode(new CursorData(201L, createdAt))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.infos").isArray())
				.andExpect(jsonPath("$.data.page_info.has_next").value(is(false)))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.current_size").value(is(0)))
				.andExpect(jsonPath("$.data.infos").isEmpty());

			then(couponQueryService).should().getMyCoupons(MEMBER_ID, request, filter);
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"current", "USED", "ALL"})
		@DisplayName("정의되지 않은 필터는 조회 없이 400(C004)으로 거절한다")
		void rejectsUnknownFilter(String filter) throws Exception {
			documentError(mockMvc.perform(get(MY_COUPONS).cookie(SESSION).param("filterType", filter)),
				ErrorType.INVALID_TYPE_VALUE, "filterType이 AVAILABLE·CURRENT·HISTORY가 아님(대소문자 구분)");

			then(couponQueryService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("cursor·size·filterType을 생략하면 세션 회원과 첫 페이지, 기본 크기, 필터 없음으로 넘긴다")
		void passesMemberAndDefaults() throws Exception {
			var request = new CursorRequest.CursorPageRequest(CURSOR_DEFAULT_SIZE, null, null);
			given(couponQueryService.getMyCoupons(MEMBER_ID, request, null))
				.willReturn(new MemberCouponPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(MY_COUPONS).cookie(SESSION)).andExpect(status().isOk());

			then(couponQueryService).should().getMyCoupons(MEMBER_ID, request, null);
		}

		@Test
		@DisplayName("캠페인 목록의 cursor를 보내면 조회 없이 400(C010)으로 거절한다")
		void rejectsCampaignCursor() throws Exception {
			mockMvc.perform(get(MY_COUPONS).cookie(SESSION)
				.param("cursor", encode(new CouponCampaignCursorData(1L, LocalDateTime.parse("2026-10-17T01:00:00")))))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is(ErrorType.CURSOR_DECODING_ERROR.getCode().name())));

			then(couponQueryService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("쿠폰 발급")
	class IssueCouponTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.COUPON_NOT_FOUND), ErrorType.COUPON_NOT_FOUND,
					"캠페인이 없거나 캠페인 목록에 나오지 않는 상태(비활성, 발급 종료, 재고 미준비). 이미 발급받았어도 목록에서 빠지면 이 코드"),
				Arguments.of(new CoreException(ErrorType.COUPON_SOLD_OUT), ErrorType.COUPON_SOLD_OUT,
					"남은 재고가 없음. 품절로 표시"),
				Arguments.of(new CoreException(ErrorType.COUPON_ALREADY_ISSUED), ErrorType.COUPON_ALREADY_ISSUED,
					"이미 발급받음(사용·복원 뒤에도). 아직 저장 중일 수 있으므로 발급 결과 확인 API로 확인"),
				Arguments.of(new CoreException(ErrorType.COUPON_NOT_ISSUABLE), ErrorType.COUPON_NOT_ISSUABLE,
					"목록에 나오는 캠페인이 아직 발급 시작 전"),
				Arguments.of(new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE),
					ErrorType.COUPON_ISSUANCE_UNAVAILABLE,
					"발급이 잠시 멈춤(발급 저장소나 데이터베이스 장애, 30초 넘게 밀린 저장, 발급 기록 유실, 발급 종료를 앞당기는 중). 이 요청으로는 발급되지 않음. Retry-After 없음, 품절로 표시하지 말고 지연을 두고 제한적으로 재시도"),
				Arguments.of(new CoreException(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN),
					ErrorType.COUPON_ISSUE_RESULT_UNKNOWN,
					"2초 안에 발급 결과를 알 수 없음. 발급됐을 수 있으므로 실패로 표시하지 않고 발급 결과 확인 API로 확인"));
		}

		@Test
		@DisplayName("세션 회원에게 쿠폰을 발급하고 201과 data가 null인 응답을 Location 헤더 없이 응답한다")
		void issuesCoupon() throws Exception {
			given(couponIssueService.issue(101L, MEMBER_ID)).willReturn(CompletableFuture.completedFuture(null));

			mockMvc.perform(asyncDispatch(startIssue()))
				.andExpect(status().isCreated())
				.andExpect(content().json("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}", true))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("couponId").description("발급할 캠페인 ID. 캠페인 목록의 id")),
					emptySuccessResponse()));

			then(couponIssueService).should().issue(101L, MEMBER_ID);
		}

		@Test
		@DisplayName("발급 결과가 나오기 전에는 요청 스레드만 돌려주고, 결과가 나온 뒤에 201을 응답한다")
		void answersAfterIssueCompletes() throws Exception {
			CompletableFuture<Void> issuing = new CompletableFuture<>();
			given(couponIssueService.issue(101L, MEMBER_ID)).willReturn(issuing);

			MvcResult waiting = startIssue();

			assertThat(waiting.getResponse().getContentAsString()).isEmpty();
			assertThat(waiting.getRequest().getAsyncContext()).isNotNull();
			issuing.complete(null);
			mockMvc.perform(asyncDispatch(waiting))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")));
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 Retry-After 없이 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			given(couponIssueService.issue(101L, MEMBER_ID)).willReturn(CompletableFuture.failedFuture(exception));

			documentError(mockMvc.perform(asyncDispatch(startIssue()))
				.andExpect(header().doesNotExist("Retry-After")), expected, situation);
		}

		@Test
		@DisplayName("캠페인 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(post(ISSUE, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 캠페인 ID가 숫자가 아님");

			then(couponIssueService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"/api/v1/coupons/1/issue/lua", "/api/v1/coupons/1/issue/lock",
			"/api/v2/coupons/1/issue/db", "/api/v2/coupons/1/issue/skip-surrogate-rr",
			"/api/v2/coupons/1/issue/skip-surrogate-rc", "/api/v2/coupons/1/issue/skip-composite-rr",
			"/api/v2/coupons/1/issue/skip-composite-rc"})
		@DisplayName("동시성 전략별로 있던 옛 발급 경로는 매핑하지 않는다")
		void doesNotMapRetiredStrategyPaths(String path) throws Exception {
			mockMvc.perform(post(path).cookie(SESSION)).andExpect(status().isNotFound());

			then(couponIssueService).shouldHaveNoInteractions();
		}

		/** 요청 스레드를 돌려준 발급 요청, 응답은 asyncDispatch로 이어서 확인 */
		private MvcResult startIssue() throws Exception {
			return mockMvc.perform(post(ISSUE, 101).cookie(SESSION)).andExpect(request().asyncStarted()).andReturn();
		}
	}

	@Nested
	@DisplayName("쿠폰 발급 결과 확인")
	class GetIssueStatusTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(ErrorType.COUPON_NOT_FOUND, "캠페인이 없거나 회원에게 보이지 않는 상태(비활성, 재고 미준비). 발급이 끝난 캠페인은 해당하지 않음"),
				Arguments.of(ErrorType.COUPON_ISSUE_RESULT_UNKNOWN,
					"발급됐는지 알 수 없음(발급 저장소나 데이터베이스 장애, 발급 기록 유실). 발급 안 됨으로 표시하지 않음. Retry-After 없음"));
		}

		@Test
		@DisplayName("세션 회원의 발급 상태를 응답한다")
		void returnsIssueStatus() throws Exception {
			given(couponIssueStatusService.getIssueStatus(101L, MEMBER_ID)).willReturn(CouponIssueStatus.SAVING);

			mockMvc.perform(get(ISSUE, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(
					content().json("{\"result\":\"SUCCESS\",\"data\":{\"status\":\"SAVING\"},\"error\":null}", true))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("couponId").description("확인할 캠페인 ID. 캠페인 목록의 id")),
					successResponse(fieldWithPath("status").description(
						"발급 상태. SAVED(저장됨, 쿠폰함에 나옴), SAVING(발급이 확정됐고 저장을 기다림), NOT_ISSUED(발급되지 않음)"))));
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 Retry-After 없이 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType expected, String situation) throws Exception {
			willThrow(new CoreException(expected)).given(couponIssueStatusService).getIssueStatus(101L, MEMBER_ID);

			documentError(mockMvc.perform(get(ISSUE, 101).cookie(SESSION))
				.andExpect(header().doesNotExist("Retry-After")), expected, situation);
		}

		@Test
		@DisplayName("캠페인 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(get(ISSUE, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 캠페인 ID가 숫자가 아님");

			then(couponIssueStatusService).shouldHaveNoInteractions();
		}
	}
}
