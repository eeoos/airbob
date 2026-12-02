package kr.kro.airbob.test.api;

import java.util.ArrayList;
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

	public static Set<String> readIncludedOperations(String adoc) {
		Set<String> operations = new LinkedHashSet<>();
		Matcher matcher = OPERATION_INCLUDE.matcher(adoc);
		while (matcher.find()) {
			operations.add(matcher.group(1));
		}
		return operations;
	}

	private static void report(List<String> problems, String kind, Set<String> ids, Predicate<String> wrong) {
		new TreeSet<>(ids).stream().filter(wrong).forEach(id -> problems.add(kind + ": " + id));
	}
}
