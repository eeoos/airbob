package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
	private CouponCampaignChanger changer;

	@BeforeEach
	void createChanger() {
		changer = new CouponCampaignChanger(couponReader, couponWriter, store);
		given(couponReader.readDatabaseNow()).willReturn(NOW);
	}

	@Test
	@DisplayName("준비한 적이 없는데 발급 내역이 있는 캠페인은 준비하지 않고 발급 정보도 만들지 않는다")
	void rejectsPreparationOfPreviouslyIssuedCampaign() {
		given(couponReader.readForUpdate(1L)).willReturn(campaign(null));
		given(couponReader.countIssued(1L)).willReturn(1L);

		assertThatThrownBy(() -> changer.prepareStock(1L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType())
				.isEqualTo(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED));

		then(store).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("시작된 것을 닫은 뒤에 알았는데 다시 열지도 못하면, 닫힌 채 두고 시작된 캠페인으로 거절한다")
	void rejectsStartedCampaignEvenWhenItCannotBeReopened() {
		given(couponReader.readForUpdate(1L)).willReturn(campaign(NOW.minusDays(1)));
		given(store.close(any())).willReturn(new CouponCampaignClosing(true, false));
		willThrow(new CouponRedisRejectedException("stopped", null)).given(store).open(any());

		assertThatThrownBy(() -> changer.delete(1L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_CONFIGURATION_LOCKED));

		then(couponWriter).shouldHaveNoInteractions();
	}

	private static Coupon campaign(LocalDateTime preparedAt) {
		return Coupon.builder().id(1L).name("coupon").discountType(DiscountType.FIXED_AMOUNT).discountValue(1000)
			.totalQuantity(10).isActive(true).issueStartAt(NOW.plusHours(1)).issueEndAt(NOW.plusHours(2))
			.usableFrom(NOW).usableUntil(NOW.plusDays(1)).stockPreparedAt(preparedAt).build();
	}
}
