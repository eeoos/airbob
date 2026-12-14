package kr.kro.airbob.core.api.input;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpMethod;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.support.MultipartResolutionDelegate;

import jakarta.servlet.http.HttpServletRequest;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.validation.RequestValueFormat;

/**
 * 핸들러 하나가 받는 경로 변수·쿼리 매개변수의 규칙과 원문 검사
 * 규칙은 핸들러 메서드 선언(@PathVariable, @RequestParam, @CursorParam)의 이름과 형에서 읽음
 * 경로는 Spring이 ; 매개변수를 잘라 내기 전의 원래 URI 조각으로, 쿼리는 쿼리 문자열만으로 판정(폼 본문 제외)
 * 한 단계의 위반은 모아서 형식 오류(C004)가 있으면 그 항목 모두, 없으면 규칙 위반(C001) 항목 모두를 field 오름차순으로
 * 이름마다 항목 하나
 */
final class HandlerInputs {

	private static final ParameterNameDiscoverer PARAMETER_NAMES = new DefaultParameterNameDiscoverer();
	private static final Pattern VARIABLE_SEGMENT = Pattern.compile("\\{([A-Za-z][A-Za-z0-9]*)}");
	// 커서 size의 하한, AbstractCursorParamArgumentResolver의 범위 검사와 같은 값
	private static final int MIN_PAGE_SIZE = 1;
	// 이름만 등록하고 값은 보지 않는 쿼리(커서 cursor, 빈 값·중복·형식은 커서를 다시 만들 때)
	private static final ValueRule NAME_ONLY = new ValueRule(value -> true, name -> null, false);

	// 경로 패턴의 조각마다 경로 변수 이름, 고정 조각은 null
	private final List<String> segmentVariables;
	private final Map<String, ValueRule> pathRules;
	private final Map<String, ValueRule> queryRules;
	// 검색(@ModelAttribute·Pageable)의 쿼리 규칙은 검색 쿼리 작업에서 다시 정해 아직 보지 않음
	private final boolean queryChecked;
	private final boolean multipart;

	private HandlerInputs(List<String> segmentVariables, Map<String, ValueRule> pathRules,
		Map<String, ValueRule> queryRules, boolean queryChecked, boolean multipart) {
		this.segmentVariables = segmentVariables;
		this.pathRules = pathRules;
		this.queryRules = queryRules;
		this.queryChecked = queryChecked;
		this.multipart = multipart;
	}

	/**
	 * 핸들러 매개변수에서 읽은 규칙
	 * 경로 변수·쿼리 매개변수의 형을 해석할 수 없으면 앱 시작 때 실패(새 형의 입력이 검사에서 빠지는 것 방지)
	 * 새 종류의 입력 매개변수는 문서 입력 검사(ApiDocumentationCoverageTest)가 먼저 실패시킴
	 */
	static HandlerInputs of(String pattern, HandlerMethod handler) {
		List<String> segmentVariables = parseSegments(pattern);
		Map<String, ValueRule> pathRules = new HashMap<>();
		Map<String, ValueRule> queryRules = new HashMap<>();
		boolean queryChecked = true;
		boolean multipart = false;
		for (MethodParameter parameter : handler.getMethodParameters()) {
			parameter.initParameterNameDiscovery(PARAMETER_NAMES);
			PathVariable path = parameter.getParameterAnnotation(PathVariable.class);
			RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
			CursorParam cursor = parameter.getParameterAnnotation(CursorParam.class);
			if (path != null) {
				String name = nameOf(path.name(), path.value(), parameter);
				if (!segmentVariables.contains(name)) {
					throw new IllegalStateException("Path variable " + name + " is not in " + pattern);
				}
				pathRules.put(name, pathRuleOf(parameter));
			} else if (MultipartResolutionDelegate.isMultipartArgument(parameter)) {
				multipart = true;
			} else if (query != null) {
				queryRules.put(nameOf(query.name(), query.value(), parameter), queryRuleOf(parameter));
			} else if (cursor != null) {
				queryRules.put(cursor.sizeParam(), integerRule(
					name -> ErrorField.ofNotIntegerBetween(name, MIN_PAGE_SIZE, cursor.maxSize())));
				queryRules.put(cursor.cursorParam(), NAME_ONLY);
			} else if (parameter.hasParameterAnnotation(ModelAttribute.class)
				|| parameter.getParameterType() == Pageable.class) {
				queryChecked = false;
			}
		}
		return new HandlerInputs(segmentVariables, Map.copyOf(pathRules), Map.copyOf(queryRules), queryChecked,
			multipart);
	}

