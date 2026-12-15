package kr.kro.airbob.core.api.config;

import java.beans.PropertyEditorSupport;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;

/**
 * 경로·쿼리·헤더·검색 조건의 정수와 UUID를 읽는 편집기 등록(JSON 본문은 Jackson 담당)
 * 앞뒤 공백만 지우고 정수는 10진 표기(+·- 부호, 전각 숫자 포함), UUID는 8-4-4-4-12 표준 표기(대소문자 무관)만 받음
 * 다른 수나 다른 UUID로 읽히던 표기(사이 공백 1 2, 16진 0x10·#12, 짧은 UUID 1-1-1-1-1)는 형 오류 400(C004)
 * 지운 뒤 빈 값은 Spring 기본 편집기처럼 래퍼 형은 null(필수 값이면 누락), 원시 형은 형 오류
 * 같은 이름의 값이 여럿이면 Spring 기본 변환처럼 첫 값만 같은 규칙으로 읽음
 * 변환 서비스(addFormatters)에 변환기를 더하면 그 변환기가 실패해도 기본 편집기(CustomNumberEditor, UUIDEditor)가 다시 읽어 받아 주므로 편집기 자체를 교체
 */
@ControllerAdvice
public class RequestValueBindingAdvice {

	@InitBinder
	void registerStrictEditors(WebDataBinder binder) {
		binder.registerCustomEditor(Long.class, new StrictValueEditor(Long::parseLong, true));
		binder.registerCustomEditor(long.class, new StrictValueEditor(Long::parseLong, false));
		binder.registerCustomEditor(Integer.class, new StrictValueEditor(Integer::parseInt, true));
		binder.registerCustomEditor(int.class, new StrictValueEditor(Integer::parseInt, false));
		binder.registerCustomEditor(UUID.class,
			new StrictValueEditor(RequestValueBindingAdvice::parseCanonicalUuid, true));
	}

	// UUID.fromString은 짧은 묶음을 0으로 채우고 긴 첫 묶음의 앞자리를 버려 다른 UUID로 읽으므로 다시 쓴 표기와 비교
	private static UUID parseCanonicalUuid(String value) {
		UUID uuid = UUID.fromString(value);
		if (!uuid.toString().equalsIgnoreCase(value)) {
			throw new IllegalArgumentException("UUID must be in canonical 8-4-4-4-12 form");
		}
		return uuid;
	}

	// 앞뒤 공백(Character.isWhitespace)만 지우고 읽음, 실패는 IllegalArgumentException이라 Spring이 형 오류로 바꿈
	private static final class StrictValueEditor extends PropertyEditorSupport {

		private final Function<String, ?> parser;
		private final boolean allowEmpty;

		private StrictValueEditor(Function<String, ?> parser, boolean allowEmpty) {
			this.parser = parser;
			this.allowEmpty = allowEmpty;
		}

		@Override
		public void setAsText(String text) {
			String value = text == null ? "" : text.strip();
			if (value.isEmpty()) {
				if (!allowEmpty) {
					throw new IllegalArgumentException("Value is empty");
				}
				setValue(null);
				return;
			}
			setValue(parser.apply(value));
		}

		// 같은 이름의 값 여럿(String[])은 첫 값만 읽음, 그대로 두면 Spring이 쉼표로 이어(1,2) setAsText에 넘겨 정상 값도 형 오류
		// 첫 값이 형 오류면 Spring이 이 예외를 버리고 쉼표로 이은 값을 setAsText에 다시 넘기므로 형 오류(C004)는 그대로
		@Override
		public void setValue(Object value) {
			if (value instanceof String[] values) {
				setAsText(values.length == 0 ? null : values[0]);
				return;
			}
			super.setValue(value);
		}
	}
}
