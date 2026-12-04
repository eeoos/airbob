package kr.kro.airbob.test.api;

import java.beans.PropertyDescriptor;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
import java.util.stream.IntStream;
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
import org.springframework.web.bind.support.BindParamNameResolver;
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
	// 스니펫 템플릿이 각 행을 빈 줄 다음의 이름 칸(|`+이름+`)으로 시작하는 형식
	// 같은 서식의 설명 칸은 빈 줄 다음이 아니라 제외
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
			return Optional.of(Map.of(QUERY_PARAMETERS, findModelAttributeNames(parameter.getParameterType())));
		}
		return Optional.empty();
	}

	private static String nameOf(String declared, MethodParameter parameter) {
		return declared.isEmpty() ? parameter.getParameterName() : declared;
	}

	/**
	 * {@code @ModelAttribute} 객체가 쿼리에서 바인딩하는 이름
	 * 바인딩 생성자 매개변수(레코드 포함, {@code @BindParam} 별칭 반영)와 setter 속성
	 */
	public static Set<String> findModelAttributeNames(Class<?> type) {
		Constructor<?> constructor = BeanUtils.getResolvableConstructor(type);
		String[] parameterNames = BeanUtils.getParameterNames(constructor);
		BindParamNameResolver aliases = new BindParamNameResolver();
		Stream<String> constructorNames = IntStream.range(0, parameterNames.length)
			.mapToObj(index -> {
				String alias = aliases.resolveName(
					MethodParameter.forFieldAwareConstructor(constructor, index, parameterNames[index]));
				return alias == null ? parameterNames[index] : alias;
			});
		Stream<String> setterNames = Stream.of(BeanUtils.getPropertyDescriptors(type))
			.filter(property -> property.getWriteMethod() != null)
			.map(PropertyDescriptor::getName);
		return Stream.concat(constructorNames, setterNames).collect(Collectors.toCollection(TreeSet::new));
	}

	/**
	 * operation 스니펫 디렉터리의 요청 입력 표(경로·쿼리·헤더·쿠키·파트)에서 각 행의 이름 칸
	 * request-fields는 유무만 기록(빈 집합)
	 * 표가 문서에 실렸는지는 {@link #findUnincludedInputs}
	 */
	public static Map<String, Set<String>> readDocumentedInputs(Path operation) throws IOException {
		Map<String, Set<String>> inputs = new TreeMap<>();
		for (String snippet : listInputSnippets(operation)) {
			inputs.put(snippet,
				snippet.equals(REQUEST_FIELDS) ? Set.of() : readNames(operation.resolve(snippet + ".adoc")));
		}
		return inputs;
	}

	private static List<String> listInputSnippets(Path operation) throws IOException {
		try (Stream<Path> files = Files.list(operation)) {
			return files.map(file -> file.getFileName().toString().replaceFirst("\\.adoc$", ""))
				.filter(INPUT_SNIPPETS::contains)
				.sorted()
				.toList();
		}
	}

	private static Set<String> readNames(Path snippet) throws IOException {
		List<String> lines = Files.readAllLines(snippet);
		Set<String> names = new TreeSet<>();
		for (int index = 1; index < lines.size(); index++) {
			Matcher name = NAME_CELL.matcher(lines.get(index));
			if (lines.get(index - 1).isEmpty() && name.matches()) {
				names.add(name.group(1));
			}
		}
		return names;
	}

	/**
	 * 문서 테스트가 만들었지만 AsciiDoc이 include하지 않은 요청 입력 표
	 * 핸들러 밖에서 읽는 입력(세션 쿠키 등)은 핸들러 입력 비교로 누락을 알 수 없어 따로 확인
	 */
	public static List<String> findUnincludedInputs(String operation, Path directory, Set<String> included)
		throws IOException {
		return listInputSnippets(directory).stream()
			.filter(snippet -> !included.contains(snippet))
			.map(snippet -> "Request input snippet not included in the documentation: " + operation + " " + snippet)
			.toList();
	}

	/**
	 * 문서에 없는 핸들러 입력과 핸들러가 읽지 않는 문서 입력
	 * 핸들러 밖(필터 등)에서 읽는 입력은 {@code readOutsideHandler}로 받아 문서에만 있어도 허용
	 * 요청 본문처럼 이름이 없는 입력은 스니펫 유무로 비교
	 */
	public static List<String> findProblems(String operation, Map<String, Set<String>> read,
		Map<String, Set<String>> documented, Map<String, Set<String>> readOutsideHandler) {
		List<String> problems = new ArrayList<>();
		Set<String> snippets = new TreeSet<>(read.keySet());
		snippets.addAll(documented.keySet());
		for (String snippet : snippets) {
			if (read.containsKey(snippet)) {
				report(problems, "Undocumented request input", operation + " " + snippet, read.get(snippet),
					documented.get(snippet));
			}
			if (documented.containsKey(snippet)) {
				report(problems, "Documented request input the handler does not read", operation + " " + snippet,
					documented.get(snippet), union(read.get(snippet), readOutsideHandler.get(snippet)));
			}
		}
		return problems;
	}

	private static Set<String> union(Set<String> first, Set<String> second) {
		if (first == null || second == null) {
			return first == null ? second : first;
		}
		Set<String> union = new TreeSet<>(first);
		union.addAll(second);
		return union;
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