	/**
	 * 경로 변수 원문 검사
	 * ; 매개변수는 변수 조각이면 그 이름, 고정 조각이면 어느 매개변수인지 알 수 없어 null인 data로 400(C004)
	 */
	void checkPath(HttpServletRequest request) {
		List<String> rawSegments = readRawSegments(request);
		if (rawSegments.size() != segmentVariables.size()) {
			// 매핑된 경로라 조각 수는 늘 같음, 다르면 원문을 읽지 못한 것으로 처리
			throw new CoreException(ErrorType.INVALID_TYPE_VALUE);
		}
		List<Violation> violations = new ArrayList<>();
		boolean literalParameter = false;
		for (int index = 0; index < rawSegments.size(); index++) {
			String raw = rawSegments.get(index);
			String variable = segmentVariables.get(index);
			ValueRule rule = variable == null ? null : pathRules.get(variable);
			if (rule == null) {
				literalParameter |= raw.indexOf(';') >= 0;
			} else if (raw.indexOf(';') >= 0) {
				violations.add(Violation.unreadable(ErrorField.ofPathParameter(variable)));
			} else {
				rule.check(variable, decodePathSegment(raw)).ifPresent(violations::add);
			}
		}
		if (literalParameter && violations.stream().noneMatch(Violation::isUnreadable)) {
			throw new CoreException(ErrorType.INVALID_TYPE_VALUE);
		}
		throwFirstStage(violations);
	}

	/**
	 * 쿼리 문자열 검사
	 * 등록되지 않은 이름은 400(C001), 값 하나를 받는 이름의 중복·빈 값·형식 오류는 400(C004)
	 * 퍼센트 인코딩을 풀지 못하면 어느 매개변수인지 알 수 없어 null인 data로 400(C004)
	 */
	void checkQuery(HttpServletRequest request) {
		if (!queryChecked) {
			return;
		}
		Map<String, List<String>> parameters;
		try {
			parameters = PercentDecoding.decodeQuery(request.getQueryString());
		} catch (IllegalArgumentException exception) {
			throw new CoreException(ErrorType.INVALID_TYPE_VALUE);
		}
		List<Violation> violations = new ArrayList<>();
		parameters.forEach((name, values) -> {
			ValueRule rule = queryRules.get(name);
			if (rule == null) {
				violations.add(Violation.invalid(ErrorField.ofUnknownParameter(name)));
			} else if (rule != NAME_ONLY && values.size() > 1) {
				violations.add(Violation.unreadable(ErrorField.ofRepeatedParameter(name)));
			} else {
				rule.check(name, values.getFirst()).ifPresent(violations::add);
			}
		});
		throwFirstStage(violations);
	}

	/**
	 * 파일을 받는 핸들러의 Content-Type 검사
	 * 매핑의 consumes 대신 여기서 판정해 경로·쿼리 형식 오류가 415보다 먼저
	 */
	void checkMultipartContentType(HttpServletRequest request) throws HttpMediaTypeNotSupportedException {
		if (!multipart) {
			return;
		}
		MediaType contentType;
		try {
			contentType = request.getContentType() == null ? MediaType.APPLICATION_OCTET_STREAM
				: MediaType.parseMediaType(request.getContentType());
		} catch (InvalidMediaTypeException exception) {
			throw new HttpMediaTypeNotSupportedException(exception.getMessage(),
				List.of(MediaType.MULTIPART_FORM_DATA));
		}
		if (!MediaType.MULTIPART_FORM_DATA.includes(contentType)) {
			throw new HttpMediaTypeNotSupportedException(contentType, List.of(MediaType.MULTIPART_FORM_DATA),
				HttpMethod.valueOf(request.getMethod()));
		}
	}

	private static List<String> parseSegments(String pattern) {
		return Arrays.stream(pattern.split("/"))
			.filter(segment -> !segment.isEmpty())
			.map(segment -> {
				Matcher variable = VARIABLE_SEGMENT.matcher(segment);
				if (variable.matches()) {
					return variable.group(1);
				}
				if (segment.contains("{") || segment.contains("*") || segment.contains("?")) {
					throw new IllegalStateException("Unsupported path pattern segment " + segment + " in " + pattern);
				}
				return (String)null;
			})
			.collect(Collectors.toCollection(ArrayList::new));
	}

