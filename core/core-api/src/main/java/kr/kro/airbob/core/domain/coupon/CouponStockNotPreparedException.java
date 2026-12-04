package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponStockNotPreparedException extends BaseException {

	public CouponStockNotPreparedException() {
		super(ErrorType.COUPON_STOCK_NOT_PREPARED);
	}
}
