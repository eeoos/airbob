package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.support.MultipartResolutionDelegate;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import kr.kro.airbob.core.api.config.RequestBodyJsonHttpMessageConverter;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.monitoring.QueryCountMetricRecorder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 입력 관문(경로·쿼리·405) 계약의 표 검사
 * 모든 /api/v1 핸들러를 돌며 경로 변수·쿼리 매개변수마다 같은 거절을 실제 MVC 요청(서비스는 목)으로 확인
 * 형식 판정은 서비스 전에 끝나 DB 없이 확인할 수 있고 같은 규칙을 모든 API에 걸어야 해서 이 층
 * 거절한 요청이 서비스까지 가지 않았는지도 확인
 * 검색(GET /search/accommodations)의 쿼리 규칙은 PR7, 커서 cursor의 빈 값·중복·형식은 PR6이라 제외
 */
@DisplayName("입력 관문 계약 테스트")
class InputGateContractTest extends ControllerDocsTest {

	private static final String UUID_VALUE = "00000000-0000-0000-0000-000000000001";
	private static final String SEARCH = "/api/v1/search/accommodations";

	private static final List<String> MALFORMED_IDS = List.of("abc", "%20", "0x65", "%2365", "%2B1", "%EF%BC%91",
		"%D9%A1", "1.5", "1%200", "1e2", "9223372036854775808", "-9223372036854775809");
	private static final List<String> NON_POSITIVE_IDS = List.of("0", "-1", "-0", "00");
	private static final List<String> MALFORMED_UUIDS = List.of("not-a-uuid", "1-1-1-1-1",
		"00000000000000000000000000000001", "%7B" + UUID_VALUE + "%7D", "%20", UUID_VALUE + "0", "%20" + UUID_VALUE,
		"0000000g-0000-0000-0000-000000000001");
	private static final List<String> MALFORMED_COMMON_CODES = List.of("1ABC", "%EA%B0%80", "A-B", "A%20B", "_A",
		"%20", "A".repeat(51), "AMENITY_TYPE%20");
	private static final List<String> MALFORMED_PAYMENT_KEYS = List.of("a%20b", "a".repeat(201), "%ED%95%9C",
		"%7F", "a%09b");
	private static final List<String> MALFORMED_NUMBERS = List.of("%2B1", "0x10", "%201", "1%20", "1.5", "%EF%BC%91",
		"abc", "2147483648");

	@Autowired
	private RequestMappingHandlerMapping handlerMapping;

	@Autowired
	private ApplicationContext context;

	@Autowired
	private JsonMapper mapper;

	@BeforeEach
	void signInAdmin() {
		signInAsAdmin();
	}

	@TestFactory
	@DisplayName("숫자 경로 ID는 -?[0-9]+ 원문만 받고 그 밖(공백·16진·#·+·전각·아랍 숫자·소수·지수·64비트 넘침)은 400(C004)과 그 이름이다")
	Stream<DynamicTest> rejectsMalformedNumericPathIds() {
		return pathCases("숫자 경로 형식", PathKind.ID, MALFORMED_IDS, ErrorType.INVALID_TYPE_VALUE);
	}

	@TestFactory
	@DisplayName("숫자 경로 ID가 0 이하이면 대상 조회 없이 400(C001)과 그 이름이다")
	Stream<DynamicTest> rejectsNonPositiveNumericPathIds() {
		return pathCases("숫자 경로 0 이하", PathKind.ID, NON_POSITIVE_IDS, ErrorType.INVALID_INPUT_VALUE);
	}

	@TestFactory
	@DisplayName("UUID 경로 값(예약 UID·결제 작업 ID·주문 ID)은 8-4-4-4-12 36자만 받고 그 밖은 400(C004)과 그 이름이다")
	Stream<DynamicTest> rejectsMalformedUuidPathValues() {
		return pathCases("UUID 경로", PathKind.UUID, MALFORMED_UUIDS, ErrorType.INVALID_TYPE_VALUE);
	}

