package kr.kro.airbob.core.domain.coupon;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CouponStockPreparationNotAllowedException extends BaseException {

	public CouponStockPreparationNotAllowedException() {
		super(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED);
	}
}
