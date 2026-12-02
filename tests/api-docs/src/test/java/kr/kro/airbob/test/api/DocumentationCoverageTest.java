package kr.kro.airbob.test.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocumentationCoverageTest {

	@TempDir
	Path docs;

	@Test
	@DisplayName("문서에도 대기 목록에도 없는 API를 문제로 보고한다")
	void reportsHandlerWithoutDocumentOrPending() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create", "wishlist/delete"),
			Set.of("wishlist/create"), Set.of()))
			.singleElement().asString().contains("wishlist/delete");
	}

	@Test
	@DisplayName("없는 API를 가리키는 문서를 문제로 보고한다")
	void reportsDocumentOfMissingHandler() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create"),
			Set.of("wishlist/create", "wishlist/rename"), Set.of()))
			.singleElement().asString().contains("wishlist/rename");
	}

	@Test
	@DisplayName("없는 API가 대기 목록에 있으면 문제로 보고한다")
	void reportsPendingOfMissingHandler() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create"),
			Set.of("wishlist/create"), Set.of("wishlist/rename")))
			.singleElement().asString().contains("wishlist/rename");
	}

	@Test
	@DisplayName("문서화했는데 대기 목록에 남은 API를 문제로 보고한다")
	void reportsDocumentedHandlerLeftInPending() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create"),
			Set.of("wishlist/create"), Set.of("wishlist/create")))
			.singleElement().asString().contains("wishlist/create");
	}

	@Test
	@DisplayName("모든 API가 문서나 대기 목록 한쪽에만 있으면 문제가 없다")
	void reportsNothingWhenEveryHandlerIsDocumentedOrPending() {
		assertThat(DocumentationCoverage.findProblems(Set.of("wishlist/create", "wishlist/delete"),
			Set.of("wishlist/create"), Set.of("wishlist/delete"))).isEmpty();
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

		assertThat(DocumentationCoverage.readIncludedOperations(docs.resolve("index.adoc")))
			.containsExactly("wishlist/create-wishlist");
	}

	@Test
	@DisplayName("index.adoc에 연결하지 않은 문서의 operation은 세지 않는다")
	void ignoresDocumentsNotIncludedFromIndex() throws IOException {
		write("index.adoc", "= Airbob API\n");
		write("wishlist.adoc", "include::{snippets}/wishlist/create-wishlist/http-request.adoc[]\n");

		assertThat(DocumentationCoverage.readIncludedOperations(docs.resolve("index.adoc"))).isEmpty();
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

		assertThat(DocumentationCoverage.readIncludedOperations(docs.resolve("index.adoc"))).isEmpty();
	}

	private void write(String name, String content) throws IOException {
		Files.writeString(docs.resolve(name), content);
	}
}
