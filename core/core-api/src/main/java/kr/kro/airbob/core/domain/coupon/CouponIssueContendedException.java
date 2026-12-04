package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponIssueContendedException extends BaseException {
	public CouponIssueContendedException() {
		super(ErrorType.COUPON_ISSUE_CONTENDED);
	}
}
