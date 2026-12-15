package kr.kro.airbob.core.support.error;

import java.lang.annotation.Annotation;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import org.hibernate.validator.constraints.URL;
import org.springframework.beans.TypeMismatchException;
import org.springframework.util.ClassUtils;
import org.springframework.validation.FieldError;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import jakarta.validation.metadata.ConstraintDescriptor;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.PropertyNamingStrategy;

/**
 * 응답 error.data 목록의 필드 오류 한 칸
 * 사유는 이 클래스가 제약 종류마다 정한 한국어 고정 문구, 허용 범위는 제약 속성 값
 * 요청 언어·서버 로케일과 무관하고 자바 이름·제약 이름·거절 값을 담지 않음
 * 규칙을 문구로 만들 수 없는 Pattern·AssertTrue만 DTO에 적은 문구를 씀
 */
public record ErrorField(String field, String reason) {

	static final String MISSING_REASON = "필수 입력 항목입니다.";
	static final String BLANK_REASON = "공백일 수 없습니다.";
	static final String GENERIC_REASON = "유효하지 않은 값입니다.";
	static final String UNKNOWN_FIELD_REASON = "등록되지 않은 필드입니다.";

	// 앱 전체의 JSON 이름 규칙(spring.jackson.property-naming-strategy)과 같은 전략
	private static final PropertyNamingStrategy JSON_NAMING = PropertyNamingStrategies.SNAKE_CASE;

	// 같은 단계의 위반이 여럿일 때 고르는 순서
	// 명시한 경계(Min·Max·Size)를 0 기준 제약보다 먼저
	private static final List<Class<? extends Annotation>> CONSTRAINT_ORDER = List.of(NotNull.class,
		NotBlank.class, NotBlankWhenPresent.class, Min.class, Max.class, Size.class, Positive.class,
		PositiveOrZero.class, Email.class, URL.class, Pattern.class, AssertTrue.class);

	private static final Comparator<FieldError> FIRST_VIOLATION = Comparator
		.comparing(ErrorField::resolveStage)
		.thenComparingInt(ErrorField::resolveConstraintOrder)
		.thenComparing(error -> resolveReason(error));

	/**
	 * JSON 본문(@RequestBody) 검증 오류 목록
	 * field는 자바 속성 경로를 조각마다 JSON 이름으로 바꾼 값(addressInfo.postalCode → address_info.postal_code)
	 * 필드마다 첫 위반 하나, field 오름차순
	 */
	public static List<ErrorField> fromJsonBody(List<FieldError> errors) {
		return collectFirstViolations(errors, ErrorField::toJsonPath);
	}

	/**
	 * 쿼리 바인딩(@ModelAttribute) 오류 목록
	 * field는 바인딩한 이름 그대로, 필드마다 첫 위반 하나, field 오름차순
	 */
	public static List<ErrorField> fromParameters(List<FieldError> errors) {
		return collectFirstViolations(errors, UnaryOperator.identity());
	}

	/** 빠진 필수 쿼리·헤더·파트·쿠키·필드 */
	public static ErrorField ofMissing(String field) {
		return new ErrorField(field, MISSING_REASON);
	}

	/** 그 형으로 읽지 못한 값, 사유는 기대한 형 */
	public static ErrorField ofTypeMismatch(String field, Class<?> requiredType) {
		return new ErrorField(field, describeType(requiredType));
	}

	/**
	 * JSON 본문 값을 그 필드의 형으로 읽지 못함
	 * 사유는 기대한 형과 표기, 정수는 자료형 범위까지
	 */
	public static ErrorField ofUnreadableBodyValue(String field, Class<?> requiredType) {
		return new ErrorField(field, describeBodyType(requiredType));
	}

	/** JSON 본문의 등록되지 않은 필드 */
	public static ErrorField ofUnknownField(String field) {
		return new ErrorField(field, UNKNOWN_FIELD_REASON);
	}

	/** 하한만 있는 정수 범위 위반 */
	public static ErrorField ofAtLeast(String field, long min) {
		return new ErrorField(field, describeAtLeast(min));
	}

	/** 정수 범위 위반 */
	public static ErrorField ofOutOfRange(String field, long min, long max) {
		return new ErrorField(field, min + " 이상 " + max + " 이하여야 합니다.");
	}

