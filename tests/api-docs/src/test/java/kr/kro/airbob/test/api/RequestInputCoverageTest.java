package kr.kro.airbob.test.api;

import static kr.kro.airbob.test.api.RequestInputCoverage.PATH_PARAMETERS;
import static kr.kro.airbob.test.api.RequestInputCoverage.QUERY_PARAMETERS;
import static kr.kro.airbob.test.api.RequestInputCoverage.REQUEST_COOKIES;
import static kr.kro.airbob.test.api.RequestInputCoverage.REQUEST_FIELDS;
import static kr.kro.airbob.test.api.RequestInputCoverage.REQUEST_HEADERS;
import static kr.kro.airbob.test.api.RequestInputCoverage.REQUEST_PARTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.bind.annotation.BindParam;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartFile;

class RequestInputCoverageTest {

	private static final String OPERATION = "review/update-review";

	@TempDir
	Path snippets;

	@Test
	@DisplayName("경로 변수는 이름을 적었든 생략했든 path-parameters 입력으로 읽는다")
	void readsPathVariables() throws NoSuchMethodException {
		assertThat(readInputs("getReview", Long.class, Long.class))
			.containsExactly(entry(PATH_PARAMETERS, Set.of("accommodationId", "id")));
	}

	@Test
	@DisplayName("요청 매개변수는 query-parameters, 파일 매개변수는 request-parts 입력으로 읽는다")
	void readsRequestParametersAndFileParts() throws NoSuchMethodException {
		assertThat(readInputs("uploadImages", String.class, List.class)).containsOnly(
			entry(QUERY_PARAMETERS, Set.of("status")),
			entry(REQUEST_PARTS, Set.of("images")));
	}

	@Test
	@DisplayName("헤더·쿠키는 이름으로, 요청 본문은 이름 없이 request-fields 입력으로 읽는다")
	void readsHeadersCookiesAndBody() throws NoSuchMethodException {
		assertThat(readInputs("pay", String.class, String.class, Object.class)).containsOnly(
			entry(REQUEST_HEADERS, Set.of("Idempotency-Key")),
			entry(REQUEST_COOKIES, Set.of("SESSION_ID")),
			entry(REQUEST_FIELDS, Set.of()));
	}

	@Test
	@DisplayName("@ModelAttribute 객체는 값을 넣을 수 있는 속성만 query-parameters 입력으로 읽는다")
	void readsWritablePropertiesOfModelAttribute() throws NoSuchMethodException {
		assertThat(readInputs("search", Condition.class))
			.containsExactly(entry(QUERY_PARAMETERS, Set.of("destination", "minPrice")));
	}

	@Test
	@DisplayName("@ModelAttribute 객체는 바인딩 생성자 매개변수를 @BindParam 별칭을 따라 query-parameters 입력으로 읽는다")
	void readsConstructorParametersOfModelAttribute() throws NoSuchMethodException {
		assertThat(readInputs("searchByCriteria", Criteria.class))
			.containsExactly(entry(QUERY_PARAMETERS, Set.of("keyword", "min_price")));
	}

	@Test
	@DisplayName("표준 어노테이션이 없는 매개변수는 주어진 해석으로 읽고 같은 스니펫의 입력과 합친다")
	void mergesInputsOfOtherParameters() throws NoSuchMethodException {
		Map<String, Set<String>> inputs = RequestInputCoverage.readHandlerInputs(
			handler("getReviews", String.class, Object.class, Long.class),
			parameter -> parameter.getParameterType() == Object.class
				? Optional.of(Map.of(QUERY_PARAMETERS, Set.of("size", "cursor")))
				: Optional.of(Map.of()));

		assertThat(inputs).containsExactly(entry(QUERY_PARAMETERS, Set.of("status", "size", "cursor")));
	}

