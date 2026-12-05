package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationInventoryNotReadyException extends BaseException {

	public ReservationInventoryNotReadyException() {
		super(ErrorType.RESERVATION_INVENTORY_NOT_READY);
	}
}
