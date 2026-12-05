package kr.kro.airbob.core.domain.wishlist;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class WishlistNotFoundException extends BaseException {

	public WishlistNotFoundException() {
		super(ErrorType.WISHLIST_NOT_FOUND);
	}
}
