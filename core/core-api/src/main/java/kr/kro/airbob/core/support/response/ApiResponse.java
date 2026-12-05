package kr.kro.airbob.core.support.response;

import kr.kro.airbob.core.support.error.ErrorMessage;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApiResponse<T> {

	private final ResultType result;
	private final T data;
	private final ErrorMessage error;

	// 성공
	public static <T> ApiResponse<T> success(T data) {
		return new ApiResponse<>(ResultType.SUCCESS, data, null);
	}

	// 성공(데이터 X)
	public static <T> ApiResponse<T> success() {
		return new ApiResponse<>(ResultType.SUCCESS, null, null);
	}

	// 실패
	public static ApiResponse<?> error(ErrorType errorType) {
		return error(errorType, null);
	}

	// 실패(필드 오류 같은 추가 data)
	public static ApiResponse<?> error(ErrorType errorType, Object errorData) {
		return new ApiResponse<>(ResultType.ERROR, null, ErrorMessage.of(errorType, errorData));
	}
}
