package kr.kro.airbob.test.api;

import java.beans.PropertyDescriptor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.BeanUtils;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.support.MultipartResolutionDelegate;

/**
 * 핸들러가 읽는 요청 입력과 operation 스니펫에 문서화한 입력의 이름 비교
 * REST Docs는 테스트 요청에 실린 입력만 검사하므로, 테스트가 보내지 않는 선택 입력의 누락 확인용
 * 입력은 스니펫 이름별 입력 이름 집합, 요청 본문은 {@link #REQUEST_FIELDS}의 빈 집합(스니펫 유무만 비교)
 */
public final class RequestInputCoverage {

	public static final String PATH_PARAMETERS = "path-parameters";
	public static final String QUERY_PARAMETERS = "query-parameters";
	public static final String REQUEST_HEADERS = "request-headers";
	public static final String REQUEST_COOKIES = "request-cookies";
	public static final String REQUEST_PARTS = "request-parts";
	public static final String REQUEST_FIELDS = "request-fields";

	private static final Set<String> INPUT_SNIPPETS = Set.of(PATH_PARAMETERS, QUERY_PARAMETERS, REQUEST_HEADERS,
		REQUEST_COOKIES, REQUEST_PARTS, REQUEST_FIELDS);
	// 세션 쿠키는 인터셉터(관리자 가드 등)도 읽어, 핸들러가 읽지 않는 문서 쿠키는 문제에서 제외
	private static final Set<String> READ_OUTSIDE_HANDLER = Set.of(REQUEST_COOKIES);
	// 스니펫 템플릿이 이름 칸을 한 줄로 쓰는 형식(|`+이름+`)
	private static final Pattern NAME_CELL = Pattern.compile("\\|`\\+(.+)\\+`");
	private static final ParameterNameDiscoverer PARAMETER_NAMES = new DefaultParameterNameDiscoverer();

	private RequestInputCoverage() {}

	/**
	 * 핸들러 매개변수가 읽는 요청 입력
	 * 표준 어노테이션(@PathVariable, @RequestParam, @RequestHeader, @CookieValue, @RequestBody, @ModelAttribute)은 직접 해석
	 * 그 밖의 매개변수는 {@code others}로 해석, 입력이 없는 매개변수는 빈 맵, 해석할 수 없으면 빈 Optional
	 * 해석할 수 없는 매개변수가 있으면 실패(새 종류의 입력이 검사에서 빠지는 것 방지)
	 */
	public static Map<String, Set<String>> readHandlerInputs(HandlerMethod handler,
		Function<MethodParameter, Optional<Map<String, Set<String>>>> others) {
		Map<String, Set<String>> inputs = new TreeMap<>();
		for (MethodParameter parameter : handler.getMethodParameters()) {
			parameter.initParameterNameDiscovery(PARAMETER_NAMES);
			Map<String, Set<String>> read = readAnnotatedInputs(parameter)
				.or(() -> others.apply(parameter))
				.orElseThrow(() -> new IllegalStateException("Cannot tell the request input of parameter "
					+ parameter.getParameterName() + " in " + handler));
			read.forEach((snippet, names) -> inputs.computeIfAbsent(snippet, key -> new TreeSet<>()).addAll(names));
		}
		return inputs;
	}

