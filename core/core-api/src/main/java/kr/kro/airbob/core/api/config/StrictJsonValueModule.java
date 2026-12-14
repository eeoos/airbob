package kr.kro.airbob.core.api.config;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.module.SimpleDeserializers;
import tools.jackson.databind.module.SimpleModule;

/**
 * JSON 요청 본문의 시각·날짜·시간·UUID·enum 해석기
 * Jackson 기본 해석기가 함께 받는 다른 표기(epoch 숫자, 배열, 시각이 붙은 날짜, 앞뒤 공백 enum, 24자 Base64 UUID 등)는 거절
 * 받는 표기는 JSON 문자열 하나
 * Instant: YYYY-MM-DDTHH:mm:ss, 소수 초 1~9자리 선택, Z 또는 ±HH:MM(T·Z는 대문자)
 * LocalDate: YYYY-MM-DD의 실제 달력 날짜
 * LocalTime: HH:mm 또는 HH:mm:ss
 * UUID: 8-4-4-4-12 16진수, 대소문자 무관
 * enum: 선언한 상수 이름과 글자 그대로 같은 값
 * 거절은 형 불일치 예외(MismatchedInputException)라 응답은 400(C004)과 그 필드
 */
public class StrictJsonValueModule extends SimpleModule {

	private static final Pattern INSTANT = Pattern.compile(
		"\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?(Z|[+-]\\d{2}:\\d{2})");
	private static final Pattern LOCAL_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
	private static final Pattern LOCAL_TIME = Pattern.compile("\\d{2}:\\d{2}(:\\d{2})?");
	private static final Pattern CANONICAL_UUID = Pattern.compile(
		"\\p{XDigit}{8}-\\p{XDigit}{4}-\\p{XDigit}{4}-\\p{XDigit}{4}-\\p{XDigit}{12}");

	public StrictJsonValueModule() {
		super("airbob-strict-json-value");
		setDeserializers(new StrictValueDeserializers());
	}

	private static final class StrictValueDeserializers extends SimpleDeserializers {

		private StrictValueDeserializers() {
			addDeserializer(Instant.class, new FormattedTextDeserializer<>(Instant.class, INSTANT,
				text -> OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant()));
			addDeserializer(LocalDate.class, new FormattedTextDeserializer<>(LocalDate.class, LOCAL_DATE,
				text -> LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE)));
			addDeserializer(LocalTime.class, new FormattedTextDeserializer<>(LocalTime.class, LOCAL_TIME,
				text -> LocalTime.parse(text, DateTimeFormatter.ISO_LOCAL_TIME)));
			addDeserializer(UUID.class, new FormattedTextDeserializer<>(UUID.class, CANONICAL_UUID, UUID::fromString));
		}

		// 모든 enum에 이름 그대로만 받는 해석기
		@Override
		public ValueDeserializer<?> findEnumDeserializer(JavaType type, DeserializationConfig config,
			BeanDescription.Supplier beanDescRef) {
			return new EnumNameDeserializer(type.getRawClass());
		}
	}

	/**
	 * 정규식에 맞는 JSON 문자열만 해석
	 * 정규식은 표기를, 해석 함수는 실제 값(없는 날짜, 25시 등)을 판정
	 */
	private static final class FormattedTextDeserializer<T> extends StdScalarDeserializer<T> {

		private final Pattern format;
		private final Function<String, T> parse;

		private FormattedTextDeserializer(Class<T> type, Pattern format, Function<String, T> parse) {
			super(type);
			this.format = format;
			this.parse = parse;
		}

		@Override
		@SuppressWarnings("unchecked")
		public T deserialize(JsonParser parser, DeserializationContext context) {
			if (!parser.hasToken(JsonToken.VALUE_STRING)) {
				return (T)context.handleUnexpectedToken(handledType(), parser);
			}
			String text = parser.getString();
			if (format.matcher(text).matches()) {
				try {
					return parse.apply(text);
				} catch (DateTimeException | IllegalArgumentException exception) {
					// 표기는 맞지만 없는 값, 아래에서 거절
				}
			}
			return (T)context.handleWeirdStringValue(handledType(), text, "not in the accepted format");
		}
	}

	/**
	 * 선언한 상수 이름과 글자 그대로 같은 JSON 문자열만 해석
	 * 숫자(선언 순서), 소문자, 앞뒤 공백은 거절
	 */
	private static final class EnumNameDeserializer extends StdScalarDeserializer<Object> {

		private final Map<String, Object> constants;

		private EnumNameDeserializer(Class<?> type) {
			super(type);
			this.constants = Arrays.stream(type.getEnumConstants())
				.collect(Collectors.toUnmodifiableMap(constant -> ((Enum<?>)constant).name(), constant -> constant));
		}

		@Override
		public Object deserialize(JsonParser parser, DeserializationContext context) {
			if (!parser.hasToken(JsonToken.VALUE_STRING)) {
				return context.handleUnexpectedToken(handledType(), parser);
			}
			String text = parser.getString();
			Object constant = constants.get(text);
			return constant != null ? constant
				: context.handleWeirdStringValue(handledType(), text, "not one of the declared names");
		}
	}
}
