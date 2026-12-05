package kr.kro.airbob.core.domain.accommodation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class InvalidAccommodationTypeException extends BaseException {

	public InvalidAccommodationTypeException() {
		super(ErrorType.ACCOMMODATION_INVALID_TYPE);
	}
}
