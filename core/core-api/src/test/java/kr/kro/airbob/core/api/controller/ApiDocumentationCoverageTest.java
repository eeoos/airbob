package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import kr.kro.airbob.test.api.DocumentationCoverage;
import kr.kro.airbob.test.api.RestDocsUtils;

class ApiDocumentationCoverageTest extends ControllerDocsTest {

	/**
	 * 테스트 작업 디렉터리(core-api 모듈) 기준의 문서 원본 위치
	 */
	private static final Path DOCS = Path.of("src/docs/asciidoc");

	@Autowired
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	@DisplayName("모든 /api/v1 API는 문서(성공 요청 스니펫 include)에 있다")
	void everyApiIsDocumented() throws IOException {
		// 모든 API를 옮겨 문서 대기 목록 없음
		assertThat(DocumentationCoverage.findProblems(findHandlers(),
			DocumentationCoverage.readIncludedSnippets(DOCS.resolve("index.adoc")), Set.of())).isEmpty();
	}

	/**
	 * /api/v1 핸들러의 스니펫 id
	 * 서로 다른 핸들러가 같은 id를 만들면 하나만 문서화해도 통과하므로 실패 처리
	 */
	private Set<String> findHandlers() {
		List<HandlerMethod> handlers = handlerMapping.getHandlerMethods().entrySet().stream()
			.filter(entry -> entry.getKey().getPatternValues().stream().anyMatch(path -> path.startsWith("/api/v1/")))
			.map(Map.Entry::getValue)
			.toList();
		assertThat(DocumentationCoverage.findSharedSnippetIds(handlers)).isEmpty();
		return handlers.stream().map(RestDocsUtils::toSnippetId).collect(Collectors.toCollection(TreeSet::new));
	}
}
