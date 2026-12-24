package kr.kro.airbob.core.domain.coupon;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CouponStockPreparationService {
	private final CouponCampaignChanger changer;
	private final CouponCampaignSynchronizer synchronizer;

	/**
	 * @throws CoreException 장애로 끝내지 못하면 COUPON_ISSUANCE_UNAVAILABLE, 캠페인은 미준비 상태로 남아 다시 준비할 수 있음
	 */
	public void prepare(Long couponId) {
		try {
			changer.prepareStock(couponId);
		} catch (DataAccessException | TransactionException failure) {
			throw new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE, failure);
		}
		synchronizer.synchronizeAfterChange(couponId);
	}
}
