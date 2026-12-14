package kr.kro.airbob.core.api.input;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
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
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.support.MultipartResolutionDelegate;
import org.springframework.web.multipart.support.StandardMultipartHttpServletRequest;
import org.springframework.web.util.WebUtils;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.validation.RequestValueFormat;

/**
 * 핸들러 하나가 받는 경로 변수·쿼리 매개변수·헤더·본문 종류의 규칙과 원문 검사
 * 규칙은 핸들러 메서드 선언(@PathVariable, @RequestParam, @CursorParam, @RequestHeader, @RequestBody, 파일 인자)의 이름·형·필수 여부와 @PathFormat·@QueryRange에서 읽음
 * 경로는 Spring이 ; 매개변수를 잘라 내기 전의 원래 URI 조각으로, 쿼리는 쿼리 문자열만으로 판정(폼 본문 제외)
 * 본문 종류는 JSON 본문(@RequestBody), multipart 파일, 본문 없음 중 하나
 * 한 단계의 위반은 모아서 형식 오류(C004)가 있으면 그 항목 모두, 없으면 규칙 위반(C001) 항목 모두를 field 오름차순으로 담음
 * 이름마다 항목 하나
 */
final class HandlerInputs {

	private static final ParameterNameDiscoverer PARAMETER_NAMES = new DefaultParameterNameDiscoverer();
	private static final Pattern VARIABLE_SEGMENT = Pattern.compile("\\{([A-Za-z][A-Za-z0-9]*)}");
	// 커서 size의 하한, AbstractCursorParamArgumentResolver의 범위 검사와 같은 값
	private static final int MIN_PAGE_SIZE = 1;
	// 이름만 등록하고 값은 보지 않는 쿼리(커서 cursor, 빈 값·중복·형식은 커서를 다시 만들 때)
	private static final ValueRule NAME_ONLY = new ValueRule(value -> true, name -> null, value -> true, name -> null);
	// Content-Type 매개변수 조각, 앞뒤 공백(SP·HTAB)만 있는 빈 조각과 charset=UTF-8 조각
	private static final Pattern EMPTY_PARAMETER = Pattern.compile("[ \t]*");
	private static final Pattern UTF8_CHARSET_PARAMETER = Pattern.compile("[ \t]*charset=(?:UTF-8|\"UTF-8\")[ \t]*",
		Pattern.CASE_INSENSITIVE);
	// @RequestHeader로 받을 수 있는 유일한 헤더, 다른 헤더를 받는 핸들러는 앱 시작 때 실패(규칙 없는 헤더 방지)
	private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

	// 경로 패턴의 조각마다 경로 변수 이름, 고정 조각은 null
	private final List<String> segmentVariables;
	private final Map<String, ValueRule> pathRules;
	private final Map<String, ValueRule> queryRules;
	// 기본값 없는 필수 쿼리 이름
	private final Set<String> requiredQueries;
	// 검색(@ModelAttribute·Pageable)의 쿼리 규칙은 검색 쿼리 작업에서 다시 정해 아직 보지 않음
	private final boolean queryChecked;
	private final List<HeaderRule> headerRules;
	private final boolean jsonBody;
	// 파일 인자의 파트 이름, 비어 있으면 multipart를 받지 않는 핸들러
	private final Set<String> partNames;
	private final Set<String> requiredParts;

	private HandlerInputs(List<String> segmentVariables, Map<String, ValueRule> pathRules,
		Map<String, ValueRule> queryRules, Set<String> requiredQueries, boolean queryChecked,
		List<HeaderRule> headerRules, boolean jsonBody, Set<String> partNames, Set<String> requiredParts) {
		this.segmentVariables = segmentVariables;
		this.pathRules = pathRules;
		this.queryRules = queryRules;
		this.requiredQueries = requiredQueries;
		this.queryChecked = queryChecked;
		this.headerRules = headerRules;
		this.jsonBody = jsonBody;
		this.partNames = partNames;
		this.requiredParts = requiredParts;
	}

