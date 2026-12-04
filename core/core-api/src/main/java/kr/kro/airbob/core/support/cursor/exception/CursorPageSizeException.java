package kr.kro.airbob.core.support.cursor.exception;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CursorPageSizeException extends BaseException {

	public CursorPageSizeException() {
		super(ErrorType.CURSOR_PAGE_SIZE_INVALID);
	}
}
