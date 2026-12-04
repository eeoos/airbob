package kr.kro.airbob.test.api;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.web.method.HandlerMethod;

/**
 * 모든 API가 문서(adoc의 operation 스니펫 include)나 대기 목록 중 한쪽에만 있는지 검사
 */
public final class DocumentationCoverage {

	// include::{snippets}/<컨트롤러>/<메서드>/<스니펫>.adoc[] 꼴만 operation, common/… 같은 공통 스니펫은 제외
	private static final Pattern OPERATION_INCLUDE = Pattern.compile(
		"include::\\{snippets}/([^/\\[\\s]+/[^/\\[\\s]+)/([^/\\[\\s]+)\\.adoc\\[");
	// 성공 테스트(documentHandler)만 만드는 스니펫, 공통 오류·오류 표는 성공 문서 없이도 생겨 문서화 근거에서 제외
	private static final String SUCCESS_SNIPPET = "http-request";
	// 문서화한 operation이 함께 include해야 하는 공통 오류 표와 API별 오류 표
	private static final List<String> REQUIRED_SNIPPETS = List.of("common-errors", "error-codes");
	// ifdef::draft[] 같은 조건부 구문, 검사가 해석하지 않으므로 만나면 실패
	private static final Pattern CONDITIONAL = Pattern.compile("(ifdef|ifndef|ifeval|endif)::");
	// include::wishlist.adoc[]처럼 스니펫이 아닌 문서를 잇는 include
	private static final Pattern DOCUMENT_INCLUDE = Pattern.compile("include::(?!\\{snippets})([^\\[\\s]+\\.adoc)\\[");
	// include::{snippets}/common/error-code-catalog.adoc[]처럼 operation이 아닌 공통 스니펫, 문서화 판정에 쓰지 않음
	private static final Pattern COMMON_INCLUDE = Pattern
		.compile("include::\\{snippets}/[^/\\[\\s]+/[^/\\[\\s]+\\.adoc\\[]\\s*");

	private DocumentationCoverage() {}

	/**
	 * {@code included}는 operation별로 include한 스니펫 이름({@link #readIncludedSnippets})
	 * 성공 요청 스니펫을 include한 operation만 문서화로 인정, 문서화한 operation은 공통 오류·API별 오류 표 include도 필수
	 * 없는 API를 가리키는 include는 스니펫 종류와 관계없이 보고
	 */
	public static List<String> findProblems(Set<String> handlers, Map<String, Set<String>> included,
		Set<String> pending) {
		Set<String> documented = findDocumented(included);
		List<String> problems = new ArrayList<>();
		report(problems, "API without documentation or pending entry", handlers,
			id -> !documented.contains(id) && !pending.contains(id));
		report(problems, "Documentation of a missing API", included.keySet(), id -> !handlers.contains(id));
		report(problems, "Pending entry of a missing API", pending, id -> !handlers.contains(id));
		report(problems, "Documented API still pending", pending, documented::contains);
		for (String snippet : REQUIRED_SNIPPETS) {
			report(problems, "Documented API without " + snippet + " include", documented,
				id -> !included.get(id).contains(snippet));
		}
		return problems;
	}

	private static Set<String> findDocumented(Map<String, Set<String>> included) {
		return included.entrySet().stream()
			.filter(entry -> entry.getValue().contains(SUCCESS_SNIPPET))
			.map(Map.Entry::getKey)
			.collect(Collectors.toCollection(TreeSet::new));
	}

	/**
	 * operation별로 include한 스니펫 이름, asciidoctor가 실제로 처리하는 문서만 기준
	 * 문서화 인정(성공 요청 스니펫)과 오류 표 include 판정은 {@link #findProblems}
	 * index.adoc에서 시작해 include한 문서를 따라가고, 주석 처리한 줄은 제외
	 * asciidoctor처럼 줄 맨 앞의 include와 주석만 인정, 조건부 구문(ifdef 등)은 해석하지 않고 실패
	 * 스니펫·문서 include는 옵션 없는 []만 인정, lines 등 옵션은 일부만 실을 수 있어 실패
	 * 같은 operation 스니펫을 두 번 include하면 다른 API 절에 실렸을 수 있어 실패
	 * include는 스니펫·공통 스니펫·하위 문서 세 형태만 인정, 그 밖의 include 줄과 같은 문서의 재포함(순환 포함)은 실패
	 * 스니펫은 include로만 싣고, REST Docs의 operation 매크로는 줄 어디에 있든(표 셀, 소스 예제 포함) 세지 않고 실패
	 */
	public static Map<String, Set<String>> readIncludedSnippets(Path index) throws IOException {
		Map<String, Set<String>> snippets = new TreeMap<>();
		readDocument(index.toAbsolutePath().normalize(), snippets, new HashSet<>());
		return snippets;
	}

