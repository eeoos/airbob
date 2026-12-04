package kr.kro.airbob.core.domain.image;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class EmptyImageFileException extends BaseException {
	public EmptyImageFileException() {
		super(ErrorType.EMPTY_IMAGE_FILE);
	}
}
