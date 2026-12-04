package kr.kro.airbob.core.support.cursor.exception;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CursorEncodingException extends BaseException {

	public CursorEncodingException() {
		super(ErrorType.CURSOR_ENCODING_ERROR);
	}

	public CursorEncodingException(String message) {
		super(message, ErrorType.CURSOR_ENCODING_ERROR);
	}
}
