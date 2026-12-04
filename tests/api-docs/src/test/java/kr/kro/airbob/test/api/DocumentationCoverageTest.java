package kr.kro.airbob.test.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.method.HandlerMethod;

class DocumentationCoverageTest {

	@TempDir
	Path docs;

	@Test
	@DisplayName("문서에도 대기 목록에도 없는 API를 문제로 보고한다")
	void reportsHandlerWithoutDocumentOrPending() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create", "wishlist/delete"),
			documented("wishlist/create"), Set.of()))
			.singleElement().asString().contains("wishlist/delete");
	}

	@Test
	@DisplayName("없는 API를 가리키는 문서를 문제로 보고한다")
	void reportsDocumentOfMissingHandler() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create"),
			documented("wishlist/create", "wishlist/rename"), Set.of()))
			.singleElement().asString().contains("wishlist/rename");
	}

	@Test
	@DisplayName("없는 API가 대기 목록에 있으면 문제로 보고한다")
	void reportsPendingOfMissingHandler() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create"),
			documented("wishlist/create"), Set.of("wishlist/rename")))
			.singleElement().asString().contains("wishlist/rename");
	}

	@Test
	@DisplayName("문서화했는데 대기 목록에 남은 API를 문제로 보고한다")
	void reportsDocumentedHandlerLeftInPending() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create"),
			documented("wishlist/create"), Set.of("wishlist/create")))
			.singleElement().asString().contains("wishlist/create");
	}

	@Test
	@DisplayName("모든 API가 문서나 대기 목록 한쪽에만 있으면 문제가 없다")
	void reportsNothingWhenEveryHandlerIsDocumentedOrPending() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create", "wishlist/delete"),
			documented("wishlist/create"), Set.of("wishlist/delete"))).isEmpty();
	}

	@Test
	@DisplayName("index.adoc과 거기서 include한 문서의 operation 스니펫 id만 뽑는다")
	void readsOperationsFromIndexAndIncludedDocuments() throws IOException {
		write("index.adoc", """
			include::{snippets}/common/error-code-catalog.adoc[]
			include::wishlist.adoc[]
			""");
		write("wishlist.adoc", """
			include::{snippets}/wishlist/create-wishlist/http-request.adoc[]
			include::{snippets}/wishlist/create-wishlist/error-codes.adoc[]
			""");

		assertThat(DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.containsExactly(entry("wishlist/create-wishlist", Set.of("error-codes", "http-request")));
	}

	@Test
	@DisplayName("성공 요청 스니펫(http-request) 없이 공통 오류나 오류 표만 include한 API는 문서화로 세지 않는다")
	void ignoresOperationsWithoutSuccessRequestSnippet() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create"),
			Map.of("wishlist/create", Set.of("common-errors", "error-codes")), Set.of()))
			.singleElement().asString().contains("without documentation").contains("wishlist/create");
	}

	@Test
	@DisplayName("성공 요청 스니펫이 아닌 include가 가리키는 없는 API도 문제로 보고한다")
	void reportsMissingHandlerOfAnySnippetInclude() {
		Map<String, Set<String>> included = new HashMap<>(documented("wishlist/create"));
		included.put("wishlist/rename", Set.of("error-codes"));

		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create"), included, Set.of()))
			.singleElement().asString().contains("wishlist/rename");
	}

	@Test
	@DisplayName("문서화한 API에 공통 오류나 API별 오류 표 include가 없으면 문제로 보고한다")
	void reportsDocumentedHandlerWithoutErrorTables() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create", "wishlist/delete"),
			Map.of("wishlist/create", Set.of("http-request", "error-codes"),
				"wishlist/delete", Set.of("http-request", "common-errors")),
			Set.of()))
			.containsExactlyInAnyOrder(
				"Documented API without common-errors include: wishlist/create",
				"Documented API without error-codes include: wishlist/delete");
	}

	@Test
	@DisplayName("include한 스니펫 이름을 operation마다 모은다")
	void collectsIncludedSnippetNamesPerOperation() throws IOException {
		write("index.adoc", """
			include::{snippets}/wishlist/create-wishlist/http-request.adoc[]
			include::{snippets}/wishlist/create-wishlist/common-errors.adoc[]
			include::{snippets}/wishlist/delete-wishlist/error-codes.adoc[]
			""");

		assertThat(DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.containsExactly(entry("wishlist/create-wishlist", Set.of("common-errors", "http-request")),
				entry("wishlist/delete-wishlist", Set.of("error-codes")));
	}

	@Test
	@DisplayName("index.adoc에 연결하지 않은 문서의 operation은 세지 않는다")
	void ignoresDocumentsNotIncludedFromIndex() throws IOException {
		write("index.adoc", "= Airbob API\n");
		write("wishlist.adoc", "include::{snippets}/wishlist/create-wishlist/http-request.adoc[]\n");

		assertThat(DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc"))).isEmpty();
	}

	@Test
	@DisplayName("주석 처리한 include는 세지 않는다")
	void ignoresCommentedIncludes() throws IOException {
		write("index.adoc", """
			// include::{snippets}/auth/login/http-request.adoc[]
			////
			include::{snippets}/auth/logout/http-request.adoc[]
			////
			""");

		assertThat(DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc"))).isEmpty();
	}

	@Test
	@DisplayName("블록 주석 안의 들여쓴 ////는 주석을 닫지 않는다")
	void keepsBlockCommentOpenAtIndentedDelimiter() throws IOException {
		write("index.adoc", """
			////
			  ////
			include::{snippets}/auth/me/http-request.adoc[]
			////
			""");

		assertThat(DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc"))).isEmpty();
	}

	@Test
	@DisplayName("줄 맨 앞이 아닌 include는 asciidoctor처럼 세지 않는다")
	void ignoresIndentedIncludes() throws IOException {
		write("index.adoc", "  include::{snippets}/auth/login/http-request.adoc[]\n");

		assertThat(DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc"))).isEmpty();
	}

	@Test
	@DisplayName("조건부 구문이 있으면 해석하지 않고 실패한다")
	void rejectsConditionalDirectives() throws IOException {
		write("index.adoc", """
			ifdef::draft[]
			include::{snippets}/auth/login/http-request.adoc[]
			endif::[]
			""");

		assertThatThrownBy(() -> DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("ifdef::draft[]");
	}

	@Test
	@DisplayName("operation 매크로를 쓰면 세지 않고 include를 쓰라며 실패한다")
	void rejectsOperationMacro() throws IOException {
		write("index.adoc", "operation::wishlist/create-wishlist[snippets='http-request,http-response']\n");

		assertThatThrownBy(() -> DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("operation::wishlist/create-wishlist");
	}

	@Test
	@DisplayName("operation 스니펫 include에 옵션(lines 등)이 있으면 일부만 실릴 수 있어 실패한다")
	void rejectsOperationIncludeAttributes() throws IOException {
		write("index.adoc", "include::{snippets}/wishlist/create-wishlist/query-parameters.adoc[lines=1..5]\n");

		assertThatThrownBy(() -> DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("query-parameters.adoc[lines=1..5]");
	}

	@Test
	@DisplayName("하위 문서 include에 옵션(lines 등)이 있으면 그 문서의 일부만 실릴 수 있어 실패한다")
	void rejectsDocumentIncludeAttributes() throws IOException {
		write("index.adoc", "include::wishlist.adoc[lines=1..2]\n");
		write("wishlist.adoc", "include::{snippets}/wishlist/create-wishlist/http-request.adoc[]\n");

		assertThatThrownBy(() -> DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("wishlist.adoc[lines=1..2]");
	}

	@Test
	@DisplayName("같은 operation 스니펫을 두 번 include하면 다른 API 절에 실렸을 수 있어 실패한다")
	void rejectsOperationSnippetIncludedTwice() throws IOException {
		write("index.adoc", """
			include::auth.adoc[]
			include::member.adoc[]
			""");
		write("auth.adoc", "include::{snippets}/auth/login/request-fields.adoc[]\n");
		write("member.adoc", "include::{snippets}/auth/login/request-fields.adoc[]\n");

		assertThatThrownBy(() -> DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("auth/login/request-fields.adoc[]")
			.hasMessageContaining("member.adoc");
	}

	@Test
	@DisplayName("같은 하위 문서를 두 번 include하면 그 안의 스니펫이 두 번 실려 실패한다")
	void rejectsDocumentIncludedTwice() throws IOException {
		write("index.adoc", """
			include::auth.adoc[]
			include::auth.adoc[]
			""");
		write("auth.adoc", "include::{snippets}/auth/login/request-fields.adoc[]\n");

		assertThatThrownBy(() -> DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("auth.adoc");
	}

	@Test
	@DisplayName("스니펫·공통 스니펫·하위 문서 형태가 아닌 include 줄은 세지 않고 실패한다")
	void rejectsUnsupportedIncludeForm() throws IOException {
		write("index.adoc", "include::{snippets}/auth//login/request-fields.adoc[]\n");

		assertThatThrownBy(() -> DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("include::{snippets}/auth//login/request-fields.adoc[]");
	}

	@Test
	@DisplayName("표 셀 안의 operation 매크로도 세지 않고 실패한다")
	void rejectsOperationMacroInsideTableCell() throws IOException {
		write("index.adoc", """
			|===
			a|operation::wishlist/create-wishlist[snippets='http-response']
			|===
			""");

		assertThatThrownBy(() -> DocumentationCoverage.readIncludedSnippets(docs.resolve("index.adoc")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("operation::wishlist/create-wishlist");
	}

	@Test
	@DisplayName("매개변수 단순 이름이 같은 오버로드도 서로 다른 핸들러로 보고 같은 스니펫 id를 문제로 보고한다")
	void reportsOverloadsSharingSnippetId() throws NoSuchMethodException {
		SampleController controller = new SampleController();
		HandlerMethod first = new HandlerMethod(controller, "create", First.Create.class);
		HandlerMethod second = new HandlerMethod(controller, "create", Second.Create.class);

		assertThat(DocumentationCoverage.findSharedSnippetIds(List.of(first, second)))
			.singleElement().asString().contains("sample/create");
	}

	@Test
	@DisplayName("같은 핸들러가 여러 번 나와도 스니펫 id 충돌로 보지 않는다")
	void ignoresSameHandlerListedTwice() throws NoSuchMethodException {
		SampleController controller = new SampleController();
		HandlerMethod handler = new HandlerMethod(controller, "create", First.Create.class);

		assertThat(DocumentationCoverage.findSharedSnippetIds(List.of(handler, handler))).isEmpty();
	}

	/**
	 * 성공 요청 스니펫과 두 오류 표를 모두 include한 문서화 상태
	 */
	private static Map<String, Set<String>> documented(String... operations) {
		Map<String, Set<String>> included = new HashMap<>();
		for (String operation : operations) {
			included.put(operation, Set.of("http-request", "common-errors", "error-codes"));
		}
		return included;
	}

	private void write(String name, String content) throws IOException {
		Files.writeString(docs.resolve(name), content);
	}

	static class SampleController {

		public void create(First.Create request) {}

		public void create(Second.Create request) {}
	}

	static class First {

		static class Create {}
	}

	static class Second {

		static class Create {}
	}
}
