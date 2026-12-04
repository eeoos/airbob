package kr.kro.airbob.core.api.controller;

import static kr.kro.airbob.test.api.RequestInputCoverage.QUERY_PARAMETERS;
import static kr.kro.airbob.test.api.RequestInputCoverage.REQUEST_COOKIES;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Pageable;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import jakarta.servlet.http.HttpServletResponse;
import kr.kro.airbob.core.api.controller.v1.search.AccommodationSearchController;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.api.security.SessionCookie;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.test.api.DocumentationCoverage;
import kr.kro.airbob.test.api.DocumentedErrorsExtension;
import kr.kro.airbob.test.api.RequestInputCoverage;
import kr.kro.airbob.test.api.RestDocsUtils;

/**
 * 문서 원본과 문서 테스트가 쓴 스니펫을 핸들러와 비교
 * 스니펫을 읽어 {@code restDocsTest} 뒤의 {@code restDocsCoverageTest} 태스크에서 실행
 */
@Tag("restdocs-coverage")
class ApiDocumentationCoverageTest extends ControllerDocsTest {

	/**
	 * 테스트 작업 디렉터리(core-api 모듈) 기준의 문서 원본 위치
	 */
	private static final Path DOCS = Path.of("src/docs/asciidoc");
	/**
	 * 핸들러 밖에서 {@code SessionAuthFilter}가 읽는 세션 쿠키
	 * 관리자 API처럼 핸들러 매개변수 없이도 문서에 둘 수 있는 입력
	 */
	private static final Map<String, Set<String>> READ_BY_SESSION_FILTER = Map.of(REQUEST_COOKIES,
		Set.of(SessionCookie.NAME));

	@Autowired
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	@DisplayName("모든 /api/v1 API는 문서(성공 요청 스니펫 include)에 있다")
	void documentsEveryApi() throws IOException {
		// 모든 API를 옮겨 문서 대기 목록 없음
		assertThat(DocumentationCoverage.findProblems(findSnippetIds(),
			DocumentationCoverage.readIncludedSnippets(DOCS.resolve("index.adoc")), Set.of())).isEmpty();
	}

	@Test
	@DisplayName("모든 /api/v1 API의 문서가 입력 표를 모두 싣고, 그 표에 핸들러가 읽는 요청 입력이 빠짐없이 있다")
	void documentsEveryRequestInput() throws IOException {
		Path snippets = DocumentedErrorsExtension.getSnippetsDirectory();
		Map<String, Set<String>> included = DocumentationCoverage.readIncludedSnippets(DOCS.resolve("index.adoc"));
		List<String> problems = new ArrayList<>();
		for (HandlerMethod handler : findHandlers()) {
			String operation = RestDocsUtils.toSnippetId(handler);
			Path directory = snippets.resolve(operation);
			if (!Files.isDirectory(directory)) {
				// 문서 테스트가 없는 API, 문서 누락은 documentsEveryApi도 보고
				problems.add("Request inputs not checked, no snippets written: " + operation);
				continue;
			}
			problems.addAll(RequestInputCoverage.findUnincludedInputs(operation, directory,
				included.getOrDefault(operation, Set.of())));
			problems.addAll(RequestInputCoverage.findProblems(operation,
				RequestInputCoverage.readHandlerInputs(handler, ApiDocumentationCoverageTest::readProjectInputs),
				RequestInputCoverage.readDocumentedInputs(directory), READ_BY_SESSION_FILTER));
		}

		assertThat(problems).isEmpty();
	}

	/**
	 * 표준 어노테이션이 아닌 핸들러 매개변수의 요청 입력
	 * {@code Pageable}은 정렬을 읽지 않는 검색 핸들러({@code AccommodationSearchController#getSearchResults})만 page·size
	 * 다른 핸들러(같은 컨트롤러 포함)의 {@code Pageable}은 sort도 읽을 수 있어 해석 불가로 실패
	 */
	private static Optional<Map<String, Set<String>>> readProjectInputs(MethodParameter parameter) {
		CursorParam cursor = parameter.getParameterAnnotation(CursorParam.class);
		if (cursor != null) {
			return Optional.of(Map.of(QUERY_PARAMETERS, Set.of(cursor.sizeParam(), cursor.cursorParam())));
		}
		if (parameter.hasParameterAnnotation(CurrentMemberId.class)) {
			return Optional.of(Map.of(REQUEST_COOKIES, Set.of(SessionCookie.NAME)));
		}
		if (parameter.getParameterType() == Pageable.class
			&& parameter.getDeclaringClass() == AccommodationSearchController.class
			&& parameter.getMethod().getName().equals("getSearchResults")) {
			return Optional.of(Map.of(QUERY_PARAMETERS, Set.of("page", "size")));
		}
		if (parameter.getParameterType() == HttpServletResponse.class) {
			return Optional.of(Map.of());
		}
		return Optional.empty();
	}

	/**
	 * /api/v1 핸들러의 스니펫 id
	 * 서로 다른 핸들러가 같은 id를 만들면 하나만 문서화해도 통과하므로 실패 처리
	 */
	private Set<String> findSnippetIds() {
		List<HandlerMethod> handlers = findHandlers();
		assertThat(DocumentationCoverage.findSharedSnippetIds(handlers)).isEmpty();
		return handlers.stream().map(RestDocsUtils::toSnippetId).collect(Collectors.toCollection(TreeSet::new));
	}

	private List<HandlerMethod> findHandlers() {
		return handlerMapping.getHandlerMethods().entrySet().stream()
			.filter(entry -> entry.getKey().getPatternValues().stream().anyMatch(path -> path.startsWith("/api/v1/")))
			.map(Map.Entry::getValue)
			.toList();
	}
}
