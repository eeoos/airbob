package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponNotFoundException extends BaseException {

	public CouponNotFoundException() {
		super(ErrorType.COUPON_NOT_FOUND);
	}
}
