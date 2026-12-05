package kr.kro.airbob.core.domain.payment;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class PaymentAccessDeniedException extends BaseException {

	public PaymentAccessDeniedException() {
		super(ErrorType.PAYMENT_ACCESS_DENIED);
	}
}
