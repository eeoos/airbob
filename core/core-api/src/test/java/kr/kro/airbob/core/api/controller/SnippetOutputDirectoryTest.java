package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.restdocs.mockmvc.MockMvcRestDocumentation.document;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.test.api.DocumentedErrorsExtension;

class SnippetOutputDirectoryTest extends ControllerDocsTest {

	@Test
	@DisplayName("MockMvc가 쓴 스니펫은 오류 표와 asciidoctor가 쓰는 스니펫 디렉터리에 생긴다")
	void writesMockMvcSnippetsIntoSharedSnippetsDirectory() throws Exception {
		mockMvc.perform(get("/api/v1/snippet-output-check")).andDo(document("snippet-output-check"));

		assertThat(DocumentedErrorsExtension.getSnippetsDirectory()
			.resolve("snippet-output-check")
			.resolve("http-request.adoc")).exists();
	}
}
