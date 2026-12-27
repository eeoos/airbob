package kr.kro.airbob.core.api.controller.v1.coupon;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceStatus;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionQueryService;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotion;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotionCoupon;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotionDetail;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("쿠폰 이벤트 조회 API")
class PromotionControllerTest extends ControllerDocsTest {

	private static final String PROMOTIONS = "/api/v1/promotions";
	private static final String PROMOTION = PROMOTIONS + "/{promotionId}";
	private static final String IMAGE_URL = "https://cdn.example.com/promotions/7/noon.png";
	private static final LocalDateTime ISSUE_START = LocalDateTime.parse("2026-12-28T03:00:00");

	@Autowired
	private PromotionQueryService promotionQueryService;

	@Nested
	@DisplayName("이벤트 목록 조회")
	class GetPromotionsTest {

		@Test
		@DisplayName("로그인 없이 서비스가 정한 순서대로 이벤트를 응답하고 안내가 없으면 null로 응답한다")
		void returnsPromotions() throws Exception {
			given(promotionQueryService.getPromotions()).willReturn(List.of(promotion(),
				new PublicPromotion(9L, "새해 쿠폰", null, "https://cdn.example.com/promotions/9/new-year.png",
					LocalDate.parse("2027-01-01"), LocalDate.parse("2027-01-03"))));

			mockMvc.perform(get(PROMOTIONS))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.infos[*].id").value(contains(7, 9)))
				.andExpect(jsonPath("$.data.infos[0].image_url").value(is(IMAGE_URL)))
				.andExpect(jsonPath("$.data.infos[0].start_date").value(is("2026-12-25")))
				.andExpect(jsonPath("$.data.infos[0].end_date").value(is("9999-12-31")))
				.andExpect(jsonPath("$.data.infos[1].description").value(nullValue()))
				.andDo(documentHandler(successResponse(promotionFields("infos[]."))));
		}
	}

	@Nested
	@DisplayName("이벤트 상세 조회")
	class GetPromotionTest {

