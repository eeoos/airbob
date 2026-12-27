package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.domain.coupon.promotion.Promotion;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionReader;
import kr.kro.airbob.core.domain.coupon.redis.CouponCampaignClosing;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/**
 * API로는 만들기 어려운 데이터와 실패 순서만 확인
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("쿠폰 캠페인 설정 변경")
class CouponCampaignChangerTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 9, 10, 0);

	@Mock
	private CouponReader couponReader;
	@Mock
	private CouponWriter couponWriter;
	@Mock
	private CouponIssuanceStore store;
	@Mock
	private PromotionReader promotionReader;
	private CouponCampaignChanger changer;

	@BeforeEach
	void createChanger() {
		changer = new CouponCampaignChanger(couponReader, couponWriter, promotionReader, store);
		given(couponReader.readDatabaseNow()).willReturn(NOW);
		given(promotionReader.readByCouponForShare(1L)).willReturn(Promotion.builder().id(1L).isActive(true).build());
	}

	@Test
	@DisplayName("준비한 적이 없는데 발급 내역이 있는 캠페인은 준비하지 않고 발급 정보도 만들지 않는다")
	void rejectsPreparationOfPreviouslyIssuedCampaign() {
		given(couponReader.readForUpdate(1L)).willReturn(campaign(null, true));
		given(couponReader.countIssued(1L)).willReturn(1L);

		assertThatThrownBy(() -> changer.prepareStock(1L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType())
				.isEqualTo(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED));

		then(store).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("발급 시작 시각이 된 캠페인은 발급 저장소를 부르지 않고 준비를 거절한다")
	void rejectsPreparationAtIssueStartWithoutStore() {
		given(couponReader.readDatabaseNow()).willReturn(NOW.plusHours(1));
		given(couponReader.readForUpdate(1L)).willReturn(campaign(null, true));

		assertThatThrownBy(() -> changer.prepareStock(1L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType())
				.isEqualTo(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED));

		then(store).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("시작된 것을 닫은 뒤에 알았는데 다시 열지도 못하면, 닫힌 채 두고 시작된 캠페인으로 거절한다")
	void rejectsStartedCampaignEvenWhenItCannotBeReopened() {
		given(couponReader.readForUpdate(1L)).willReturn(campaign(NOW.minusDays(1), true));
		given(store.close(any())).willReturn(new CouponCampaignClosing(true, false));
		willThrow(new CouponRedisRejectedException("stopped", null)).given(store).open(any(), anyBoolean());

		assertLocked(() -> changer.delete(1L));

		then(couponWriter).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("꺼진 이벤트의 캠페인은 시작된 것을 닫은 뒤에 알아 거절해도, 꺼진 채 다시 열어 발급하지 않는다")
	void reopensCampaignOfTurnedOffPromotionAsSuspendedWhenRejected() {
		given(promotionReader.readByCouponForShare(1L)).willReturn(Promotion.builder().id(1L).isActive(false).build());
		given(couponReader.readForUpdate(1L)).willReturn(campaign(NOW.minusDays(1), true));
		given(store.close(any())).willReturn(new CouponCampaignClosing(true, false));

		assertLocked(() -> changer.delete(1L));

		then(store).should().open(any(), eq(true));
	}

	@Test
	@DisplayName("비활성 캠페인은 시작된 것을 닫은 뒤에 알아도 열지 않고, 닫힌 채 두고 거절한다")
	void keepsInactiveCampaignClosedWhenRejected() {
		given(couponReader.readForUpdate(1L)).willReturn(campaign(NOW.minusDays(1), false));
		given(store.close(any())).willReturn(new CouponCampaignClosing(true, false));
		// 거절되면 활성으로 바꾸려던 값도 저장되지 않음
		CouponPatch activation = new CouponPatch(null, null, null, null, null, null, null, null, null, null, true,
			null);

		assertLocked(() -> changer.changeQuantity(1L, 20));
		assertLocked(() -> changer.update(1L, activation));

		then(store).should(never()).open(any(), anyBoolean());
	}

	@Test
	@DisplayName("재고를 준비한 뒤 비활성으로 바꾼 캠페인도 발급 시작 시각이 되면 발급 저장소를 부르지 않고 시작된 캠페인으로 거절한다")
	void locksInactivePreparedCampaignAtIssueStartWithoutStore() {
		given(couponReader.readDatabaseNow()).willReturn(NOW.plusHours(1));
		given(couponReader.readForUpdate(1L)).willReturn(campaign(NOW.minusDays(1), false));

		assertLocked(() -> changer.delete(1L));

		then(store).shouldHaveNoInteractions();
	}

	private static void assertLocked(ThrowingCallable change) {
		assertThatThrownBy(change).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_CONFIGURATION_LOCKED));
	}

	private static Coupon campaign(LocalDateTime preparedAt, boolean active) {
		return Coupon.builder().id(1L).promotionId(1L).eventDate(LocalDate.of(2026, 10, 9)).name("coupon")
			.discountType(DiscountType.FIXED_AMOUNT).discountValue(1000)
			.totalQuantity(10).isActive(active).issueStartAt(NOW.plusHours(1)).issueEndAt(NOW.plusHours(2))
			.usableFrom(NOW).usableUntil(NOW.plusDays(1)).stockPreparedAt(preparedAt).build();
	}
}