	/** 범위가 정해진 정수 자리에 정수가 아닌 값 */
	public static ErrorField ofNotIntegerBetween(String field, long min, long max) {
		return new ErrorField(field, describeIntegerBetween(min, max));
	}

	/**
	 * 제약 하나의 사유
	 * 문구를 정하지 않은 제약은 일반 문구
	 */
	static String resolveReason(ConstraintDescriptor<?> descriptor, Object invalidValue) {
		Class<? extends Annotation> type = descriptor.getAnnotation().annotationType();
		Map<String, Object> attributes = descriptor.getAttributes();
		if (type == NotNull.class) {
			return MISSING_REASON;
		}
		if (type == NotBlank.class) {
			return invalidValue == null ? MISSING_REASON : BLANK_REASON;
		}
		if (type == NotBlankWhenPresent.class) {
			return BLANK_REASON;
		}
		if (type == Size.class) {
			return describeSize((int)attributes.get("min"), (int)attributes.get("max"), resolveSizeUnit(invalidValue));
		}
		if (type == Min.class) {
			return describeAtLeast((long)attributes.get("value"));
		}
		if (type == Max.class) {
			return attributes.get("value") + " 이하여야 합니다.";
		}
		if (type == Positive.class) {
			return "0보다 커야 합니다.";
		}
		if (type == PositiveOrZero.class) {
			return describeAtLeast(0);
		}
		if (type == Email.class) {
			return "이메일 형식이 아닙니다.";
		}
		// 지금 쓰는 @URL은 모두 https 전용(protocol = "https")
		if (type == URL.class) {
			return "https URL이어야 합니다.";
		}
		if (type == Pattern.class || type == AssertTrue.class) {
			return resolveLiteralMessage(descriptor.getMessageTemplate());
		}
		return GENERIC_REASON;
	}

	private static List<ErrorField> collectFirstViolations(List<FieldError> errors, UnaryOperator<String> naming) {
		return errors.stream()
			.collect(Collectors.toMap(error -> naming.apply(error.getField()), error -> error,
				(first, second) -> FIRST_VIOLATION.compare(first, second) <= 0 ? first : second))
			.entrySet().stream()
			.sorted(Map.Entry.comparingByKey())
			.map(entry -> new ErrorField(entry.getKey(), resolveReason(entry.getValue())))
			.toList();
	}

	private static String resolveReason(FieldError error) {
		if (error.isBindingFailure()) {
			return error.contains(TypeMismatchException.class)
				? describeType(error.unwrap(TypeMismatchException.class).getRequiredType()) : GENERIC_REASON;
		}
		if (!error.contains(ConstraintViolation.class)) {
			return GENERIC_REASON;
		}
		ConstraintViolation<?> violation = error.unwrap(ConstraintViolation.class);
		return resolveReason(violation.getConstraintDescriptor(), violation.getInvalidValue());
	}

	// 한 필드의 위반을 고르는 단계: 누락 → 형 → 공백 → 길이·범위 → 형식 → 그 밖
	private static Stage resolveStage(FieldError error) {
		if (error.isBindingFailure()) {
			return Stage.TYPE;
		}
		if (!error.contains(ConstraintViolation.class)) {
			return Stage.OTHER;
		}
		ConstraintViolation<?> violation = error.unwrap(ConstraintViolation.class);
		Class<? extends Annotation> type = violation.getConstraintDescriptor().getAnnotation().annotationType();
		if (type == NotNull.class || (type == NotBlank.class && violation.getInvalidValue() == null)) {
			return Stage.MISSING;
		}
		if (type == NotBlank.class || type == NotBlankWhenPresent.class) {
			return Stage.BLANK;
		}
		if (type == Size.class || type == Min.class || type == Max.class || type == Positive.class
			|| type == PositiveOrZero.class) {
			return Stage.RANGE;
		}
		if (type == Email.class || type == URL.class || type == Pattern.class) {
			return Stage.FORMAT;
		}
		return Stage.OTHER;
	}

	private static int resolveConstraintOrder(FieldError error) {
		if (!error.contains(ConstraintViolation.class)) {
			return CONSTRAINT_ORDER.size();
		}
		int index = CONSTRAINT_ORDER.indexOf(
			error.unwrap(ConstraintViolation.class).getConstraintDescriptor().getAnnotation().annotationType());
		return index < 0 ? CONSTRAINT_ORDER.size() : index;
	}

