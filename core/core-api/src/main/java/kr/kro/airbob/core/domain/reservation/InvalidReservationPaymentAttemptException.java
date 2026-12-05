package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class InvalidReservationPaymentAttemptException extends BaseException {

	public InvalidReservationPaymentAttemptException() {
		super(ErrorType.RESERVATION_PAYMENT_ATTEMPT_INVALID);
	}
}
