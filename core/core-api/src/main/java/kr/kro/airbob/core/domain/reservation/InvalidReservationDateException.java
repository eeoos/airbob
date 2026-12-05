package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class InvalidReservationDateException extends BaseException {

	public InvalidReservationDateException() {
		super(ErrorType.INVALID_RESERVATION_DATE);
	}
}
