package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ExpiredReservationConfirmationException extends BaseException {

	public ExpiredReservationConfirmationException() {
		super(ErrorType.CANNOT_CONFIRM_EXPIRED_RESERVATION);
	}
}
