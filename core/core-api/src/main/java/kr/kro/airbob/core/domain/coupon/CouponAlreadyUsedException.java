package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponAlreadyUsedException extends BaseException {

	public CouponAlreadyUsedException() {
		super(ErrorType.COUPON_ALREADY_USED);
	}
}