	@Test
	@DisplayName("해석할 수 없는 매개변수가 있으면 실패한다")
	void rejectsUnresolvedParameter() throws NoSuchMethodException {
		HandlerMethod handler = handler("getReviews", String.class, Object.class, Long.class);

		assertThatThrownBy(() -> RequestInputCoverage.readHandlerInputs(handler, parameter -> Optional.empty()))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("cursor");
	}

	@Test
	@DisplayName("operation 스니펫 중 요청 입력 표의 이름 칸만 읽고, request-fields는 유무만 본다")
	void readsNamesOfRequestInputSnippets() throws IOException {
		write("query-parameters.adoc", """
			[cols="2,1,5"]
			|===
			|이름|필수|설명

			|`+size+`
			|선택
			|`+cursor+`와 함께 쓰는 페이지 크기

			|`+cursor+`
			|선택
			|다음 페이지 커서

			|===
			""");
		write("request-cookies.adoc", """
			[cols="2,6"]
			|===
			|이름|설명

			|`+SESSION_ID+`
			|로그인 응답으로 받은 세션 ID

			|===
			""");
		write("request-fields.adoc", fieldTable("rating"));
		write("response-fields.adoc", fieldTable("id"));
		write("http-request.adoc", "[source,http]\n----\nPATCH /api/v1/reviews/1 HTTP/1.1\n----\n");

		assertThat(RequestInputCoverage.readDocumentedInputs(snippets.resolve(OPERATION))).containsOnly(
			entry(QUERY_PARAMETERS, Set.of("size", "cursor")),
			entry(REQUEST_COOKIES, Set.of("SESSION_ID")),
			entry(REQUEST_FIELDS, Set.of()));
	}

	@Test
	@DisplayName("설명 칸이 이름 칸과 같은 코드 서식이어도 각 행의 첫 칸만 이름으로 읽는다")
	void readsOnlyFirstCellOfEachRow() throws IOException {
		write("query-parameters.adoc", """
			[cols="2,1,5"]
			|===
			|이름|필수|설명

			|`+size+`
			|선택
			|`+cursor+`

			|===
			""");

		assertThat(RequestInputCoverage.readDocumentedInputs(snippets.resolve(OPERATION)))
			.containsExactly(entry(QUERY_PARAMETERS, Set.of("size")));
	}

	@Test
	@DisplayName("문서 테스트가 만들었지만 AsciiDoc이 include하지 않은 입력 표를 보고한다")
	void reportsInputSnippetsNotIncluded() throws IOException {
		write("query-parameters.adoc", fieldTable("size"));
		write("request-cookies.adoc", fieldTable("SESSION_ID"));
		write("request-fields.adoc", fieldTable("rating"));
		write("response-fields.adoc", fieldTable("id"));

		assertThat(RequestInputCoverage.findUnincludedInputs(OPERATION, snippets.resolve(OPERATION),
			Set.of("request-fields", "http-request")))
			.containsExactly(
				"Request input snippet not included in the documentation: review/update-review query-parameters",
				"Request input snippet not included in the documentation: review/update-review request-cookies");
	}

	@Test
	@DisplayName("문서에 없는 핸들러 입력을 이름마다 보고한다")
	void reportsHandlerInputMissingFromSnippet() {
		assertThat(RequestInputCoverage.findProblems(OPERATION,
			Map.of(QUERY_PARAMETERS, Set.of("size", "cursor"), PATH_PARAMETERS, Set.of("id")),
			Map.of(QUERY_PARAMETERS, Set.of("size")), Map.of()))
			.containsExactly(
				"Undocumented request input: review/update-review path-parameters id",
				"Undocumented request input: review/update-review query-parameters cursor");
	}

