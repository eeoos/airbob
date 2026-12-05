package kr.kro.airbob.core.domain.payment;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class PaymentOperationConflictException extends BaseException {

	public PaymentOperationConflictException() {
		super(ErrorType.PAYMENT_OPERATION_CONFLICT);
	}
}
