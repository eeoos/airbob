package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationConflictException extends BaseException {

	public ReservationConflictException() {
		super(ErrorType.RESERVATION_CONFLICT);
	}
}
