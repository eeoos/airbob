package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class InvalidReservationStatusException extends BaseException {

	public InvalidReservationStatusException() {
		super(ErrorType.RESERVATION_CONFLICT);
	}

	public InvalidReservationStatusException(ErrorType errorType) {
		super(errorType);
	}
}
