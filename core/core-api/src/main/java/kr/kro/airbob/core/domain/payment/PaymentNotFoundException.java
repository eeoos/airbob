package kr.kro.airbob.core.domain.payment;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class PaymentNotFoundException extends BaseException {

	public PaymentNotFoundException() {
		super(ErrorType.PAYMENT_NOT_FOUND);
	}
}
