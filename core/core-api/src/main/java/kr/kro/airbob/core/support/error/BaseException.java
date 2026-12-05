package kr.kro.airbob.core.support.error;

import lombok.Getter;

@Getter
public class BaseException extends RuntimeException {
	public static final String COLON = ":";
	private final ErrorType errorType;

	public BaseException(String message, ErrorType errorType) {
		super(errorType.getMessage() + COLON + message);
		this.errorType = errorType;
	}

	public BaseException(ErrorType errorType) {
		super(errorType.getMessage());
		this.errorType = errorType;
	}

	public BaseException(Throwable cause, ErrorType errorType) {
		super(cause);
		this.errorType = errorType;
	}
}
