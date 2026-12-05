package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationPaymentAttemptTooLateException extends BaseException {

	public ReservationPaymentAttemptTooLateException() {
		super(ErrorType.RESERVATION_PAYMENT_ATTEMPT_TOO_LATE);
	}
}
