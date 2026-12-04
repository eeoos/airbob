package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationAccessDeniedException extends BaseException {

	public ReservationAccessDeniedException() {
		super(ErrorType.RESERVATION_ACCESS_DENIED);
	}
}
