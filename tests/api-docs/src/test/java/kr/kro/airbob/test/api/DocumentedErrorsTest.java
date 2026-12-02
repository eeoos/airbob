package kr.kro.airbob.test.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocumentedErrorsTest {

	private static final String OPERATION = "wishlist/create-wishlist";

	@TempDir
	Path snippets;

	@AfterEach
	void reset() {
		DocumentedErrors.reset();
	}

	@Test
	@DisplayName("기록한 오류를 operation마다 상태와 코드 순서의 표로 쓴다")
	void writesRecordedErrorsSortedByStatusAndCode() throws IOException {
		DocumentedErrors.begin(OwnerTest.class);
		DocumentedErrors.record(OPERATION, "W002", 403, "접근 권한이 없는 위시리스트입니다.", "다른 회원의 목록");
		DocumentedErrors.record(OPERATION, "C001", 400, "유효하지 않은 입력 값입니다.", "이름이 비어 있음");

		DocumentedErrors.writeFor(OwnerTest.class, snippets);

		assertThat(errorTable()).containsSubsequence("|400", "|`C001`", "|이름이 비어 있음", "|403", "|`W002`");
	}

	@Test
	@DisplayName("오류를 기록하지 않은 operation에는 테스트로 확인한 오류 코드가 없다고만 쓴다")
	void writesNoErrorSentenceWhenNothingRecorded() throws IOException {
		DocumentedErrors.begin(OwnerTest.class);
		DocumentedErrors.registerOperation(OPERATION);

		DocumentedErrors.writeFor(OwnerTest.class, snippets);

		assertThat(errorTable()).contains("테스트로 확인한 이 API의 오류 코드가 없다")
			.doesNotContain("|===", "공통 오류");
	}

	@Test
	@DisplayName("다른 테스트 클래스가 이미 문서화한 operation을 다시 문서화하면 실패한다")
	void rejectsOperationOwnedByAnotherClass() {
		DocumentedErrors.begin(OwnerTest.class);
		DocumentedErrors.registerOperation(OPERATION);
		DocumentedErrors.begin(OtherTest.class);

		assertThatThrownBy(() -> DocumentedErrors.registerOperation(OPERATION))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("OwnerTest");
	}

	@Test
	@DisplayName("같은 테스트 클래스는 같은 operation을 여러 번 문서화할 수 있다")
	void allowsSameClassToDocumentOperationAgain() {
		DocumentedErrors.begin(OwnerTest.class);
		DocumentedErrors.registerOperation(OPERATION);

		DocumentedErrors.record(OPERATION, "W001", 404, "존재하지 않는 위시리스트입니다.", "없는 목록");

		assertThat(DocumentedErrors.getOperations(OwnerTest.class)).containsExactly(OPERATION);
	}

	@Test
	@DisplayName("표 칸에 들어가는 | 문자는 이스케이프한다")
	void escapesCellSeparator() throws IOException {
		DocumentedErrors.begin(OwnerTest.class);
		DocumentedErrors.record(OPERATION, "C001", 400, "유효하지 않은 입력 값입니다.", "이름이 a|b");

		DocumentedErrors.writeFor(OwnerTest.class, snippets);

		assertThat(errorTable()).contains("이름이 a\\|b");
	}

	private String errorTable() throws IOException {
		return Files.readString(snippets.resolve(OPERATION).resolve("error-codes.adoc"));
	}

	static class OwnerTest {}

	static class OtherTest {}
}
