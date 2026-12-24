package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("쿠폰 재고 준비")
class CouponStockPreparationServiceTest {

	@Test
	@DisplayName("DB 장애로 끝내지 못해도 503(CP012)으로 답해 다시 준비할 수 있음을 알린다")
	void answersUnavailableWhenDatabaseFails() {
		CouponCampaignChanger changer = mock(CouponCampaignChanger.class);
		CouponCampaignSynchronizer synchronizer = mock(CouponCampaignSynchronizer.class);
		DataAccessResourceFailureException failure = new DataAccessResourceFailureException("stopped");
		willThrow(failure).given(changer).prepareStock(1L);

		assertThatThrownBy(() -> new CouponStockPreparationService(changer, synchronizer).prepare(1L))
			.hasCause(failure).isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_ISSUANCE_UNAVAILABLE));

		then(synchronizer).shouldHaveNoInteractions();
	}
}
