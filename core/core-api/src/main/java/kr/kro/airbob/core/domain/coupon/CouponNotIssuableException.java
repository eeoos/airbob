package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponNotIssuableException extends BaseException {

	public CouponNotIssuableException() {
		super(ErrorType.COUPON_NOT_ISSUABLE);
	}
}
