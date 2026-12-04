package kr.kro.airbob.core.domain.accommodation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class InvalidAccommodationAmenityException extends BaseException {

	public InvalidAccommodationAmenityException() {
		super(ErrorType.ACCOMMODATION_INVALID_AMENITY);
	}
}