	@TestFactory
	@DisplayName("공통 코드 경로 값은 영문자로 시작하는 영문·숫자·밑줄 50자 이하만 받고 그 밖은 조회 전에 400(C004)이다")
	Stream<DynamicTest> rejectsMalformedCommonCodePathValues() {
		return pathCases("공통 코드 경로", PathKind.COMMON_CODE, MALFORMED_COMMON_CODES, ErrorType.INVALID_TYPE_VALUE);
	}

	@TestFactory
	@DisplayName("결제 키 경로 값은 공백 없는 ASCII 1~200자만 받고 그 밖은 조회 전에 400(C004)이다")
	Stream<DynamicTest> rejectsMalformedPaymentKeyPathValues() {
		return pathCases("결제 키 경로", PathKind.PAYMENT_KEY, MALFORMED_PAYMENT_KEYS, ErrorType.INVALID_TYPE_VALUE);
	}

	@TestFactory
	@DisplayName("경로 변수에 ; 매개변수를 붙이면 잘라 내지 않고 400(C004)과 그 이름이다")
	Stream<DynamicTest> rejectsMatrixParametersInPathVariables() {
		return findApis().stream()
			.flatMap(api -> api.pathVariables().keySet().stream().map(variable -> dynamicTest(
				"경로 ; " + api.operation() + " " + variable,
				() -> expectRejected(api.request(Map.of(variable, validValue(api.pathVariables().get(variable))
					+ ";x=1"), ""), ErrorType.INVALID_TYPE_VALUE, variable))));
	}

