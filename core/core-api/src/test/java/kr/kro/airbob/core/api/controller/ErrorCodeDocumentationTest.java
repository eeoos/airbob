package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.test.api.DocumentedErrorsExtension;
import kr.kro.airbob.test.api.RestDocsTest;

class ErrorCodeDocumentationTest extends RestDocsTest {

	@Test
	@DisplayName("오류 코드 전체 표를 ErrorType enum의 선언 순서대로 쓴다")
	void writesErrorCodeCatalog() throws IOException {
		Path catalog = DocumentedErrorsExtension.getSnippetsDirectory().resolve("common/error-code-catalog.adoc");
		Files.createDirectories(catalog.getParent());

		Files.writeString(catalog, toCatalog());

		assertThat(Files.readString(catalog).lines().filter(line -> line.startsWith("|`")))
			.hasSize(ErrorType.values().length);
	}

	private static String toCatalog() {
		StringBuilder table = new StringBuilder("[cols=\"1,1,4\"]\n|===\n|코드 |상태 |메시지\n");
		Arrays.stream(ErrorType.values()).forEach(errorType -> table
			.append("\n|`").append(errorType.getCode().name()).append('`')
			.append("\n|").append(errorType.getStatus().value())
			.append("\n|").append(errorType.getMessage().replace("|", "\\|")).append('\n'));
		return table.append("|===\n").toString();
	}
}
