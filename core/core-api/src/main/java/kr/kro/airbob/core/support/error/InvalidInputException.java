package kr.kro.airbob.core.support.error;

public class InvalidInputException extends BaseException {
	public InvalidInputException() {
		super(ErrorType.INVALID_INPUT);
	}

	public InvalidInputException(String message) {
		super(message, ErrorType.INVALID_INPUT_VALUE);
	}
}
