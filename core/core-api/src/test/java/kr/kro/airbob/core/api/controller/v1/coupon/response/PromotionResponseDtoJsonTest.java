package kr.kro.airbob.core.api.controller.v1.coupon.response;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotion;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotionCoupon;
import kr.kro.airbob.core.domain.coupon.promotion.PublicPromotionDetail;
import tools.jackson.databind.ObjectMapper;

@Tag("context")
@JsonTest
@DisplayName("쿠폰 이벤트 목록과 상세의 프론트 공유 JSON 계약")
class PromotionResponseDtoJsonTest {

	private static final LocalDateTime ISSUE_START = LocalDateTime.of(2026, 12, 28, 3, 0); // 한국 시간 12시
	private static final LocalDateTime BEFORE_START = ISSUE_START.minusHours(1);
	private static final LocalDateTime NEXT_ISSUE_START = ISSUE_START.plusDays(1);
	private static final LocalDate PERPETUAL = LocalDate.of(9999, 12, 31);

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	@DisplayName("목록은 상시 이벤트의 종료일을 9999-12-31로, 안내가 없는 이벤트의 description을 null로 반환한다")
	void includesPerpetualAndLimitedPromotions() throws Exception {
		assertContract("promotions.json", PromotionResponseDto.PublicPromotionInfos.from(List.of(
			promotion(PERPETUAL),
			new PublicPromotion(9L, "새해 쿠폰", null, "https://cdn.example.com/promotions/9/new-year.png",
				LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 3)))));
	}

	@Test
	@DisplayName("상세는 오늘 회차의 세 상태와 회차가 없는 날, 끝난 이벤트를 구분하고 없는 값은 null로, 서버 시각은 언제나 반환한다")
	void includesEveryCouponState() throws Exception {
		assertContract("promotion-details.json", Map.of(
			"UPCOMING", detail(PERPETUAL, coupon(0, BEFORE_START), NEXT_ISSUE_START, BEFORE_START),
			"OPEN", detail(PERPETUAL, coupon(99, ISSUE_START), NEXT_ISSUE_START, ISSUE_START),
			"SOLD_OUT", detail(PERPETUAL, coupon(100, ISSUE_START), NEXT_ISSUE_START, ISSUE_START),
			"NO_COUPON", detail(PERPETUAL, null, NEXT_ISSUE_START, ISSUE_START),
			"ENDED", detail(LocalDate.of(2026, 12, 27), null, null, ISSUE_START)));
	}

	private void assertContract(String name, Object response) throws Exception {
		try (var fixture = new ClassPathResource("contracts/" + name).getInputStream()) {
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(response)))
				.isEqualTo(objectMapper.readTree(fixture));
		}
	}

	private PromotionResponseDto.PublicPromotionDetailInfo detail(LocalDate endDate, PublicPromotionCoupon coupon,
		LocalDateTime nextIssueStartAt, LocalDateTime serverTime) {
		return PromotionResponseDto.PublicPromotionDetailInfo.from(
			new PublicPromotionDetail(promotion(endDate), Optional.ofNullable(coupon),
				Optional.ofNullable(nextIssueStartAt), serverTime));
	}

	private PublicPromotion promotion(LocalDate endDate) {
		return new PublicPromotion(7L, "매일 정오 쿠폰", "매일 정오에 100장을 드립니다.",
			"https://cdn.example.com/promotions/7/noon.png", LocalDate.of(2026, 12, 25), endDate);
	}

	private PublicPromotionCoupon coupon(int savedCount, LocalDateTime now) {
		return PublicPromotionCoupon.of(Coupon.builder().id(101L).promotionId(7L).eventDate(LocalDate.of(2026, 12, 28))
			.name("고객 감사 쿠폰").discountType(DiscountType.PERCENTAGE).discountValue(10)
			.minPaymentPrice(50_000).maxDiscountAmount(20_000)
			.issueStartAt(ISSUE_START).issueEndAt(LocalDateTime.of(2026, 12, 28, 14, 59, 59))
			.usableFrom(ISSUE_START).usableUntil(LocalDateTime.of(2027, 1, 3, 14, 59, 59))
			.isActive(true).totalQuantity(100).build(), savedCount, now);
	}
}
