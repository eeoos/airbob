package kr.kro.airbob.core.support.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("값이 있으면 공백만은 안 되는 검증")
class NotBlankWhenPresentTest {

	private final NotBlankWhenPresent.Validator validator = new NotBlankWhenPresent.Validator();

	@Test
	@DisplayName("값이 없으면(null) 검사하지 않는다")
	void acceptsNull() {
		assertThat(validator.isValid(null, null)).isTrue();
	}

	@ParameterizedTest(name = "[{index}] {0}")
	@ValueSource(strings = {"", " ", "\t\n", "\u00A0", "\u2003", "\u3000", "\u0085", "\u001C\u001F",
		"\u0085\u00A0 \u3000"})
	@DisplayName("빈 문자열과 유니코드 공백(NEL U+0085, 줄 바꿈 없는 공백 U+00A0, 정보 구분 문자 U+001C~001F 포함)만 있는 값은 거절한다")
	void rejectsBlankValues(String value) {
		assertThat(validator.isValid(value, null)).isFalse();
	}

	@ParameterizedTest(name = "[{index}] {0}")
	@ValueSource(strings = {"a", " a ", "\u0085a", "가\u00A0"})
	@DisplayName("공백이 아닌 글자가 하나라도 있으면 받는다")
	void acceptsValuesWithVisibleCharacters(String value) {
		assertThat(validator.isValid(value, null)).isTrue();
	}
}