	private static ValueRule pathRuleOf(MethodParameter parameter) {
		Class<?> type = parameter.getParameterType();
		if (type == Long.class || type == long.class) {
			return identifierRule();
		}
		if (type == UUID.class) {
			return new ValueRule(RequestValueFormat::isUuid, name -> ErrorField.ofTypeMismatch(name, UUID.class),
				false);
		}
		PathFormat format = parameter.getParameterAnnotation(PathFormat.class);
		if (type == String.class && format != null) {
			return switch (format.value()) {
				case COMMON_CODE_IDENTIFIER ->
					new ValueRule(RequestValueFormat::isCommonCodeIdentifier, ErrorField::ofNotCommonCodeIdentifier,
						false);
				case PAYMENT_KEY -> new ValueRule(RequestValueFormat::isPaymentKey, ErrorField::ofNotPaymentKey, false);
			};
		}
		throw new IllegalStateException("Unsupported path variable type " + type.getSimpleName() + " of "
			+ parameter.getParameterName() + ", declare Long, UUID, or String with @PathFormat");
	}

	private static ValueRule queryRuleOf(MethodParameter parameter) {
		Class<?> type = parameter.getParameterType();
		if (type == Long.class || type == long.class) {
			return identifierRule();
		}
		if (type == Integer.class || type == int.class) {
			return integerRule(name -> ErrorField.ofTypeMismatch(name, Integer.class));
		}
		if (type.isEnum()) {
			Set<String> names = Arrays.stream(type.getEnumConstants())
				.map(constant -> ((Enum<?>)constant).name())
				.collect(Collectors.toUnmodifiableSet());
			return new ValueRule(names::contains, name -> ErrorField.ofTypeMismatch(name, type), false);
		}
		throw new IllegalStateException("Unsupported query parameter type " + type.getSimpleName() + " of "
			+ parameter.getParameterName());
	}

	// 경로·쿼리의 Long은 ID: 64비트 10진 정수, 0 이하는 규칙 위반
	private static ValueRule identifierRule() {
		return new ValueRule(value -> RequestValueFormat.parseLong(value).isPresent(),
			name -> ErrorField.ofTypeMismatch(name, Long.class), true);
	}

	private static ValueRule integerRule(Function<String, ErrorField> formatError) {
		return new ValueRule(value -> RequestValueFormat.parseInt(value).isPresent(), formatError, false);
	}

	private static String nameOf(String name, String value, MethodParameter parameter) {
		if (!name.isEmpty()) {
			return name;
		}
		return value.isEmpty() ? parameter.getParameterName() : value;
	}

	// 문맥 경로를 뺀 원래 URI의 경로 조각(퍼센트 인코딩과 ; 매개변수 그대로)
	private static List<String> readRawSegments(HttpServletRequest request) {
		return RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication()
			.elements().stream()
			.filter(PathContainer.PathSegment.class::isInstance)
			.map(PathContainer.Element::value)
			.toList();
	}

	// 퍼센트 인코딩을 풀지 못한 조각은 규칙의 형식 오류로 이어지도록 빈 값 대신 null
	private static String decodePathSegment(String raw) {
		try {
			return PercentDecoding.decodePathSegment(raw);
		} catch (IllegalArgumentException exception) {
			return null;
		}
	}

	private static void throwFirstStage(List<Violation> violations) {
		ErrorType errorType = violations.stream().anyMatch(Violation::isUnreadable) ? ErrorType.INVALID_TYPE_VALUE
			: ErrorType.INVALID_INPUT_VALUE;
		List<ErrorField> fields = violations.stream()
			.filter(violation -> violation.errorType() == errorType)
			.map(Violation::field)
			.sorted(Comparator.comparing(ErrorField::field))
			.toList();
		if (!fields.isEmpty()) {
			throw new CoreException(errorType, fields);
		}
	}

	/**
	 * 값 하나의 규칙
	 * format을 어기면 그 형으로 읽지 못한 것(C004), identifier면 0 이하가 규칙 위반(C001)
	 */
	private record ValueRule(Predicate<String> format, Function<String, ErrorField> formatError, boolean identifier) {

		Optional<Violation> check(String name, String value) {
			if (value == null || !format.test(value)) {
				return Optional.of(Violation.unreadable(formatError.apply(name)));
			}
			if (identifier && RequestValueFormat.parseLong(value).getAsLong() <= 0) {
				return Optional.of(Violation.invalid(ErrorField.ofNotPositive(name)));
			}
			return Optional.empty();
		}
	}

	private record Violation(ErrorType errorType, ErrorField field) {

		static Violation unreadable(ErrorField field) {
			return new Violation(ErrorType.INVALID_TYPE_VALUE, field);
		}

		static Violation invalid(ErrorField field) {
			return new Violation(ErrorType.INVALID_INPUT_VALUE, field);
		}

		boolean isUnreadable() {
			return errorType == ErrorType.INVALID_TYPE_VALUE;
		}
	}
}