	// 구조 테스트(RequestConstraintReasonTest)가 앱 매퍼의 JSON 이름과 대조
	static String toJsonPath(String propertyPath) {
		return Arrays.stream(propertyPath.split("\\."))
			.map(ErrorField::toJsonSegment)
			.collect(Collectors.joining("."));
	}

	// 목록 첨자([0])는 그대로 두고 이름만 변환
	// 이름 규칙 객체는 이름만 쓰므로 설정·멤버 인자 없이 호출
	private static String toJsonSegment(String segment) {
		int index = segment.indexOf('[');
		String name = index < 0 ? segment : segment.substring(0, index);
		String suffix = index < 0 ? "" : segment.substring(index);
		return JSON_NAMING.nameForField(null, null, name) + suffix;
	}

	private static String describeType(Class<?> requiredType) {
		if (requiredType == null) {
			return GENERIC_REASON;
		}
		Class<?> type = ClassUtils.resolvePrimitiveIfNecessary(requiredType);
		if (type == Integer.class || type == Long.class || type == Short.class || type == Byte.class
			|| type == BigInteger.class) {
			return "정수여야 합니다.";
		}
		if (type == Double.class || type == Float.class || type == BigDecimal.class) {
			return "숫자여야 합니다.";
		}
		if (type == LocalDate.class) {
			return "날짜(YYYY-MM-DD)여야 합니다.";
		}
		if (type == UUID.class) {
			return "UUID 형식이어야 합니다.";
		}
		if (type == Boolean.class) {
			return "true 또는 false여야 합니다.";
		}
		if (type.isEnum()) {
			return "다음 중 하나여야 합니다: " + Arrays.stream(type.getEnumConstants())
				.map(constant -> ((Enum<?>)constant).name())
				.collect(Collectors.joining(", "));
		}
		return GENERIC_REASON;
	}

	// 본문에만 오는 형(문자열, 시각, 시간, 목록, 중첩 객체)과 정수 자료형 범위, 그 밖은 경로·쿼리와 같은 문구
	private static String describeBodyType(Class<?> requiredType) {
		Class<?> type = requiredType == null ? null : ClassUtils.resolvePrimitiveIfNecessary(requiredType);
		if (type == Integer.class) {
			return describeIntegerBetween(Integer.MIN_VALUE, Integer.MAX_VALUE);
		}
		if (type == Long.class) {
			return describeIntegerBetween(Long.MIN_VALUE, Long.MAX_VALUE);
		}
		if (type == String.class) {
			return "문자열이어야 합니다.";
		}
		if (type == Instant.class) {
			return "오프셋이 있는 시각(YYYY-MM-DDTHH:mm:ss, 소수 초 선택, Z 또는 ±HH:MM)이어야 합니다.";
		}
		if (type == LocalTime.class) {
			return "시간(HH:mm 또는 HH:mm:ss)이어야 합니다.";
		}
		if (type != null && (type.isArray() || Collection.class.isAssignableFrom(type))) {
			return "배열이어야 합니다.";
		}
		if (type != null && type.isRecord()) {
			return "객체여야 합니다.";
		}
		return describeType(requiredType);
	}

	private static String describeIntegerBetween(long min, long max) {
		return min + " 이상 " + max + " 이하의 정수여야 합니다.";
	}

	private static String describeAtLeast(long min) {
		return min + " 이상이어야 합니다.";
	}

	private static String describeSize(int min, int max, String unit) {
		if (max == Integer.MAX_VALUE) {
			return min + unit + " 이상이어야 합니다.";
		}
		if (min <= 0) {
			return max + unit + " 이하여야 합니다.";
		}
		return min + unit + " 이상 " + max + unit + " 이하여야 합니다.";
	}

	// 문자열은 길이(자), 목록·배열은 크기(개)
	private static String resolveSizeUnit(Object value) {
		return value == null || value instanceof CharSequence ? "자" : "개";
	}

	// 값이나 속성을 끼워 넣는 문구({...}, ${...})는 쓰지 않음
	private static String resolveLiteralMessage(String template) {
		return template == null || template.isBlank() || template.contains("{") ? GENERIC_REASON : template;
	}

	private enum Stage {
		MISSING,
		TYPE,
		BLANK,
		RANGE,
		FORMAT,
		OTHER
	}
}
