package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationNotFoundException extends BaseException {

	public ReservationNotFoundException() {
		super(ErrorType.RESERVATION_NOT_FOUND);
	}
}
