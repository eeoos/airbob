package kr.kro.airbob.core.domain.wishlist;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class WishlistAccommodationDuplicateException extends BaseException {

	public WishlistAccommodationDuplicateException() {
		super(ErrorType.WISHLIST_ACCOMMODATION_DUPLICATE);
	}
}
