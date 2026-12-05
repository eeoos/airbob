package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponSoldOutException extends BaseException {

	public CouponSoldOutException() {
		super(ErrorType.COUPON_SOLD_OUT);
	}
}
