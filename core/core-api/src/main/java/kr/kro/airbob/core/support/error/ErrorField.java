package kr.kro.airbob.core.support.error;

import java.util.List;
import java.util.Locale;

import org.springframework.validation.FieldError;

/**
 * 응답 error.data 목록의 필드 오류 한 칸
 * 입력 검증(C001)은 처리기가 BindingResult에서 만들고, 게시 검증(A009)은 던지는 쪽이 CoreException의 data로 넘김
 * 거절 값은 담지 않음
 */
public record ErrorField(String field, String reason) {

	private static final List<String> SENSITIVE_FIELD_MARKERS = List.of(
		"evidencereference",
		"paymentkey",
		"password",
		"token",
		"secret",
		"credential",
		"authorization",
		"privatekey",
		"apikey");

	/**
	 * 스프링 검증 오류의 필드와 사유
	 * 타입 변환 실패의 메시지는 거절 값과 자바 타입을 담아 오류 코드(typeMismatch)를 사유로 씀
	 * 민감한 필드는 검증 메시지가 값을 담을 수 있어 제약 이름(NotBlank 등)을 사유로 씀
	 */
	public static ErrorField from(FieldError error) {
		if (error.isBindingFailure() || isSensitive(error.getField())) {
			return new ErrorField(error.getField(), error.getCode() == null ? "Validation" : error.getCode());
		}
		return new ErrorField(error.getField(), error.getDefaultMessage());
	}

	private static boolean isSensitive(String field) {
		String normalizedField = field.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
		return SENSITIVE_FIELD_MARKERS.stream().anyMatch(normalizedField::contains);
	}
}
