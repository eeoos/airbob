package kr.kro.airbob.core.domain.payment;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class PaymentOperationExecutionFenceUnavailableException extends BaseException {

	public PaymentOperationExecutionFenceUnavailableException() {
		super(ErrorType.PAYMENT_OPERATION_EXECUTION_FENCE_UNAVAILABLE);
	}
}
