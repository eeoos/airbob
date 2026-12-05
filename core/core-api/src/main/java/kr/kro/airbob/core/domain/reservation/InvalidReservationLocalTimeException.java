package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class InvalidReservationLocalTimeException extends BaseException {

	public InvalidReservationLocalTimeException() {
		super(ErrorType.RESERVATION_LOCAL_TIME_INVALID);
	}
}
