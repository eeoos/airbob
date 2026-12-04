package kr.kro.airbob.core.domain.image;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ImageNotFoundException extends BaseException {
	public ImageNotFoundException() {
		super(ErrorType.IMAGE_NOT_FOUND);
	}
}
