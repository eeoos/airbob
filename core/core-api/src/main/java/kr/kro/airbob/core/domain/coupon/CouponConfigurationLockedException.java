package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponConfigurationLockedException extends BaseException {
	public CouponConfigurationLockedException() {
		super(ErrorType.COUPON_CONFIGURATION_LOCKED);
	}
}
