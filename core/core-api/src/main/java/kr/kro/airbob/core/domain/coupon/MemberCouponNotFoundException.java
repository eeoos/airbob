package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class MemberCouponNotFoundException extends BaseException {

	public MemberCouponNotFoundException() {
		super(ErrorType.MEMBER_COUPON_NOT_FOUND);
	}
}
