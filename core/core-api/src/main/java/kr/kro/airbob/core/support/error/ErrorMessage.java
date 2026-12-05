package kr.kro.airbob.core.support.error;

/** 실패 응답의 error: ErrorType의 코드 이름과 메시지, 필드 오류 같은 추가 data(없으면 null). */
public record ErrorMessage(String code, String message, Object data) {

	public static ErrorMessage of(ErrorType errorType, Object data) {
		return new ErrorMessage(errorType.getCode().name(), errorType.getMessage(), data);
	}
}
