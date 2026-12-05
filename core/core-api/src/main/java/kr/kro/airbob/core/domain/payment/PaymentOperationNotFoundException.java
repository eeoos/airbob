package kr.kro.airbob.core.domain.payment;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class PaymentOperationNotFoundException extends BaseException {

	public PaymentOperationNotFoundException() {
		super(ErrorType.PAYMENT_OPERATION_NOT_FOUND);
	}
}
