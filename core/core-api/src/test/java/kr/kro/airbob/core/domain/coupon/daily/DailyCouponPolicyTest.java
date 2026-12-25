package kr.kro.airbob.core.domain.coupon.daily;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalTime;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/** API의 필드 검사를 거치지 않은 값도 기본값으로 남지 않는지 확인, 기존 값과 합친 조건은 DailyCouponPolicyApiIntegrationTest가 확인 */
@DisplayName("이벤트 기본값의 설정 검사")
class DailyCouponPolicyTest {

	@Test
	@DisplayName("모든 값이 허용 범위의 끝이면 받는다")
	void acceptsBoundaryValues() {
		DailyCouponPolicy policy = policy();
		policy.update(new DailyCouponPolicyPatch(true, "쿠".repeat(247), DiscountType.PERCENTAGE, 100, 1, 0, 1,
			LocalTime.of(1, 0), LocalTime.of(1, 0, 1)));

		policy.validateConfiguration();

		assertThat(policy.getName()).hasSize(247);
	}

	static Stream<DailyCouponPolicyPatch> outOfRangeValues() {
		return Stream.of(
			new DailyCouponPolicyPatch(null, " ", null, null, null, null, null, null, null),
			new DailyCouponPolicyPatch(null, "쿠".repeat(248), null, null, null, null, null, null, null),
			new DailyCouponPolicyPatch(null, null, null, 0, null, null, null, null, null),
			new DailyCouponPolicyPatch(null, null, null, null, 0, null, null, null, null),
			new DailyCouponPolicyPatch(null, null, null, null, null, -1, null, null, null),
			new DailyCouponPolicyPatch(null, null, null, null, null, null, 0, null, null),
			new DailyCouponPolicyPatch(null, null, null, null, null, null, null, LocalTime.of(12, 0, 0, 1), null),
			new DailyCouponPolicyPatch(null, null, null, null, null, null, null, null,
				LocalTime.of(23, 59, 59, 900_000_000)));
	}

	@ParameterizedTest(name = "[{index}]")
	@MethodSource("outOfRangeValues")
	@DisplayName("이름·할인 값·최대 할인액·최소 결제 금액·총수량이 범위를 벗어나거나 발급 시각에 소수 초가 있으면 COUPON_INVALID_CONFIGURATION으로 거절한다")
	void rejectsOutOfRangeValues(DailyCouponPolicyPatch patch) {
		DailyCouponPolicy policy = policy();
		policy.update(patch);

		assertThatThrownBy(policy::validateConfiguration).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_INVALID_CONFIGURATION));
	}

	private DailyCouponPolicy policy() {
		return DailyCouponPolicy.builder().name("이벤트 쿠폰").discountType(DiscountType.PERCENTAGE).discountValue(10)
			.maxDiscountAmount(20000).minPaymentPrice(50000).totalQuantity(100)
			.issueStartTime(LocalTime.of(12, 0)).issueEndTime(LocalTime.of(23, 59, 59)).build();
	}
}
