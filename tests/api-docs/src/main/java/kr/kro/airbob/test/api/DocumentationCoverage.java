package kr.kro.airbob.test.api;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
	// ifdef::draft[] 같은 조건부 구문, 검사가 해석하지 않으므로 만나면 실패
	private static final Pattern CONDITIONAL = Pattern.compile("(ifdef|ifndef|ifeval|endif)::");
	// include::wishlist.adoc[]처럼 스니펫이 아닌 문서를 잇는 include
	private static final Pattern DOCUMENT_INCLUDE = Pattern.compile("include::(?!\\{snippets})([^\\[\\s]+\\.adoc)\\[");

	private DocumentationCoverage() {}

	public static List<String> findProblems(Set<String> handlers, Set<String> included, Set<String> pending) {
		List<String> problems = new ArrayList<>();
		report(problems, "API without documentation or pending entry", handlers,
			id -> !included.contains(id) && !pending.contains(id));
		report(problems, "Documentation of a missing API", included, id -> !handlers.contains(id));
		report(problems, "Pending entry of a missing API", pending, id -> !handlers.contains(id));
		report(problems, "Documented API still pending", pending, included::contains);
		return problems;
	}

	/**
	 * asciidoctor가 실제로 처리하는 문서만 기준
	 * operation은 성공 요청 스니펫(http-request.adoc)을 include해야 문서화로 인정
	 * index.adoc에서 시작해 include한 문서를 따라가고, 주석 처리한 줄은 제외
	 * asciidoctor처럼 줄 맨 앞의 include와 주석만 인정, 조건부 구문(ifdef 등)은 해석하지 않고 실패
	 * 스니펫은 include로만 싣고, REST Docs의 operation 매크로는 줄 어디에 있든(표 셀, 소스 예제 포함) 세지 않고 실패
	 */
	public static Set<String> readIncludedOperations(Path index) throws IOException {
		Set<String> operations = new LinkedHashSet<>();
		readDocument(index.toAbsolutePath().normalize(), operations, new HashSet<>());
		return operations;
	}

	private static void readDocument(Path document, Set<String> operations, Set<Path> visited) throws IOException {
		if (!visited.add(document)) {
			return;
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
				if (operation.group(2).equals(SUCCESS_SNIPPET)) {
					operations.add(operation.group(1));
				}
			} else if (include.lookingAt()) {
				readDocument(document.resolveSibling(include.group(1)).normalize(), operations, visited);
			}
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
