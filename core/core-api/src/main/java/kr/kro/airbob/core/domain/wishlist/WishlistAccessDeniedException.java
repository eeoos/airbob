package kr.kro.airbob.core.domain.wishlist;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class WishlistAccessDeniedException extends BaseException {

	public WishlistAccessDeniedException() {
		super(ErrorType.WISHLIST_ACCESS_DENIED);
	}
}
