package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("쿠폰 사용 서비스 테스트")
class CouponUsageManagerTest {

	private static final long MEMBER_ID = 7L;
	private static final long COUPON_ID = 11L;
	private static final long MEMBER_COUPON_ID = 13L;
	private static final long RESERVATION_ID = 17L;
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 8, 25, 15, 0);

	@Mock
	private MemberCouponRepository memberCouponRepository;
	@Mock
	private CouponRepository couponRepository;
	@Mock
	private CouponTimeProvider timeProvider;
	@Mock
	private MemberCoupon memberCoupon;
	@Mock
	private Coupon coupon;

	@InjectMocks
	private CouponUsageManager couponUsageManager;

	@Test
	@DisplayName("checkout은 쿠폰 정책 공유 락을 잡은 뒤 할인 계산과 조건부 사용을 수행한다")
	void locksCouponPolicyBeforeConsumingMemberCoupon() {
		given(memberCouponRepository.findByMemberIdAndCouponId(MEMBER_ID, COUPON_ID))
			.willReturn(Optional.of(memberCoupon));
		given(couponRepository.findByIdForShare(COUPON_ID)).willReturn(Optional.of(coupon));
		given(timeProvider.now()).willReturn(NOW);
		given(coupon.isUsable(NOW)).willReturn(true);
		given(coupon.calculateDiscount(100_000L)).willReturn(10_000L);
		given(memberCoupon.getId()).willReturn(MEMBER_COUPON_ID);
		given(memberCouponRepository.markUsed(MEMBER_COUPON_ID, RESERVATION_ID, NOW))
			.willReturn(1);

		long discount = couponUsageManager.use(
			MEMBER_ID, COUPON_ID, RESERVATION_ID, 100_000L);

		assertThat(discount).isEqualTo(10_000L);
		InOrder order = Mockito.inOrder(memberCouponRepository, couponRepository, coupon);
		then(memberCouponRepository).should(order).findByMemberIdAndCouponId(MEMBER_ID, COUPON_ID);
		then(couponRepository).should(order).findByIdForShare(COUPON_ID);
		then(coupon).should(order).isUsable(NOW);
		then(coupon).should(order).calculateDiscount(100_000L);
		then(memberCouponRepository).should(order)
			.markUsed(MEMBER_COUPON_ID, RESERVATION_ID, NOW);
	}

	@Test
	@DisplayName("quote 미리보기는 쿠폰 정책을 잠그거나 사용 처리하지 않는다")
	void previewDoesNotLockOrConsumeCoupon() {
		given(memberCouponRepository.findByMemberIdAndCouponIdWithCoupon(MEMBER_ID, COUPON_ID))
			.willReturn(Optional.of(memberCoupon));
		given(memberCoupon.isUsed()).willReturn(false);
		given(memberCoupon.getCoupon()).willReturn(coupon);
		given(timeProvider.now()).willReturn(NOW);
		given(coupon.isUsable(NOW)).willReturn(true);
		given(coupon.calculateDiscount(100_000L)).willReturn(10_000L);

		assertThat(couponUsageManager.preview(MEMBER_ID, COUPON_ID, 100_000L))
			.isEqualTo(10_000L);

		then(couponRepository).shouldHaveNoInteractions();
		then(memberCouponRepository).shouldHaveNoMoreInteractions();
	}

	@Test
	@DisplayName("회원이 가진 쿠폰이 아니면 사용은 MEMBER_COUPON_NOT_FOUND로 거부한다")
	void rejectsUseOfCouponTheMemberDoesNotHave() {
		given(memberCouponRepository.findByMemberIdAndCouponId(MEMBER_ID, COUPON_ID)).willReturn(Optional.empty());

		assertThatThrownBy(() -> couponUsageManager.use(MEMBER_ID, COUPON_ID, RESERVATION_ID, 100_000L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.MEMBER_COUPON_NOT_FOUND));
		then(couponRepository).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("회원이 가진 쿠폰이 아니면 할인 미리보기도 MEMBER_COUPON_NOT_FOUND로 거부한다")
	void rejectsPreviewOfCouponTheMemberDoesNotHave() {
		given(memberCouponRepository.findByMemberIdAndCouponIdWithCoupon(MEMBER_ID, COUPON_ID))
			.willReturn(Optional.empty());

		assertThatThrownBy(() -> couponUsageManager.preview(MEMBER_ID, COUPON_ID, 100_000L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.MEMBER_COUPON_NOT_FOUND));
	}
}