	private static void readDocument(Path document, Map<String, Set<String>> snippets, Set<Path> visited)
		throws IOException {
		if (!visited.add(document)) {
			throw new IllegalStateException(
				"A document is included more than once or in a cycle, so its snippets would be counted once: "
					+ document);
		}
		boolean inBlockComment = false;
		for (String line : Files.readAllLines(document)) {
			if (line.matches("/{4,}\\s*")) {
				inBlockComment = !inBlockComment;
				continue;
			}
			if (inBlockComment || line.startsWith("//")) {
				continue;
			}
			if (line.contains("operation::")) {
				throw new IllegalStateException(
					"The operation:: macro is not counted by the coverage check; include each "
						+ "snippet with include::{snippets}/<operation>/<snippet>.adoc[] instead: " + line + " in "
						+ document);
			}
			if (CONDITIONAL.matcher(line).lookingAt()) {
				throw new IllegalStateException(
					"Conditional directives are not supported by the coverage check: " + line + " in " + document);
			}
			Matcher operation = OPERATION_INCLUDE.matcher(line);
			Matcher include = DOCUMENT_INCLUDE.matcher(line);
			if (operation.lookingAt()) {
				requireWholeInclude(line, operation.end(), document);
				if (!snippets.computeIfAbsent(operation.group(1), id -> new TreeSet<>()).add(operation.group(2))) {
					throw new IllegalStateException("An operation snippet is included more than once, so it may appear "
						+ "in another API's section: " + line + " in " + document);
				}
			} else if (include.lookingAt()) {
				requireWholeInclude(line, include.end(), document);
				readDocument(document.resolveSibling(include.group(1)).normalize(), snippets, visited);
			} else if (line.startsWith("include::") && !COMMON_INCLUDE.matcher(line).matches()) {
				throw new IllegalStateException("Unsupported include form for the coverage check; use "
					+ "{snippets}/<controller>/<method>/<snippet>.adoc[], {snippets}/<group>/<snippet>.adoc[] or "
					+ "<document>.adoc[]: " + line + " in " + document);
			}
		}
	}

	/**
	 * {@code end}는 include 대상 뒤 여는 괄호 다음 위치, 옵션 없이 닫히지 않으면 실패
	 */
	private static void requireWholeInclude(String line, int end, Path document) {
		if (!line.substring(end).stripTrailing().equals("]")) {
			throw new IllegalStateException("Include attributes can publish only part of the included file and are not "
				+ "supported by the coverage check; include the whole file with []: " + line + " in " + document);
		}
	}

	/**
	 * 서로 다른 핸들러(오버로드 등)가 같은 스니펫 id를 만드는 경우
	 * 하나만 문서화해도 누락 검사가 통과하므로 문제로 보고, 핸들러는 {@link Method} 자체로 구분
	 */
	public static List<String> findSharedSnippetIds(Collection<HandlerMethod> handlers) {
		Map<String, Set<Method>> methodsById = new TreeMap<>();
		handlers.forEach(handler -> methodsById
			.computeIfAbsent(RestDocsUtils.toSnippetId(handler), id -> new HashSet<>())
			.add(handler.getMethod()));
		List<String> problems = new ArrayList<>();
		methodsById.forEach((id, methods) -> {
			if (methods.size() > 1) {
				problems.add("Snippet id shared by different handlers: " + id + " " + methods);
			}
		});
		return problems;
	}

	private static void report(List<String> problems, String kind, Set<String> ids, Predicate<String> wrong) {
		new TreeSet<>(ids).stream().filter(wrong).forEach(id -> problems.add(kind + ": " + id));
	}
}
