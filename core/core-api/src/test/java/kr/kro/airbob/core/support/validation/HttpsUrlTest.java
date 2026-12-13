package kr.kro.airbob.core.support.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("값이 있으면 호스트가 있는 https URL이어야 하는 검증")
class HttpsUrlTest {

	private final HttpsUrl.Validator validator = new HttpsUrl.Validator();

	@Test
	@DisplayName("값이 없으면(null) 검사하지 않는다")
	void acceptsNull() {
		assertThat(validator.isValid(null, null)).isTrue();
	}

	@ParameterizedTest(name = "[{index}] {0}")
	@ValueSource(strings = {"https://example.invalid/a.png", "HTTPS://example.invalid", "HtTpS://example.invalid",
		"https://example.invalid:8443/a?b#c", "https://example.invalid:1", "https://example.invalid:65535",
		"https://user@example.invalid/a.png", "https://[::1]/a.png", "https://127.0.0.1/a.png"})
	@DisplayName("스킴이 https(대소문자 무관)이고 호스트가 있으며 포트가 없거나 1~65535면 받는다")
	void acceptsHttpsUrlsWithHost(String value) {
		assertThat(validator.isValid(value, null)).isTrue();
	}

	@ParameterizedTest(name = "[{index}] {0}")
	@ValueSource(strings = {"", "http://example.invalid/a.png", "ftp://example.invalid", "javascript:alert(1)",
		"https:example.invalid", "//example.invalid/a.png", "example.invalid/a.png", "https://", "https:///a.png",
		"https://:443/a.png", "https://@/a.png", "https://example.invalid:abc", "https://example.invalid:0",
		"https://example.invalid:65536", "https://exa mple.invalid", " https://example.invalid",
		"https://example.invalid/a　b.png", "https://example.invalid/a b.png",
		"https://example.invalid/a\u0007b.png", "https://example.invalid/a\u0085b.png", "https://example.invalid/%zz"})
	@DisplayName("https가 아니거나 호스트가 없거나 포트가 범위 밖이거나 공백·제어 문자가 있거나 URI로 해석되지 않으면 거절한다")
	void rejectsOtherValues(String value) {
		assertThat(validator.isValid(value, null)).isFalse();
	}
}
