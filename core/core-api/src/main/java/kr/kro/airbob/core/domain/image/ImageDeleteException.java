package kr.kro.airbob.core.domain.image;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ImageDeleteException extends BaseException {
	public ImageDeleteException() {
		super(ErrorType.IMAGE_DELETE_FAILED);
	}
}
