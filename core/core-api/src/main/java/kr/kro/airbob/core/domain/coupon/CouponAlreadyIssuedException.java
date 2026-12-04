package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponAlreadyIssuedException extends BaseException {

	public CouponAlreadyIssuedException() {
		super(ErrorType.COUPON_ALREADY_ISSUED);
	}
}
