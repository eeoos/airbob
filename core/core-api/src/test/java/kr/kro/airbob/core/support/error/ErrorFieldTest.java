package kr.kro.airbob.core.support.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.validation.MapBindingResult;

@DisplayName("입력 검증 필드 오류 변환")
class ErrorFieldTest {

	private static final String REJECTED_SECRET = "secret-validation-value";

	@ParameterizedTest
	@ValueSource(strings = {
		"evidenceReference",
		"paymentKey",
		"password",
		"accessToken",
		"refresh_token",
		"apiSecret",
		"credentials.authorization",
		"signingPrivateKey"
	})
	@DisplayName("민감한 필드는 검증 메시지 대신 제약 이름을 사유로 쓴다")
	void masksTheReasonOfSensitiveFieldsWithTheConstraintName(String field) {
		MapBindingResult bindingResult = new MapBindingResult(Map.of(field, REJECTED_SECRET), "request");
		bindingResult.rejectValue(field, "Pattern", "must not be " + REJECTED_SECRET);

		ErrorField error = ErrorField.from(bindingResult.getFieldError());

		assertThat(error).isEqualTo(new ErrorField(field, "Pattern"));
	}

	@Test
	@DisplayName("일반 필드는 검증 메시지를 사유로 쓴다")
	void usesTheValidationMessageAsTheReasonOfOrdinaryFields() {
		MapBindingResult bindingResult = new MapBindingResult(Map.of("displayName", "short-name"), "request");
		bindingResult.rejectValue("displayName", "Size", "must contain at least 32 characters");

		ErrorField error = ErrorField.from(bindingResult.getFieldError());

		assertThat(error).isEqualTo(new ErrorField("displayName", "must contain at least 32 characters"));
	}
}