	/**
	 * 핸들러 매개변수에서 읽은 규칙
	 * 경로 변수·쿼리 매개변수·헤더의 형이나 헤더 이름을 해석할 수 없으면 앱 시작 때 실패(새 입력이 검사에서 빠지는 것 방지)
	 * 새 종류의 입력 매개변수는 문서 입력 검사(ApiDocumentationCoverageTest)가 먼저 실패시킴
	 */
	static HandlerInputs of(String pattern, HandlerMethod handler) {
		List<String> segmentVariables = parseSegments(pattern);
		Map<String, ValueRule> pathRules = new HashMap<>();
		Map<String, ValueRule> queryRules = new HashMap<>();
		Set<String> requiredQueries = new HashSet<>();
		boolean queryChecked = true;
		List<HeaderRule> headerRules = new ArrayList<>();
		boolean jsonBody = false;
		Set<String> partNames = new HashSet<>();
		Set<String> requiredParts = new HashSet<>();
		for (MethodParameter parameter : handler.getMethodParameters()) {
			parameter.initParameterNameDiscovery(PARAMETER_NAMES);
			PathVariable path = parameter.getParameterAnnotation(PathVariable.class);
			RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
			CursorParam cursor = parameter.getParameterAnnotation(CursorParam.class);
			RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
			if (path != null) {
				String name = resolveName(path.name(), path.value(), parameter);
				if (!segmentVariables.contains(name)) {
					throw new IllegalStateException("Path variable " + name + " is not in " + pattern);
				}
				pathRules.put(name, toPathRule(parameter));
			} else if (parameter.hasParameterAnnotation(RequestBody.class)) {
				jsonBody = true;
			} else if (header != null) {
				headerRules.add(toHeaderRule(resolveName(header.name(), header.value(), parameter), header.required(),
					parameter));
			} else if (MultipartResolutionDelegate.isMultipartArgument(parameter)) {
				String name = resolvePartName(parameter);
				partNames.add(name);
				if (isRequiredPart(parameter)) {
					requiredParts.add(name);
				}
			} else if (query != null) {
				String name = resolveName(query.name(), query.value(), parameter);
				queryRules.put(name, toQueryRule(parameter));
				if (query.required() && ValueConstants.DEFAULT_NONE.equals(query.defaultValue())) {
					requiredQueries.add(name);
				}
			} else if (cursor != null) {
				queryRules.put(cursor.sizeParam(), createIntegerRule(
					name -> ErrorField.ofNotIntegerBetween(name, MIN_PAGE_SIZE, cursor.maxSize()), MIN_PAGE_SIZE,
					cursor.maxSize()));
				queryRules.put(cursor.cursorParam(), NAME_ONLY);
			} else if (parameter.hasParameterAnnotation(ModelAttribute.class)
				|| parameter.getParameterType() == Pageable.class) {
				queryChecked = false;
			}
		}
		return new HandlerInputs(segmentVariables, Map.copyOf(pathRules), Map.copyOf(queryRules),
			Set.copyOf(requiredQueries), queryChecked, List.copyOf(headerRules), jsonBody, Set.copyOf(partNames),
			Set.copyOf(requiredParts));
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
				violations.add(new Violation(ErrorType.INVALID_TYPE_VALUE, ErrorField.ofPathParameter(variable)));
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
	 * 등록되지 않은 이름·필수 쿼리 누락·0 이하 ID·범위 밖 정수(커서 size, @QueryRange)는 400(C001)
	 * 값 하나를 받는 이름의 중복·빈 값·형식 오류는 400(C004)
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
				violations.add(new Violation(ErrorType.INVALID_INPUT_VALUE, ErrorField.ofUnknownParameter(name)));
			} else if (rule != NAME_ONLY && values.size() > 1) {
				violations.add(new Violation(ErrorType.INVALID_TYPE_VALUE, ErrorField.ofRepeatedParameter(name)));
			} else {
				rule.check(name, values.getFirst()).ifPresent(violations::add);
			}
		});
		requiredQueries.stream()
			.filter(name -> !parameters.containsKey(name))
			.forEach(name -> violations.add(new Violation(ErrorType.INVALID_INPUT_VALUE, ErrorField.ofMissing(name))));
		throwFirstStage(violations);
	}

	/**
	 * 헤더 검사
	 * 빠짐·두 번 이상·형식 위반 모두 400(C001)이고 field는 헤더 이름, 사유에 보낸 값을 담지 않음
	 * 본문 미디어 타입·크기·해석보다 먼저
	 */
	void checkHeaders(HttpServletRequest request) {
		List<Violation> violations = new ArrayList<>();
		for (HeaderRule rule : headerRules) {
			rule.check(Collections.list(request.getHeaders(rule.name())))
				.ifPresent(field -> violations.add(new Violation(ErrorType.INVALID_INPUT_VALUE, field)));
		}
		throwFirstStage(violations);
	}

	/**
	 * 본문을 받는 핸들러의 Content-Type 검사(415)
	 * JSON 본문은 Content-Type 헤더 한 줄의 application/json에 매개변수가 없거나 charset=UTF-8 하나만, 파일은 multipart/form-data만
	 * 헤더가 두 줄이면 웹 서버와 Spring이 첫 줄만 보므로 JSON 본문은 줄 수까지 판정
	 * 매핑의 consumes와 메시지 변환기 대신 여기서 판정해 경로·쿼리·헤더 오류를 415보다 먼저 응답하고 본문을 읽지 않음
	 * UTF-8이 아닌 charset을 거절해 선언한 charset으로 본문을 다시 읽어 글자가 바뀌는 일 방지
	 */
	void checkContentType(HttpServletRequest request) throws HttpMediaTypeNotSupportedException {
		if (jsonBody) {
			MediaType contentType = parseContentType(request, MediaType.APPLICATION_JSON);
			if (!MediaType.APPLICATION_JSON.equalsTypeAndSubtype(contentType)
				|| !hasOnlyUtf8Charset(request.getContentType())
				|| Collections.list(request.getHeaders(HttpHeaders.CONTENT_TYPE)).size() > 1) {
				throw new HttpMediaTypeNotSupportedException(contentType, List.of(MediaType.APPLICATION_JSON),
					HttpMethod.valueOf(request.getMethod()));
			}
		} else if (!partNames.isEmpty()) {
			MediaType contentType = parseContentType(request, MediaType.MULTIPART_FORM_DATA);
			if (!MediaType.MULTIPART_FORM_DATA.includes(contentType)) {
				throw new HttpMediaTypeNotSupportedException(contentType, List.of(MediaType.MULTIPART_FORM_DATA),
					HttpMethod.valueOf(request.getMethod()));
			}
		}
	}

	/**
	 * 본문 없는 핸들러의 본문 검사
	 * 1바이트 이상이면 Content-Type과 무관하게 처리하지 않고 data 없는 400(C001)
	 * Content-Length: 0과 길이 헤더 없음은 본문 없음, 길이를 모르는 chunked는 1바이트를 읽어 판정
	 * 본문이 없으면 입력 스트림을 연 채로 두어 Tomcat이 매개변수를 읽을 때 본문(multipart·폼)을 해석하지 않게 함
	 * 그래서 0바이트 본문은 Content-Type(boundary 없는 multipart 포함)과 무관하게 쿼리만으로 처리
	 */
	void checkBodyless(HttpServletRequest request) throws IOException {
		if (jsonBody || !partNames.isEmpty()) {
			return;
		}
		long length = request.getContentLengthLong();
		InputStream body = request.getInputStream();
		if (length > 0 || (length < 0 && body.read() != -1)) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
		}
	}

	/**
	 * 파일을 받는 핸들러의 파트 검사
	 * multipart를 여기서 처음 읽어 크기 초과(413)·깨진 multipart(400)를 405·경로·쿼리·헤더·415 뒤에 판정
	 * 등록되지 않은 이름의 파트, 파일 이름 없는 텍스트 값의 파일 파트, 빠진 필수 파일 파트는 400(C001), 이름마다 항목 하나
	 * 파트 이름은 원래 Content-Disposition의 name(웹 서버가 앞뒤 공백을 지우기 전, 보낸 이름 그대로)
	 * 파일 파트 판정은 Spring의 multipart 해석과 같은 기준(Content-Disposition의 filename)
	 */
	void checkParts(HttpServletRequest request) throws IOException, ServletException {
		if (partNames.isEmpty()) {
			return;
		}
		MultipartHttpServletRequest multipartRequest = WebUtils.getNativeRequest(request,
			MultipartHttpServletRequest.class);
		if (multipartRequest == null) {
			multipartRequest = new StandardMultipartHttpServletRequest(request);
		}
		List<ReceivedPart> parts = readParts(multipartRequest);
		Map<String, ErrorField> violations = new TreeMap<>();
		for (ReceivedPart part : parts) {
			if (!partNames.contains(part.name())) {
				violations.putIfAbsent(part.name(), ErrorField.ofUnknownPart(part.name()));
			} else if (!part.file()) {
				violations.putIfAbsent(part.name(), ErrorField.ofNotFile(part.name()));
			}
		}
		Set<String> fileNames = parts.stream()
			.filter(ReceivedPart::file)
			.map(ReceivedPart::name)
			.collect(Collectors.toSet());
		for (String name : requiredParts) {
			if (!fileNames.contains(name)) {
				violations.putIfAbsent(name, ErrorField.ofMissing(name));
			}
		}
		if (!violations.isEmpty()) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE, List.copyOf(violations.values()));
		}
	}

	/**
	 * 받은 파트마다 보낸 이름과 파일 여부
	 * 실제 요청의 Content-Disposition은 multipart 해석(StandardMultipartHttpServletRequest)이 이미 읽어 형식 오류가 없음
	 * name*(RFC 2231) 매개변수가 있는 파트는 name과의 순서·name 유무와 관계없이 이름을 하나로 정할 수 없는 깨진 multipart로 data 없는 400(C001)
	 * 웹 서버는 같은 이름 매개변수 중 뒤의 값을 쓰고 RFC 2231 관례는 name* 우선이라 보낸 쪽이 뜻한 이름을 정할 수 없음
	 * 보낸 이름은 Content-Disposition의 name, 웹 서버(Tomcat)의 파트 이름은 RFC 2047 인코딩을 풀고 앞뒤 공백(String.trim)을 지운 값
	 * 둘이 앞뒤 공백 말고도 다르면 같은 깨진 multipart, 관문이 본 파일을 MVC가 다른 이름으로 찾아 서비스에서 빠지는 일 방지
	 * 앞뒤 공백만 다르면 보낸 이름 그대로 판정(등록된 이름에는 공백이 없어 등록되지 않은 파트)
	 * 파트 목록에 없는 파일(MockMvc가 파일로만 넣은 MockMultipartFile)은 파일 목록의 이름, 실제 요청의 파일 목록은 파트에서 만든 것이라 모두 파트로 판정
	 */
	private static List<ReceivedPart> readParts(MultipartHttpServletRequest request)
		throws IOException, ServletException {
		List<ReceivedPart> parts = new ArrayList<>();
		Set<String> namesOfParts = new HashSet<>();
		for (Part part : request.getParts()) {
			String header = part.getHeader(HttpHeaders.CONTENT_DISPOSITION);
			ContentDisposition disposition = ContentDisposition.parse(header);
			String name = disposition.getName();
			if (name == null || hasExtendedName(header) || !name.trim().equals(part.getName())) {
				throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
			}
			parts.add(new ReceivedPart(name, disposition.getFilename() != null));
			namesOfParts.add(part.getName());
		}
		for (String name : request.getMultiFileMap().keySet()) {
			if (!namesOfParts.contains(name)) {
				parts.add(new ReceivedPart(name, true));
			}
		}
		return parts;
	}

	/**
	 * Content-Disposition에 이름이 name*(대소문자 무관)인 매개변수가 있는지 판정
	 * 웹 서버의 매개변수 해석(Tomcat ParameterParser)과 같게 나눔
	 * 매개변수 이름은 = 또는 ;까지(앞뒤 공백 Character.isWhitespace 제거), 값은 따옴표 밖의 ;까지(역슬래시 뒤의 따옴표는 따옴표를 열고 닫지 않음)
	 * Tomcat ParameterParser는 name*를 name으로 합친 결과만 돌려주어 직접 나눔
	 */
	private static boolean hasExtendedName(String contentDisposition) {
		int position = 0;
		while (position < contentDisposition.length()) {
			int nameStart = position;
			while (position < contentDisposition.length() && contentDisposition.charAt(position) != '='
				&& contentDisposition.charAt(position) != ';') {
				position++;
			}
			if (contentDisposition.substring(nameStart, position).strip().toLowerCase(Locale.ENGLISH).equals("name*")) {
				return true;
			}
			boolean quoted = false;
			boolean escaped = false;
			while (position < contentDisposition.length() && (quoted || contentDisposition.charAt(position) != ';')) {
				char character = contentDisposition.charAt(position);
				if (!escaped && character == '"') {
					quoted = !quoted;
				}
				escaped = !escaped && character == '\\';
				position++;
			}
			position++;
		}
		return false;
	}

	private static MediaType parseContentType(HttpServletRequest request, MediaType supported)
		throws HttpMediaTypeNotSupportedException {
		if (request.getContentType() == null) {
			throw new HttpMediaTypeNotSupportedException("Content-Type is missing", List.of(supported));
		}
		try {
			return MediaType.parseMediaType(request.getContentType());
		} catch (InvalidMediaTypeException exception) {
			throw new HttpMediaTypeNotSupportedException(exception.getMessage(), List.of(supported));
		}
	}

	/**
	 * 원래 Content-Type 문자열의 매개변수가 없거나 charset=UTF-8 하나뿐인지 판정
	 * ;로 나눈 조각마다 앞뒤 공백(SP·HTAB)을 빼고 charset=UTF-8만 받음(이름·값 대소문자 무관, 값의 따옴표 허용)
	 * 빈 조각(application/json;)은 매개변수가 아님
	 * 다른 매개변수, 두 번 온 charset(값이 같아도), 값 없는 charset, = 주변 공백, 닫히지 않은 따옴표는 거절
	 * 받는 값이 하나라 따옴표 안의 ;를 따로 다루지 않고 나뉜 조각째 거절
	 * MediaType은 같은 이름의 매개변수를 합치고 = 없는 매개변수를 버려 원래 문자열로 판정
	 */
	private static boolean hasOnlyUtf8Charset(String contentType) {
		String[] pieces = contentType.split(";", -1);
		int charsets = 0;
		for (int index = 1; index < pieces.length; index++) {
			if (EMPTY_PARAMETER.matcher(pieces[index]).matches()) {
				continue;
			}
			if (!UTF8_CHARSET_PARAMETER.matcher(pieces[index]).matches() || ++charsets > 1) {
				return false;
			}
		}
		return true;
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

	private static HeaderRule toHeaderRule(String name, boolean required, MethodParameter parameter) {
		if (!IDEMPOTENCY_KEY.equalsIgnoreCase(name) || parameter.getParameterType() != String.class) {
			throw new IllegalStateException("Unsupported request header " + name + " of "
				+ parameter.getParameterName() + ", add its rule to HandlerInputs");
		}
		return new HeaderRule(IDEMPOTENCY_KEY, required, RequestValueFormat::isIdempotencyKey,
			ErrorField::ofNotIdempotencyKey);
	}

	// @RequestParam·@RequestPart의 required, 주석 없는 파일 인자는 Optional이 아니면 필수(Spring의 파일 인자 판정과 같음)
	private static boolean isRequiredPart(MethodParameter parameter) {
		RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
		if (query != null) {
			return query.required();
		}
		RequestPart part = parameter.getParameterAnnotation(RequestPart.class);
		return part == null ? !parameter.isOptional() : part.required();
	}

	private static String resolvePartName(MethodParameter parameter) {
		RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
		if (query != null) {
			return resolveName(query.name(), query.value(), parameter);
		}
		RequestPart part = parameter.getParameterAnnotation(RequestPart.class);
		return part == null ? parameter.getParameterName() : resolveName(part.name(), part.value(), parameter);
	}

	private static ValueRule toPathRule(MethodParameter parameter) {
		Class<?> type = parameter.getParameterType();
		if (type == Long.class || type == long.class) {
			return createIdentifierRule();
		}
		if (type == UUID.class) {
			return createFormatRule(RequestValueFormat::isUuid, name -> ErrorField.ofTypeMismatch(name, UUID.class));
		}
		PathFormat format = parameter.getParameterAnnotation(PathFormat.class);
		if (type == String.class && format != null) {
			return switch (format.value()) {
				case COMMON_CODE_IDENTIFIER ->
					createFormatRule(RequestValueFormat::isCommonCodeIdentifier, ErrorField::ofNotCommonCodeIdentifier);
				case PAYMENT_KEY -> createFormatRule(RequestValueFormat::isPaymentKey, ErrorField::ofNotPaymentKey);
			};
		}
		throw new IllegalStateException("Unsupported path variable type " + type.getSimpleName() + " of "
			+ parameter.getParameterName() + ", declare Long, UUID, or String with @PathFormat");
	}

	private static ValueRule toQueryRule(MethodParameter parameter) {
		Class<?> type = parameter.getParameterType();
		if (type == Long.class || type == long.class) {
			return createIdentifierRule();
		}
		if (type == Integer.class || type == int.class) {
			QueryRange range = parameter.getParameterAnnotation(QueryRange.class);
			return range == null
				? createFormatRule(value -> RequestValueFormat.parseInt(value).isPresent(),
					name -> ErrorField.ofTypeMismatch(name, Integer.class))
				: createIntegerRule(name -> ErrorField.ofTypeMismatch(name, Integer.class), range.min(), range.max());
		}
		if (type.isEnum()) {
			Set<String> names = Arrays.stream(type.getEnumConstants())
				.map(constant -> ((Enum<?>)constant).name())
				.collect(Collectors.toUnmodifiableSet());
			return createFormatRule(names::contains, name -> ErrorField.ofTypeMismatch(name, type));
		}
		throw new IllegalStateException("Unsupported query parameter type " + type.getSimpleName() + " of "
			+ parameter.getParameterName());
	}

	// 형식만 보는 규칙
	private static ValueRule createFormatRule(Predicate<String> format, Function<String, ErrorField> formatError) {
		return new ValueRule(format, formatError, value -> true, name -> null);
	}

	// 경로·쿼리의 Long은 ID: 64비트 10진 정수, 0 이하는 규칙 위반
	private static ValueRule createIdentifierRule() {
		return new ValueRule(value -> RequestValueFormat.parseLong(value).isPresent(),
			name -> ErrorField.ofTypeMismatch(name, Long.class),
			value -> RequestValueFormat.parseLong(value).getAsLong() > 0, ErrorField::ofNotPositive);
	}

	// 32비트 10진 정수, min~max 밖은 규칙 위반
	private static ValueRule createIntegerRule(Function<String, ErrorField> formatError, int min, int max) {
		return new ValueRule(value -> RequestValueFormat.parseInt(value).isPresent(), formatError, value -> {
			int number = RequestValueFormat.parseInt(value).getAsInt();
			return number >= min && number <= max;
		}, name -> ErrorField.ofOutOfRange(name, min, max));
	}

	private static String resolveName(String name, String value, MethodParameter parameter) {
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
	 * format을 어기면 그 형으로 읽지 못한 것(C004), 읽은 값이 constraint를 어기면 규칙 위반(C001)
	 * constraint는 0 이하 ID와 범위 밖 정수
	 */
	private record ValueRule(Predicate<String> format, Function<String, ErrorField> formatError,
		Predicate<String> constraint, Function<String, ErrorField> constraintError) {

		Optional<Violation> check(String name, String value) {
			if (value == null || !format.test(value)) {
				return Optional.of(new Violation(ErrorType.INVALID_TYPE_VALUE, formatError.apply(name)));
			}
			if (!constraint.test(value)) {
				return Optional.of(new Violation(ErrorType.INVALID_INPUT_VALUE, constraintError.apply(name)));
			}
			return Optional.empty();
		}
	}

	/**
	 * 헤더 하나의 규칙
	 * 빠지면 필수일 때만, 두 번 이상이면 값과 무관하게, 값 하나면 형식으로 판정
	 */
	private record HeaderRule(String name, boolean required, Predicate<String> format,
		Function<String, ErrorField> formatError) {

		Optional<ErrorField> check(List<String> values) {
			if (values.isEmpty()) {
				return required ? Optional.of(ErrorField.ofMissing(name)) : Optional.empty();
			}
			if (values.size() > 1) {
				return Optional.of(ErrorField.ofRepeatedParameter(name));
			}
			return format.test(values.getFirst()) ? Optional.empty() : Optional.of(formatError.apply(name));
		}
	}

	// 받은 파트 하나의 보낸 이름과 파일 여부
	private record ReceivedPart(String name, boolean file) {
	}

	// 형식 오류(C004)나 규칙 위반(C001) 하나
	private record Violation(ErrorType errorType, ErrorField field) {

		boolean isUnreadable() {
			return errorType == ErrorType.INVALID_TYPE_VALUE;
		}
	}
}
