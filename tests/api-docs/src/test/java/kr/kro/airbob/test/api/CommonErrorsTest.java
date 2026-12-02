package kr.kro.airbob.test.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CommonErrorsTest {

	private static final String OPERATION = "wishlist/create-wishlist";

	@TempDir
	Path snippets;

	@Test
	@DisplayName("접근 조건 문장 뒤에 공통 오류를 상태와 코드 순서의 표로 쓴다")
	void writesAccessSentenceAndErrorsSortedByStatusAndCode() throws IOException {
		CommonErrors.write(snippets, OPERATION, "로그인이 필요하다.", List.of(
			new ErrorRow(415, "C011", "지원하지 않는 요청 Content-Type입니다.", "Content-Type이 JSON이 아님"),
			new ErrorRow(401, "M004", "인증이 필요합니다.", "세션 쿠키가 없거나 만료됨"),
			new ErrorRow(400, "C001", "유효하지 않은 입력 값입니다.", "본문이 비었거나 JSON이 아님")));

		assertThat(readCommonErrors()).startsWith("로그인이 필요하다.\n\n")
			.containsSubsequence("|===", "|400", "|`C001`", "|본문이 비었거나 JSON이 아님", "|401", "|`M004`", "|415",
				"|`C011`", "|===");
	}

	@Test
	@DisplayName("공통 오류가 없으면 접근 조건 문장만 쓴다")
	void writesOnlyAccessSentenceWithoutErrors() throws IOException {
		CommonErrors.write(snippets, OPERATION, "로그인 없이 호출할 수 있다.", List.of());

		assertThat(readCommonErrors()).isEqualTo("로그인 없이 호출할 수 있다.\n");
	}

	private String readCommonErrors() throws IOException {
		return Files.readString(snippets.resolve(OPERATION).resolve(CommonErrors.FILE_NAME));
	}
}
