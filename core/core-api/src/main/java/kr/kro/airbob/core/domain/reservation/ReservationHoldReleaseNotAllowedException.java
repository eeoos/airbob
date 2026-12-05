package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationHoldReleaseNotAllowedException extends BaseException {

	public ReservationHoldReleaseNotAllowedException() {
		super(ErrorType.RESERVATION_HOLD_RELEASE_NOT_ALLOWED);
	}
}
