package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponNotApplicableException extends BaseException {

	public CouponNotApplicableException() {
		super(ErrorType.COUPON_NOT_APPLICABLE);
	}
}