	@TestFactory
	@DisplayName("고정 경로 조각에 ; 매개변수를 붙여도 400(C004)이고 어느 매개변수인지 알 수 없어 error.data는 null이다")
	Stream<DynamicTest> rejectsMatrixParametersInLiteralSegments() {
		return Stream.of("/api/v1/accommodations;x=1/1", "/api/v1;x=1/members/wishlists")
			.map(path -> dynamicTest("고정 조각 ; " + path, () -> {
				MockHttpServletResponse response = perform(
					MockMvcRequestBuilders.request(HttpMethod.GET, URI.create(path)).cookie(SESSION));
				expectError(response, ErrorType.INVALID_TYPE_VALUE);
				assertThat(readBody(response).at("/error/data").isNull()).isTrue();
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("관문을 지나는 경계 값(앞자리 0, 64비트 최댓값, 대문자 UUID, 소문자 공통 코드, 50자 코드, 200자 결제 키)은 형식 오류가 아니다")
	Stream<DynamicTest> passesBoundaryPathValues() {
		Map<PathKind, List<String>> accepted = Map.of(
			PathKind.ID, List.of("0101", "9223372036854775807"),
			PathKind.UUID, List.of("ABCDEF00-0000-0000-0000-00000000000A"),
			PathKind.COMMON_CODE, List.of("amenity_type", "A".repeat(50), "a1_"),
			PathKind.PAYMENT_KEY, List.of("a".repeat(200), "tgen_~!*()'-._"));
		return findApis().stream()
			.filter(api -> api.method() == HttpMethod.GET)
			.flatMap(api -> api.pathVariables().entrySet().stream()
				.flatMap(variable -> accepted.get(variable.getValue()).stream().map(value -> dynamicTest(
					"경계 통과 " + api.operation() + " " + variable.getKey() + "=" + value,
					() -> expectPassed(api.request(Map.of(variable.getKey(), value), ""), variable.getKey())))));
	}

	@TestFactory
	@DisplayName("모든 API(검색 제외)는 등록되지 않은 쿼리 이름을 400(C001)과 그 이름으로 거절한다")
	Stream<DynamicTest> rejectsUnregisteredQueryNames() {
		return findApis().stream()
			.filter(api -> !api.pattern().equals(SEARCH))
			.map(api -> dynamicTest("미등록 쿼리 " + api.operation(),
				() -> expectRejected(api.request(Map.of(), "x2_unknown=1"), ErrorType.INVALID_INPUT_VALUE,
					"x2_unknown")));
	}

	@TestFactory
	@DisplayName("회원 ID 쿼리(memberId 등)도 무시하지 않고 등록되지 않은 이름으로 400(C001)이다")
	Stream<DynamicTest> rejectsMemberIdQueries() {
		return findApis().stream()
			.filter(api -> !api.pattern().equals(SEARCH))
			.flatMap(api -> Stream.of("memberId", "hostId", "member_id").map(name -> dynamicTest(
				"회원 ID 쿼리 " + api.operation() + " " + name,
				() -> expectRejected(api.request(Map.of(), name + "=2"), ErrorType.INVALID_INPUT_VALUE, name))));
	}

	@TestFactory
	@DisplayName("예약 목록의 filter_type은 아직 등록되지 않은 이름이라 400(C001)이다")
	Stream<DynamicTest> rejectsSnakeCaseFilterName() {
		return findApis().stream()
			.filter(api -> api.queryParameters().containsKey("filterType"))
			.map(api -> dynamicTest("filter_type " + api.operation(),
				() -> expectRejected(api.request(Map.of(), "filter_type=PAST"), ErrorType.INVALID_INPUT_VALUE,
					"filter_type")));
	}

	@TestFactory
	@DisplayName("값 하나를 받는 쿼리가 두 번 오면 400(C004)과 그 이름이다")
	Stream<DynamicTest> rejectsRepeatedQueryParameters() {
		return queryCases("쿼리 중복", parameter -> {
			String value = parameter.validValue();
			return List.of(parameter.name() + "=" + value + "&" + parameter.name() + "=" + value);
		}, ErrorType.INVALID_TYPE_VALUE);
	}

	@TestFactory
	@DisplayName("값이 빈 쿼리(이름=, 이름만)는 생략이 아니라 그 형의 형식 오류 400(C004)이다")
	Stream<DynamicTest> rejectsEmptyQueryValues() {
		return queryCases("쿼리 빈 값", parameter -> List.of(parameter.name() + "=", parameter.name()),
			ErrorType.INVALID_TYPE_VALUE);
	}

	@TestFactory
	@DisplayName("숫자 쿼리는 -?[0-9]+ 원문만 받고 + 부호·16진·공백·소수·전각·32비트 넘침은 400(C004)이다")
	Stream<DynamicTest> rejectsMalformedNumericQueries() {
		return queryCases(
			"숫자 쿼리 형식", parameter -> parameter.kind() == QueryKind.TEXT || parameter.kind() == QueryKind.ENUM
				? List.of() : MALFORMED_NUMBERS.stream()
					.filter(value -> parameter.kind() != QueryKind.ID || !value.equals("2147483648"))
					.map(value -> parameter.name() + "=" + value).toList(),
			ErrorType.INVALID_TYPE_VALUE);
	}

	@TestFactory
	@DisplayName("쿼리 ID가 0 이하이면 400(C001)과 그 이름이다")
	Stream<DynamicTest> rejectsNonPositiveQueryIds() {
		return queryCases("쿼리 ID 0 이하", parameter -> parameter.kind() != QueryKind.ID ? List.of()
			: List.of(parameter.name() + "=0", parameter.name() + "=-1"), ErrorType.INVALID_INPUT_VALUE);
	}

	@TestFactory
	@DisplayName("enum 쿼리는 정의된 이름과 글자 그대로 같아야 하고 소문자·앞뒤 공백·숫자는 400(C004)이다")
	Stream<DynamicTest> rejectsInexactEnumQueries() {
		return queryCases("enum 쿼리", parameter -> {
			if (parameter.kind() != QueryKind.ENUM) {
				return List.of();
			}
			String name = parameter.validValue();
			return List.of(parameter.name() + "=" + name.toLowerCase(), parameter.name() + "=%20" + name,
				parameter.name() + "=" + name + "%20", parameter.name() + "=0");
		}, ErrorType.INVALID_TYPE_VALUE);
	}

	@TestFactory
	@DisplayName("고정 경로 이름에 지원하지 않는 메서드는 변수 경로로 해석하지 않고 405(C002)와 Allow 헤더다")
	Stream<DynamicTest> rejectsUnsupportedMethodsOnFixedPathNames() {
		return Stream.of(
			new MethodCase(HttpMethod.PATCH, "/api/v1/members/wishlists/membership", "GET"),
			new MethodCase(HttpMethod.DELETE, "/api/v1/members/wishlists/membership", "GET"),
			new MethodCase(HttpMethod.GET, "/api/v1/payments/confirm", "POST"),
			new MethodCase(HttpMethod.HEAD, "/api/v1/payments/confirm", "POST"))
			.map(target -> dynamicTest("고정 경로 405 " + target.method() + " " + target.path(), () -> {
				MockHttpServletResponse response = perform(MockMvcRequestBuilders.request(target.method(),
					URI.create(target.path())).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("{}"));
				assertThat(response.getStatus()).isEqualTo(405);
				if (target.method() != HttpMethod.HEAD) {
					assertThat(readBody(response).at("/error/code").asString()).isEqualTo("C002");
				}
				assertThat(response.getHeader("Allow")).contains(target.allowed());
				assertThat(response.getHeader("Allow")).doesNotContain(target.method().name());
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("공개 경로에 세션 없이 지원하지 않는 메서드를 보내면 401이 아니라 405(C002)와 Allow 헤더다")
	Stream<DynamicTest> answersUnsupportedMethodsOnPublicPathsWithoutSession() {
		return Stream.of(
			new MethodCase(HttpMethod.PUT, "/api/v1/accommodations/1", "GET"),
			new MethodCase(HttpMethod.PUT, "/api/v1/accommodations/1/availability", "GET"),
			new MethodCase(HttpMethod.POST, "/api/v1/accommodations/1/availability", "GET"),
			new MethodCase(HttpMethod.PUT, "/api/v1/accommodations/1/reviews", "GET"),
			new MethodCase(HttpMethod.DELETE, "/api/v1/accommodations/1/reviews", "GET"),
			new MethodCase(HttpMethod.PUT, SEARCH, "GET"),
			new MethodCase(HttpMethod.POST, SEARCH, "GET"),
			new MethodCase(HttpMethod.PUT, "/api/v1/common-codes/AMENITY_TYPE", "GET"),
			new MethodCase(HttpMethod.POST, "/api/v1/common-codes/AMENITY_TYPE", "GET"))
			.map(target -> dynamicTest("공개 경로 405 " + target.method() + " " + target.path(), () -> {
				MockHttpServletResponse response = perform(
					MockMvcRequestBuilders.request(target.method(), URI.create(target.path())));
				expectError(response, ErrorType.METHOD_NOT_ALLOWED);
				assertThat(response.getHeader("Allow")).contains(target.allowed());
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("공개 경로라도 같은 경로의 로그인 필수 메서드는 세션 없으면 405가 아니라 401(M004)이다")
	Stream<DynamicTest> keepsSignInRequiredMethodsOnPublicPaths() {
		return Stream.of(
			new MethodCase(HttpMethod.PATCH, "/api/v1/accommodations/1", ""),
			new MethodCase(HttpMethod.DELETE, "/api/v1/accommodations/1", ""),
			new MethodCase(HttpMethod.POST, "/api/v1/accommodations/1/reviews", ""))
			.map(target -> dynamicTest("공개 경로 401 " + target.method() + " " + target.path(), () -> {
				MockHttpServletResponse response = perform(MockMvcRequestBuilders.request(target.method(),
					URI.create(target.path())).contentType(MediaType.APPLICATION_JSON).content("{}"));
				expectError(response, ErrorType.UNAUTHORIZED_ACCESS);
				assertThat(response.getHeader("Allow")).isNull();
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("공개 GET 5개의 HEAD는 경로·쿼리 형식 오류에 같은 GET과 같은 상태로 답한다")
	Stream<DynamicTest> answersHeadLikeGet() {
		return Stream.of("/api/v1/accommodations/abc", "/api/v1/accommodations/0/availability",
			"/api/v1/accommodations/1/reviews?sortType=latest", "/api/v1/accommodations/1/reviews?x2_unknown=1",
			"/api/v1/common-codes/1ABC", "/api/v1/common-codes/AMENITY_TYPE?x2_unknown=1",
			"/api/v1/accommodations/1?x2_unknown=1", SEARCH + "?destination=x&minPrice=abc")
			.map(target -> dynamicTest("HEAD " + target, () -> {
				MockHttpServletResponse get = perform(
					MockMvcRequestBuilders.request(HttpMethod.GET, URI.create(target)));
				MockHttpServletResponse head = perform(
					MockMvcRequestBuilders.request(HttpMethod.HEAD, URI.create(target)));
				// HEAD 응답 본문은 서블릿 컨테이너가 지우므로 MockMvc에서는 상태만 비교
				assertThat(get.getStatus()).isEqualTo(400);
				assertThat(head.getStatus()).isEqualTo(get.getStatus());
			}));
	}

	@TestFactory
	@DisplayName("경로 → 쿼리 → 헤더·미디어 타입·크기 → 본문 순서로 가장 앞 단계의 오류만 답한다")
	Stream<DynamicTest> answersTheEarliestStage() {
		String oversized = "{}" + " ".repeat(RequestBodyJsonHttpMessageConverter.MAX_BODY_BYTES);
		return Stream.of(
			new OrderCase("경로가 쿼리보다 먼저", HttpMethod.GET,
				"/api/v1/accommodations/abc/reviews?sortType=bad&x2_unknown=1", null, null,
				ErrorType.INVALID_TYPE_VALUE, "accommodationId"),
			new OrderCase("경로가 415보다 먼저", HttpMethod.PATCH, "/api/v1/reviews/abc", MediaType.TEXT_PLAIN, "{",
				ErrorType.INVALID_TYPE_VALUE, "reviewId"),
			new OrderCase("쿼리가 415보다 먼저", HttpMethod.PATCH, "/api/v1/reviews/1?x2_unknown=1",
				MediaType.TEXT_PLAIN, "{", ErrorType.INVALID_INPUT_VALUE, "x2_unknown"),
			new OrderCase("경로가 413보다 먼저", HttpMethod.POST, "/api/v1/members/wishlists/abc/accommodations",
				MediaType.APPLICATION_JSON, oversized, ErrorType.INVALID_TYPE_VALUE, "wishlistId"),
			new OrderCase("쿼리가 413보다 먼저", HttpMethod.POST, "/api/v1/members/wishlists/1/accommodations?x2_unknown=1",
				MediaType.APPLICATION_JSON, oversized, ErrorType.INVALID_INPUT_VALUE, "x2_unknown"),
			new OrderCase("쿼리가 본문 해석보다 먼저", HttpMethod.POST, "/api/v1/members/wishlists?x2_unknown=1",
				MediaType.APPLICATION_JSON, "{", ErrorType.INVALID_INPUT_VALUE, "x2_unknown"),
			new OrderCase("경로가 본문 필드 검증보다 먼저", HttpMethod.POST, "/api/v1/reservations/not-a-uuid",
				MediaType.APPLICATION_JSON, "{}", ErrorType.INVALID_TYPE_VALUE, "reservationUid"),
			new OrderCase("쿼리가 Idempotency-Key 헤더보다 먼저", HttpMethod.POST, "/api/v1/reservations?x2_unknown=1",
				MediaType.APPLICATION_JSON, "{}", ErrorType.INVALID_INPUT_VALUE, "x2_unknown"),
			new OrderCase("경로가 이미지 업로드의 415보다 먼저", HttpMethod.POST, "/api/v1/accommodations/abc/images",
				MediaType.APPLICATION_JSON, "{}", ErrorType.INVALID_TYPE_VALUE, "accommodationId"),
			new OrderCase("쿼리가 이미지 업로드의 415보다 먼저", HttpMethod.POST, "/api/v1/reviews/1/images?x2_unknown=1",
				MediaType.APPLICATION_JSON, "{}", ErrorType.INVALID_INPUT_VALUE, "x2_unknown"))
			.map(target -> dynamicTest("순서 " + target.label(), () -> {
				AbstractMockHttpServletRequestBuilder<?> request = MockMvcRequestBuilders
					.request(target.method(), URI.create(target.path())).cookie(SESSION);
				if (target.contentType() != null) {
					request.contentType(target.contentType()).content(target.body());
				}
				expectRejected(request, target.errorType(), target.field());
			}));
	}

	/**
	 * 경로 변수 하나만 틀린 값으로 바꾼 요청마다 그 오류와 이름
	 */
	private Stream<DynamicTest> pathCases(String label, PathKind kind, List<String> values, ErrorType errorType) {
		return findApis().stream()
			.flatMap(api -> api.pathVariables().entrySet().stream()
				.filter(variable -> variable.getValue() == kind)
				.map(variable -> dynamicTest(label + " " + api.operation() + " " + variable.getKey(), () -> {
					for (String value : values) {
						expectRejected(api.request(Map.of(variable.getKey(), value), ""), errorType, variable.getKey());
					}
				})));
	}

	/**
	 * 등록된 쿼리 매개변수(커서 cursor 제외)마다 만든 쿼리 문자열의 오류와 이름
	 */
	private Stream<DynamicTest> queryCases(String label, Function<QueryParameter, List<String>> queries,
		ErrorType errorType) {
		return findApis().stream()
			.filter(api -> !api.pattern().equals(SEARCH))
			.flatMap(api -> api.queryParameters().values().stream()
				.filter(parameter -> !queries.apply(parameter).isEmpty())
				.map(parameter -> dynamicTest(label + " " + api.operation() + " " + parameter.name(), () -> {
					for (String query : queries.apply(parameter)) {
						expectRejected(api.request(Map.of(), query), errorType, parameter.name());
					}
				})));
	}

	private void expectRejected(AbstractMockHttpServletRequestBuilder<?> request, ErrorType errorType, String field)
		throws Exception {
		MockHttpServletResponse response = perform(request);
		String description = describe(request);
		expectError(response, errorType, description);
		JsonNode data = readBody(response).at("/error/data");
		assertThat(data.isArray()).as(description + " " + response.getContentAsString()).isTrue();
		assertThat(data.size()).as(description + " " + response.getContentAsString()).isEqualTo(1);
		assertThat(data.get(0).at("/field").asString()).as(description).isEqualTo(field);
		expectNoServiceCall();
	}

	/**
	 * 관문을 지난 요청은 그 이름의 형식 오류(C001·C004)가 아니고 서비스까지 감
	 */
	private void expectPassed(AbstractMockHttpServletRequestBuilder<?> request, String field) throws Exception {
		MockHttpServletResponse response = perform(request);
		String description = describe(request) + " " + response.getContentAsString();
		if (response.getStatus() == 400) {
			JsonNode body = readBody(response);
			assertThat(body.at("/error/code").asString()).as(description).isNotIn("C001", "C004");
		}
		assertThat(Stream.of(guardedServices()).anyMatch(service -> !mockingDetails(service).getInvocations()
			.isEmpty())).as(description).isTrue();
	}

	private MockHttpServletResponse perform(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
		clearInvocations(guardedServices());
		return mockMvc.perform(request).andReturn().getResponse();
	}

	private void expectError(MockHttpServletResponse response, ErrorType errorType) throws Exception {
		expectError(response, errorType, "");
	}

	private void expectError(MockHttpServletResponse response, ErrorType errorType, String description)
		throws Exception {
		String message = description + " " + response.getContentAsString();
		assertThat(response.getStatus()).as(message).isEqualTo(errorType.getStatus().value());
		JsonNode body = readBody(response);
		assertThat(body.at("/result").asString()).as(message).isEqualTo("ERROR");
		assertThat(body.at("/error/code").asString()).as(message).isEqualTo(errorType.getCode().name());
	}

	private void expectNoServiceCall() {
		for (Object service : guardedServices()) {
			then(service).shouldHaveNoInteractions();
		}
	}

	private JsonNode readBody(MockHttpServletResponse response) throws Exception {
		String body = response.getContentAsString();
		return body.isEmpty() ? mapper.missingNode() : mapper.readTree(body);
	}

	private static String describe(AbstractMockHttpServletRequestBuilder<?> request) {
		MockHttpServletRequest built = request.buildRequest(new MockServletContext());
		return built.getMethod() + " " + built.getRequestURI()
			+ (built.getQueryString() == null ? "" : "?" + built.getQueryString());
	}

	/**
	 * 관리자 확인 호출을 하는 MemberService와 요청마다 쿼리 수를 기록하는 QueryCountMetricRecorder 밖의 서비스 목
	 */
	private Object[] guardedServices() {
		return Stream.of(MockedServices.class.getAnnotation(MockitoBean.class).types())
			.filter(type -> type != MemberService.class && type != QueryCountMetricRecorder.class)
			.map(context::getBean)
			.toArray();
	}

	private List<Api> findApis() {
		List<Api> apis = new ArrayList<>();
		for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
			Set<String> patterns = entry.getKey().getPatternValues();
			if (patterns.stream().noneMatch(path -> path.startsWith("/api/v1/"))) {
				continue;
			}
			RequestMethod method = entry.getKey().getMethodsCondition().getMethods().iterator().next();
			apis.add(Api.of(method.asHttpMethod(), patterns.iterator().next(), entry.getValue()));
		}
		apis.sort(Comparator.comparing(Api::operation));
		return apis;
	}

	private static String validValue(PathKind kind) {
		return switch (kind) {
			case ID -> "1";
			case UUID -> UUID_VALUE;
			case COMMON_CODE -> "AMENITY_TYPE";
			case PAYMENT_KEY -> "tgen_docs_payment_key";
		};
	}

	/**
	 * 테스트가 이름과 형으로 정한 경로 변수의 종류(관문 구현과 독립한 기대값)
	 */
	private static PathKind classifyPathVariable(String name, Class<?> type) {
		if (type == Long.class || type == long.class) {
			return PathKind.ID;
		}
		return switch (name) {
			case "reservationUid", "operationId", "orderId" -> PathKind.UUID;
			case "group", "groupCode", "code" -> PathKind.COMMON_CODE;
			case "paymentKey" -> PathKind.PAYMENT_KEY;
			default -> throw new IllegalStateException("Unclassified path variable " + name);
		};
	}

	private enum PathKind {
		ID,
		UUID,
		COMMON_CODE,
		PAYMENT_KEY
	}

	private enum QueryKind {
		ID,
		INTEGER,
		ENUM,
		TEXT
	}

	private record QueryParameter(String name, QueryKind kind, String validValue) {
	}

	private record MethodCase(HttpMethod method, String path, String allowed) {
	}

	private record OrderCase(String label, HttpMethod method, String path, MediaType contentType, String body,
		ErrorType errorType, String field) {
	}

	private record Api(String operation, HttpMethod method, String pattern, HandlerMethod handler,
		Map<String, PathKind> pathVariables, Map<String, QueryParameter> queryParameters, List<String> headers,
		boolean jsonBody, boolean multipart) {

		static Api of(HttpMethod method, String pattern, HandlerMethod handler) {
			Map<String, PathKind> pathVariables = new LinkedHashMap<>();
			Map<String, QueryParameter> queryParameters = new LinkedHashMap<>();
			List<String> headers = new ArrayList<>();
			boolean jsonBody = false;
			boolean multipart = false;
			for (MethodParameter parameter : handler.getMethodParameters()) {
				parameter.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
				PathVariable path = parameter.getParameterAnnotation(PathVariable.class);
				RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
				RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
				CursorParam cursor = parameter.getParameterAnnotation(CursorParam.class);
				if (path != null) {
					String name = nameOf(path.name(), parameter);
					pathVariables.put(name, classifyPathVariable(name, parameter.getParameterType()));
				} else if (MultipartResolutionDelegate.isMultipartArgument(parameter)) {
					multipart = true;
				} else if (query != null) {
					String name = nameOf(query.name(), parameter);
					queryParameters.put(name, classifyQuery(name, parameter.getParameterType()));
				} else if (cursor != null) {
					queryParameters.put(cursor.sizeParam(),
						new QueryParameter(cursor.sizeParam(), QueryKind.INTEGER, "10"));
				} else if (header != null && header.required()) {
					headers.add(nameOf(header.name(), parameter));
				} else if (parameter.hasParameterAnnotation(RequestBody.class)) {
					jsonBody = true;
				}
			}
			return new Api(method + " " + pattern, method, pattern, handler, pathVariables, queryParameters, headers,
				jsonBody, multipart);
		}

		private static QueryParameter classifyQuery(String name, Class<?> type) {
			if (type == Long.class || type == long.class) {
				return new QueryParameter(name, QueryKind.ID, "1");
			}
			if (type == Integer.class || type == int.class) {
				return new QueryParameter(name, QueryKind.INTEGER, "10");
			}
			if (type.isEnum()) {
				return new QueryParameter(name, QueryKind.ENUM, ((Enum<?>)type.getEnumConstants()[0]).name());
			}
			return new QueryParameter(name, QueryKind.TEXT, "x");
		}

		private static String nameOf(String declared, MethodParameter parameter) {
			return declared.isEmpty() ? parameter.getParameterName() : declared;
		}

		/**
		 * 경로 변수를 바꿀 값(없으면 형식에 맞는 값)으로 채우고 쿼리 문자열을 붙인 요청
		 * 값은 이미 인코딩한 원문 그대로 URI에 넣음
		 */
		AbstractMockHttpServletRequestBuilder<?> request(Map<String, String> overrides, String query) {
			String path = Arrays.stream(pattern.split("/", -1))
				.map(segment -> segment.startsWith("{") && segment.endsWith("}")
					? overrides.getOrDefault(segment.substring(1, segment.length() - 1),
						validValue(pathVariables.get(segment.substring(1, segment.length() - 1))))
					: segment)
				.collect(Collectors.joining("/"));
			URI uri = URI.create(query.isEmpty() ? path : path + "?" + query);
			AbstractMockHttpServletRequestBuilder<?> request;
			if (multipart) {
				request = MockMvcRequestBuilders.multipart(method, uri)
					.file(new MockMultipartFile("images", "a.png", MediaType.IMAGE_PNG_VALUE, new byte[] {1}));
			} else {
				request = MockMvcRequestBuilders.request(method, uri);
				if (jsonBody) {
					request.contentType(MediaType.APPLICATION_JSON).content("{}");
				}
			}
			headers.forEach(header -> request.header(header, "documentation-0001"));
			return request.cookie(SESSION);
		}
	}
}
