package kr.kro.airbob.core.domain.image;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class InvalidImageFormatException extends BaseException {
	public InvalidImageFormatException() {
		super(ErrorType.INVALID_IMAGE_FORMAT);
	}
}