	@Test
	@DisplayName("핸들러가 읽지 않는 문서 입력을 보고하되, 핸들러 밖에서 읽는 입력은 제외한다")
	void reportsDocumentedInputHandlerDoesNotRead() {
		assertThat(RequestInputCoverage.findProblems(OPERATION,
			Map.of(PATH_PARAMETERS, Set.of("id")),
			Map.of(PATH_PARAMETERS, Set.of("id", "reviewId"), REQUEST_HEADERS, Set.of("Idempotency-Key"),
				REQUEST_COOKIES, Set.of("SESSION_ID", "locale")),
			Map.of(REQUEST_COOKIES, Set.of("SESSION_ID"))))
			.containsExactly(
				"Documented request input the handler does not read: review/update-review path-parameters reviewId",
				"Documented request input the handler does not read: review/update-review request-cookies locale",
				"Documented request input the handler does not read: review/update-review request-headers "
					+ "Idempotency-Key");
	}

	@Test
	@DisplayName("요청 본문은 핸들러와 문서에 request-fields가 있는지만 비교한다")
	void comparesRequestBodyByPresence() {
		assertThat(RequestInputCoverage.findProblems(OPERATION, Map.of(REQUEST_FIELDS, Set.of()), Map.of(), Map.of()))
			.containsExactly("Undocumented request input: review/update-review request-fields");
		assertThat(RequestInputCoverage.findProblems(OPERATION, Map.of(), Map.of(REQUEST_FIELDS, Set.of()), Map.of()))
			.containsExactly("Documented request input the handler does not read: review/update-review request-fields");
		assertThat(RequestInputCoverage.findProblems(OPERATION,
			Map.of(REQUEST_FIELDS, Set.of()), Map.of(REQUEST_FIELDS, Set.of()), Map.of())).isEmpty();
	}

	@Test
	@DisplayName("핸들러 입력과 문서 입력이 같으면 문제가 없다")
	void reportsNothingWhenInputsMatch() {
		Map<String, Set<String>> inputs = Map.of(PATH_PARAMETERS, Set.of("id"), REQUEST_COOKIES, Set.of("SESSION_ID"));

		assertThat(RequestInputCoverage.findProblems(OPERATION, inputs, inputs, Map.of())).isEmpty();
	}

	private Map<String, Set<String>> readInputs(String name, Class<?>... types) throws NoSuchMethodException {
		return RequestInputCoverage.readHandlerInputs(handler(name, types), parameter -> Optional.empty());
	}

	private static HandlerMethod handler(String name, Class<?>... types) throws NoSuchMethodException {
		return new HandlerMethod(new SampleController(), SampleController.class.getMethod(name, types));
	}

	private void write(String name, String content) throws IOException {
		Path file = snippets.resolve(OPERATION).resolve(name);
		Files.createDirectories(file.getParent());
		Files.writeString(file, content);
	}

	private static String fieldTable(String path) {
		return """
			|===
			|경로|타입|필수|설명

			|`+%s+`
			|`+Number+`
			|필수
			|값

			|===
			""".formatted(path);
	}

	static class SampleController {

		public void getReview(
			@PathVariable
			Long accommodationId,
			@PathVariable("id")
			Long reviewId) {}

		public void uploadImages(
			@RequestParam(required = false)
			String status,
			@RequestParam("images")
			List<MultipartFile> files) {}

		public void pay(
			@RequestHeader(name = "Idempotency-Key")
			String key,
			@CookieValue("SESSION_ID")
			String session,
			@RequestBody
			Object body) {}

		public void search(
			@ModelAttribute
			Condition condition) {}

		public void searchByCriteria(
			@ModelAttribute
			Criteria criteria) {}

		public void getReviews(
			@RequestParam
			String status, Object cursor, Long memberId) {}
	}

	public record Criteria(String keyword, @BindParam("min_price") Integer minPrice) {
	}

	public static class Condition {

		private String destination;
		private Integer minPrice;

		public void setDestination(String destination) {
			this.destination = destination;
		}

		public void setMinPrice(Integer minPrice) {
			this.minPrice = minPrice;
		}

		public boolean isValid() {
			return destination != null || minPrice != null;
		}
	}
}
