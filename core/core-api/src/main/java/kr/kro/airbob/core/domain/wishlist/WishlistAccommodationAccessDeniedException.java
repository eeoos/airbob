package kr.kro.airbob.core.domain.wishlist;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class WishlistAccommodationAccessDeniedException extends BaseException {

	public WishlistAccommodationAccessDeniedException() {
		super(ErrorType.WISHLIST_ACCOMMODATION_ACCESS_DENIED);
	}
}
