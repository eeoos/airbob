package kr.kro.airbob.test.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 모든 API가 문서(adoc의 operation 스니펫 include)나 대기 목록 중 한쪽에만 있는지 검사
 */
public final class DocumentationCoverage {

	// include::{snippets}/<컨트롤러>/<메서드>/<스니펫>.adoc[] 꼴만 operation, common/… 같은 공통 스니펫은 제외
	private static final Pattern OPERATION_INCLUDE = Pattern.compile(
		"include::\\{snippets}/([^/\\[\\s]+/[^/\\[\\s]+)/[^/\\[\\s]+\\.adoc\\[");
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
	 * index.adoc에서 시작해 include한 문서를 따라가고, 주석 처리한 줄은 제외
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
			String trimmed = line.strip();
			if (trimmed.matches("/{4,}")) {
				inBlockComment = !inBlockComment;
				continue;
			}
			if (inBlockComment || trimmed.startsWith("//")) {
				continue;
			}
			Matcher operation = OPERATION_INCLUDE.matcher(trimmed);
			Matcher include = DOCUMENT_INCLUDE.matcher(trimmed);
			if (operation.lookingAt()) {
				operations.add(operation.group(1));
			} else if (include.lookingAt()) {
				readDocument(document.resolveSibling(include.group(1)).normalize(), operations, visited);
			}
		}
	}

	private static void report(List<String> problems, String kind, Set<String> ids, Predicate<String> wrong) {
		new TreeSet<>(ids).stream().filter(wrong).forEach(id -> problems.add(kind + ": " + id));
	}
}
