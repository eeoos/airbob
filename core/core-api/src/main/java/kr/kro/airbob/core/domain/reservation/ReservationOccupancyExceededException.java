package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationOccupancyExceededException extends BaseException {

	public ReservationOccupancyExceededException() {
		super(ErrorType.RESERVATION_OCCUPANCY_EXCEEDED);
	}
}
