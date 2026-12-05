package kr.kro.airbob.core.support.cursor.exception;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CursorDecodingException extends BaseException {

	public CursorDecodingException(Throwable cause) {
		super(cause, ErrorType.CURSOR_DECODING_ERROR);
	}
}