		@Test
		@DisplayName("로그인 없이 이벤트와 오늘 회차, 다음에 열리는 시각, 서버 시각을 응답한다")
		void returnsPromotion() throws Exception {
			given(promotionQueryService.getPromotion(7L))
				.willReturn(new PublicPromotionDetail(promotion(), Optional.of(coupon(50000, 20000)),
					Optional.of(ISSUE_START.plusDays(1)), ISSUE_START.plusHours(1)));

			mockMvc.perform(get(PROMOTION, 7))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(7)))
				.andExpect(jsonPath("$.data.name").value(is("매일 정오 쿠폰")))
				.andExpect(jsonPath("$.data.coupon.id").value(is(101)))
				.andExpect(jsonPath("$.data.coupon.issue_start_at").value(is("2026-12-28T03:00:00Z")))
				.andExpect(jsonPath("$.data.coupon.event_date").value(is("2026-12-28")))
				.andExpect(jsonPath("$.data.coupon.issuance_status").value(is("OPEN")))
				.andExpect(jsonPath("$.data.next_issue_start_at").value(is("2026-12-29T03:00:00Z")))
				.andExpect(jsonPath("$.data.server_time").value(is("2026-12-28T04:00:00Z")))
				.andDo(documentHandler(
					pathParameters(parameterWithName("promotionId").description("이벤트 ID")),
					successResponse(promotionFields(""))
						.andWithPrefix("data.",
							fieldWithPath("coupon").optional().type(JsonFieldType.OBJECT).description(
								"오늘(한국 날짜) 회차. 활성이고 재고 준비를 마쳤으며 발급 종료 전일 때만 있고 아니면 null"))
						.andWithPrefix("data.coupon.", couponFields())
						.andWithPrefix("data.",
							fieldWithPath("next_issue_start_at").optional().type(JsonFieldType.STRING).description(
								"coupon 다음에(coupon이 null이면 지금부터) 가장 먼저 열릴 회차의 발급 시작 UTC 시각. 없으면 null"),
							fieldWithPath("server_time").description(
								"coupon과 issuance_status, next_issue_start_at을 정할 때 쓴 서버 UTC 시각. coupon이 null이어도 있음"))));
		}

		@Test
		@DisplayName("비어 있는 할인 조건, 없는 회차와 다음 시각은 null로 응답하고 서버 시각은 그대로 응답한다")
		void returnsNullForMissingValues() throws Exception {
			given(promotionQueryService.getPromotion(7L))
				.willReturn(new PublicPromotionDetail(promotion(), Optional.of(coupon(null, null)), Optional.empty(),
					ISSUE_START));
			given(promotionQueryService.getPromotion(9L))
				.willReturn(new PublicPromotionDetail(promotion(), Optional.empty(), Optional.empty(), ISSUE_START));

			mockMvc.perform(get(PROMOTION, 7))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.coupon.min_payment_price").value(nullValue()))
				.andExpect(jsonPath("$.data.coupon.max_discount_amount").value(nullValue()));
			mockMvc.perform(get(PROMOTION, 9))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.coupon").value(nullValue()))
				.andExpect(jsonPath("$.data.next_issue_start_at").value(nullValue()))
				.andExpect(jsonPath("$.data.server_time").value(is("2026-12-28T03:00:00Z")));
		}

		@Test
		@DisplayName("없거나 꺼진 이벤트면 404(CP020)로 응답한다")
		void writesNotFound() throws Exception {
			willThrow(new CoreException(ErrorType.PROMOTION_NOT_FOUND)).given(promotionQueryService).getPromotion(7L);

			documentError(mockMvc.perform(get(PROMOTION, 7)), ErrorType.PROMOTION_NOT_FOUND,
				"이벤트가 없거나 꺼져 있음. 둘을 구별하지 않음");
		}

		@Test
		@DisplayName("이벤트 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(get(PROMOTION, "abc")), ErrorType.INVALID_TYPE_VALUE, "경로의 이벤트 ID가 숫자가 아님");

			then(promotionQueryService).shouldHaveNoInteractions();
		}
	}

	/** 상시 이벤트 */
	private static PublicPromotion promotion() {
		return new PublicPromotion(7L, "매일 정오 쿠폰", "매일 정오에 100장을 드립니다.", IMAGE_URL,
			LocalDate.parse("2026-12-25"), LocalDate.parse("9999-12-31"));
	}

	private static PublicPromotionCoupon coupon(Integer minPaymentPrice, Integer maxDiscountAmount) {
		return new PublicPromotionCoupon(101L, "고객 감사 쿠폰", DiscountType.PERCENTAGE, 10, minPaymentPrice,
			maxDiscountAmount, ISSUE_START, LocalDateTime.parse("2026-12-28T14:59:59"), ISSUE_START,
			LocalDateTime.parse("2027-01-03T14:59:59"), 100, LocalDate.parse("2026-12-28"), CouponIssuanceStatus.OPEN);
	}

	private static FieldDescriptor[] promotionFields(String prefix) {
		return new FieldDescriptor[] {
			fieldWithPath(prefix + "id").description("이벤트 ID"),
			fieldWithPath(prefix + "name").description("이벤트 이름"),
			fieldWithPath(prefix + "description").optional().type(JsonFieldType.STRING)
				.description("이벤트 안내. 없으면 null, 관리자가 비웠으면 빈 문자열"),
			fieldWithPath(prefix + "image_url").description("이미지 주소"),
			fieldWithPath(prefix + "start_date").description("이벤트를 여는 첫 한국 날짜(YYYY-MM-DD)"),
			fieldWithPath(prefix + "end_date")
				.description("이벤트를 여는 마지막 한국 날짜(YYYY-MM-DD, 포함). 상시 이벤트면 9999-12-31이며 화면에 보이지 않음")};
	}

	private static FieldDescriptor[] couponFields() {
		return new FieldDescriptor[] {
			fieldWithPath("id").description("회차의 쿠폰 ID. 발급 API의 couponId"),
			fieldWithPath("name").description("쿠폰 이름. 쿠폰함에 나오는 이름"),
			fieldWithPath("discount_type").description("할인 종류. FIXED_AMOUNT(정액)·PERCENTAGE(정률)"),
			fieldWithPath("discount_value").description("할인 값. 정액은 원, 정률은 퍼센트"),
			fieldWithPath("min_payment_price").optional().type(JsonFieldType.NUMBER)
				.description("할인 전 숙박 금액의 하한. null이면 하한 없음"),
			fieldWithPath("max_discount_amount").optional().type(JsonFieldType.NUMBER)
				.description("정률 할인액 상한. null이면 상한 없음, 정액에는 적용하지 않음"),
			fieldWithPath("issue_start_at").description("발급 시작 UTC 시각(포함)"),
			fieldWithPath("issue_end_at").description("발급 종료 UTC 시각(제외)"),
			fieldWithPath("usable_from").description("사용 시작 UTC 시각(포함)"),
			fieldWithPath("usable_until").description("사용 종료 UTC 시각(제외)"),
			fieldWithPath("total_quantity").description("전체 수량. 남은 수량이 아님"),
			fieldWithPath("event_date").description("회차를 여는 한국 날짜(YYYY-MM-DD)"),
			fieldWithPath("issuance_status").description(
				"발급 상태. 시작 전이면 UPCOMING, 시작 후 total_quantity만큼 모두 저장되면 SOLD_OUT, 그 밖은 OPEN. 실제 발급은 다시 확인")};
	}
}
