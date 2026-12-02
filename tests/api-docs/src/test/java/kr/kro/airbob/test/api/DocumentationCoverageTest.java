package kr.kro.airbob.test.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DocumentationCoverageTest {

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
	@DisplayName("adoc 원문에서 operation 스니펫을 가리키는 id만 뽑는다")
	void readsOperationIdsFromIncludes() {
		String adoc = """
			include::{snippets}/wishlist/create-wishlist/http-request.adoc[]
			include::{snippets}/wishlist/create-wishlist/error-codes.adoc[]
			include::{snippets}/common/error-code-catalog.adoc[]
			""";

		assertThat(DocumentationCoverage.readIncludedOperations(adoc)).containsExactly("wishlist/create-wishlist");
	}
}
