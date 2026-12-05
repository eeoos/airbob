package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponInvalidConfigurationException extends BaseException {
	public CouponInvalidConfigurationException() {
		super(ErrorType.COUPON_INVALID_CONFIGURATION);
	}
}