	private static Optional<Map<String, Set<String>>> readAnnotatedInputs(MethodParameter parameter) {
		PathVariable path = parameter.getParameterAnnotation(PathVariable.class);
		if (path != null) {
			return Optional.of(Map.of(PATH_PARAMETERS, Set.of(nameOf(path.name(), parameter))));
		}
		RequestParam request = parameter.getParameterAnnotation(RequestParam.class);
		if (request != null) {
			String snippet = MultipartResolutionDelegate.isMultipartArgument(parameter) ? REQUEST_PARTS
				: QUERY_PARAMETERS;
			return Optional.of(Map.of(snippet, Set.of(nameOf(request.name(), parameter))));
		}
		RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
		if (header != null) {
			return Optional.of(Map.of(REQUEST_HEADERS, Set.of(nameOf(header.name(), parameter))));
		}
		CookieValue cookie = parameter.getParameterAnnotation(CookieValue.class);
		if (cookie != null) {
			return Optional.of(Map.of(REQUEST_COOKIES, Set.of(nameOf(cookie.name(), parameter))));
		}
		if (parameter.hasParameterAnnotation(RequestBody.class)) {
			return Optional.of(Map.of(REQUEST_FIELDS, Set.of()));
		}
		if (parameter.hasParameterAnnotation(ModelAttribute.class)) {
			return Optional.of(Map.of(QUERY_PARAMETERS, findWritableProperties(parameter.getParameterType())));
		}
		return Optional.empty();
	}

	private static String nameOf(String declared, MethodParameter parameter) {
		return declared.isEmpty() ? parameter.getParameterName() : declared;
	}

	private static Set<String> findWritableProperties(Class<?> type) {
		return Arrays.stream(BeanUtils.getPropertyDescriptors(type))
			.filter(property -> property.getWriteMethod() != null)
			.map(PropertyDescriptor::getName)
			.collect(Collectors.toSet());
	}

	/**
	 * operation 스니펫 디렉터리에서 요청 입력 표(경로·쿼리·헤더·쿠키·파트)의 이름 칸
	 * request-fields는 유무만 기록(빈 집합)
	 */
	public static Map<String, Set<String>> readDocumentedInputs(Path operation) throws IOException {
		Map<String, Set<String>> inputs = new TreeMap<>();
		try (Stream<Path> files = Files.list(operation)) {
			for (Path file : files.toList()) {
				String snippet = file.getFileName().toString().replaceFirst("\\.adoc$", "");
				if (INPUT_SNIPPETS.contains(snippet)) {
					inputs.put(snippet, snippet.equals(REQUEST_FIELDS) ? Set.of() : readNames(file));
				}
			}
		}
		return inputs;
	}

	private static Set<String> readNames(Path snippet) throws IOException {
		Set<String> names = new TreeSet<>();
		for (String line : Files.readAllLines(snippet)) {
			Matcher name = NAME_CELL.matcher(line);
			if (name.matches()) {
				names.add(name.group(1));
			}
		}
		return names;
	}

	/**
	 * 문서에 없는 핸들러 입력과 핸들러가 읽지 않는 문서 입력
	 * 요청 본문처럼 이름이 없는 입력은 스니펫 유무로 비교
	 */
	public static List<String> findProblems(String operation, Map<String, Set<String>> read,
		Map<String, Set<String>> documented) {
		List<String> problems = new ArrayList<>();
		Set<String> snippets = new TreeSet<>(read.keySet());
		snippets.addAll(documented.keySet());
		for (String snippet : snippets) {
			if (read.containsKey(snippet)) {
				report(problems, "Undocumented request input", operation + " " + snippet, read.get(snippet),
					documented.get(snippet));
			}
			if (documented.containsKey(snippet) && !READ_OUTSIDE_HANDLER.contains(snippet)) {
				report(problems, "Documented request input the handler does not read", operation + " " + snippet,
					documented.get(snippet), read.get(snippet));
			}
		}
		return problems;
	}

	/**
	 * {@code expected} 중 {@code actual}에 없는 이름, 이름 없는 입력은 {@code actual} 스니펫이 없을 때 보고
	 */
	private static void report(List<String> problems, String kind, String target, Set<String> expected,
		Set<String> actual) {
		if (expected.isEmpty() && actual == null) {
			problems.add(kind + ": " + target);
			return;
		}
		Set<String> missing = new TreeSet<>(expected);
		if (actual != null) {
			missing.removeAll(actual);
		}
		missing.forEach(name -> problems.add(kind + ": " + target + " " + name));
	}
}
