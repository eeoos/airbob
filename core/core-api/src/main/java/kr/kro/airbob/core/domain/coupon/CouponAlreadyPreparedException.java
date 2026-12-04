package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponAlreadyPreparedException extends BaseException {

	public CouponAlreadyPreparedException() {
		super(ErrorType.COUPON_ALREADY_PREPARED);
	}
}
