package kr.kro.airbob.core.support.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.net.URI;
import java.net.URISyntaxException;

import org.springframework.beans.factory.annotation.Value;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * 이 서비스의 이미지 저장소(cloud.cloudfront.domain)가 준 https 주소만 허용, null은 통과
 * 스킴과 호스트는 ASCII 대소문자만 무시, 다른 호스트·포트·스킴, 상대 주소, 공백이 든 값, 빈 문자열은 거절
 * 저장소 주소가 비었거나 https가 아니면 모든 값을 거절
 * 검증기가 설정 값을 주입받으므로 Spring이 만든 검증기로만 검사
 */
@Documented
@Constraint(validatedBy = StoredImageUrl.Validator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.TYPE_USE,
	ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface StoredImageUrl{
	String message() default "이미지 저장소의 https 주소여야 합니다.";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

	class Validator implements ConstraintValidator<StoredImageUrl, CharSequence> {

		private static final String HTTPS = "https://";

		// 저장소 주소 + "/", 쓸 수 없는 설정이면 null
		private final String prefix;

		public Validator(
			@Value("${cloud.cloudfront.domain:}")
			String domain) {
			String base = domain.strip();
			while (base.endsWith("/")) {
				base = base.substring(0, base.length() - 1);
			}
			boolean https = base.length() > HTTPS.length() && base.regionMatches(true, 0, HTTPS, 0, HTTPS.length());
			this.prefix = https ? base + "/" : null;
		}

		@Override
		public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
			if (value == null) {
				return true;
			}
			String url = value.toString();
			return prefix != null && url.length() > prefix.length()
				&& url.regionMatches(true, 0, prefix, 0, prefix.length()) && hasHost(url);
		}

		// 공백·제어 문자 같은 URI에 쓸 수 없는 문자와 호스트로 읽히지 않는 주소를 거절
		// 대소문자 비교가 ı(U+0131)·ſ(U+017F) 같은 ASCII 밖 글자를 ASCII 글자와 같게 보므로, 호스트가 ASCII 이름으로 읽혀야 설정한 호스트
		private static boolean hasHost(String url) {
			try {
				return new URI(url).getHost() != null;
			} catch (URISyntaxException exception) {
				return false;
			}
		}
	}
}
