package kr.kro.airbob.core.support.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.net.URI;
import java.net.URISyntaxException;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * 값이 있으면 호스트가 있는 https URL
 * null은 검사하지 않음(생략·null 허용 필드)
 * 사용자 정보(user@)와 허용 호스트 범위는 보지 않음
 * 호스트는 ASCII만 인식(java.net.URI), 국제화 도메인은 Punycode(xn--) 표기만 통과, 경로의 비ASCII 글자는 통과
 */
@Documented
@Constraint(validatedBy = HttpsUrl.Validator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.TYPE_USE,
	ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface HttpsUrl{
	String message() default "https URL이어야 합니다.";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

	class Validator implements ConstraintValidator<HttpsUrl, CharSequence> {

		private static final int MAX_PORT = 65535;

		// 공백·제어 문자가 없고 java.net.URI로 해석되며 스킴이 https(대소문자 무관)
		// 서버 기반 authority의 호스트가 있고 포트는 없거나 1~65535
		@Override
		public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
			if (value == null) {
				return true;
			}
			String text = value.toString();
			if (text.codePoints().anyMatch(Validator::isSpaceOrControl)) {
				return false;
			}
			URI uri;
			try {
				uri = new URI(text);
			} catch (URISyntaxException exception) {
				return false;
			}
			int port = uri.getPort();
			return "https".equalsIgnoreCase(uri.getScheme())
				&& uri.getHost() != null && !uri.getHost().isEmpty()
				&& (port == -1 || (port >= 1 && port <= MAX_PORT));
		}

		// 자바 공백(isWhitespace), 유니코드 공백 문자(isSpaceChar, 전각 공백 U+3000 포함), 제어 문자(isISOControl)
		private static boolean isSpaceOrControl(int character) {
			return Character.isWhitespace(character) || Character.isSpaceChar(character)
				|| Character.isISOControl(character);
		}
	}
}
