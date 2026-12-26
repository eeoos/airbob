package kr.kro.airbob.core.domain.coupon.promotion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/** API의 필드 검사를 거치지 않은 값도 이벤트로 남지 않는지 확인, 필드 사이 조건은 PromotionManagementApiIntegrationTest가 확인 */
@DisplayName("이벤트의 설정 검사")
class PromotionTest {

	@Test
	@DisplayName("모든 값이 허용 범위의 끝이면 받는다")
	void acceptsBoundaryValues() {
		Promotion promotion = validPromotion().name("쿠".repeat(255)).couponName("쿠".repeat(255))
			.description("쿠".repeat(1000))
			.startDate(LocalDate.of(1000, 1, 1)).endDate(LocalDate.of(9999, 12, 31)).displayOrder(0)
			.discountValue(100).maxDiscountAmount(1).minPaymentPrice(0).totalQuantity(1)
			.issueStartTime(LocalTime.of(1, 0)).issueEndTime(LocalTime.of(1, 0, 1)).usableDays(365).build();

		promotion.validateConfiguration();

		assertThat(promotion.getUsableDays()).isEqualTo(365);
	}

	static Stream<UnaryOperator<Promotion.PromotionBuilder<?, ?>>> outOfRangeValues() {
		return Stream.of(
			promotion -> promotion.name(" "),
			promotion -> promotion.name("쿠".repeat(256)),
			promotion -> promotion.couponName(" "),
			promotion -> promotion.couponName("쿠".repeat(256)),
			promotion -> promotion.description("쿠".repeat(1001)),
			promotion -> promotion.displayOrder(-1),
			promotion -> promotion.discountValue(0),
			promotion -> promotion.maxDiscountAmount(0),
			promotion -> promotion.minPaymentPrice(-1),
			promotion -> promotion.totalQuantity(0),
			promotion -> promotion.usableDays(0),
			promotion -> promotion.usableDays(366),
			promotion -> promotion.issueStartTime(LocalTime.of(12, 0, 0, 1)));
	}

	@ParameterizedTest(name = "[{index}]")
	@MethodSource("outOfRangeValues")
	@DisplayName("범위를 벗어난 값이 하나라도 있으면 CP013으로 거절한다")
	void rejectsOutOfRangeValue(UnaryOperator<Promotion.PromotionBuilder<?, ?>> change) {
		Promotion promotion = change.apply(validPromotion()).build();

		assertThatThrownBy(promotion::validateConfiguration).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_INVALID_CONFIGURATION));
	}

	private static Promotion.PromotionBuilder<?, ?> validPromotion() {
		return Promotion.builder().name("이벤트").couponName("쿠폰").startDate(LocalDate.of(2026, 12, 25))
			.endDate(LocalDate.of(2026, 12, 31)).displayOrder(1).discountType(DiscountType.PERCENTAGE).discountValue(10)
			.totalQuantity(100).issueStartTime(LocalTime.of(12, 0)).issueEndTime(LocalTime.of(23, 59, 59))
			.usableDays(1);
	}
}
