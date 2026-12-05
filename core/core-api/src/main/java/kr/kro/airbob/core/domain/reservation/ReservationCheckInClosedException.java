package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationCheckInClosedException extends BaseException {

	public ReservationCheckInClosedException() {
		super(ErrorType.RESERVATION_CHECK_IN_CLOSED);
	}
}
