package kr.kro.airbob.core.domain.image;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ImageUploadException extends BaseException {
	public ImageUploadException(String fileName) {
		super(fileName, ErrorType.IMAGE_UPLOAD_FAILED);
	}
}
