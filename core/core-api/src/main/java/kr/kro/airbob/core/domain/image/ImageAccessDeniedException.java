package kr.kro.airbob.core.domain.image;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ImageAccessDeniedException extends BaseException {
	public ImageAccessDeniedException() {
		super(ErrorType.IMAGE_ACCESS_DENIED);
	}
}
