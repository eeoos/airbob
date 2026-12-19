package kr.kro.airbob.core.support.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

@Documented
@Constraint(validatedBy = NotBlankWhenPresent.Validator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.TYPE_USE,
	ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface NotBlankWhenPresent{
	// 이 제약이 공백으로 보는 문자로 시작하거나 끝나지 않는 값, @Email의 regexp에 DOTALL 플래그와 함께 씀
	String NO_SURROUNDING_BLANK = "(?![\\p{javaWhitespace}\\p{javaSpaceChar}\\x{85}]).*"
		+ "(?<![\\p{javaWhitespace}\\p{javaSpaceChar}\\x{85}])";

	String message() default "공백일 수 없습니다.";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

	class Validator implements ConstraintValidator<NotBlankWhenPresent, CharSequence> {

		private static final int NEXT_LINE = 0x0085;

		@Override
		public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
			return value == null || !isBlank(value);
		}

		// 빈 값이거나 모든 글자가 이 제약이 공백으로 보는 문자인 값
		public static boolean isBlank(CharSequence value) {
			return value.codePoints().allMatch(Validator::isBlank);
		}

		// 자바 공백(isWhitespace), 유니코드 공백 문자(isSpaceChar), NEL(U+0085)
		// NEL은 유니코드 White_Space지만 두 판정 모두 거짓이라 따로 포함
		private static boolean isBlank(int character) {
			return Character.isWhitespace(character) || Character.isSpaceChar(character) || character == NEXT_LINE;
		}
	}
}
