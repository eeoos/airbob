package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationPaymentAttemptNotAllowedException extends BaseException {

	public ReservationPaymentAttemptNotAllowedException() {
		super(ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED);
	}
}
