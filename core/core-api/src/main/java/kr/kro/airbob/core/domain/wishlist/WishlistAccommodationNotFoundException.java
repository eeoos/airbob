package kr.kro.airbob.core.domain.wishlist;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class WishlistAccommodationNotFoundException extends BaseException {

	public WishlistAccommodationNotFoundException() {
		super(ErrorType.WISHLIST_ACCOMMODATION_NOT_FOUND);
	}
}
