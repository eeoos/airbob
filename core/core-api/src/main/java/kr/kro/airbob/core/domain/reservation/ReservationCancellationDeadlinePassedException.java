package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationCancellationDeadlinePassedException extends BaseException {

	public ReservationCancellationDeadlinePassedException() {
		super(ErrorType.RESERVATION_CANCELLATION_DEADLINE_PASSED);
	}
}
