package kr.kro.airbob.core.api.controller;

import static java.util.function.Predicate.isEqual;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockPart;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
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
import kr.kro.airbob.core.domain.review.ReviewSortType;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.monitoring.QueryCountMetricRecorder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 입력 관문(405·경로·쿼리·헤더·미디어 타입·본문 없는 API의 본문·파트 이름) 계약의 표 검사
 * 모든 /api/v1 핸들러를 돌며 경로 변수·쿼리 매개변수·헤더·본문 종류마다 같은 거절을 실제 MVC 요청(서비스는 목)으로 확인
 * 형식 판정은 서비스 전에 끝나 DB 없이 확인할 수 있고 같은 규칙을 모든 API에 걸어야 해서 이 층
 * 거절한 요청이 서비스까지 가지 않았는지도 확인
 * 검색(GET /search/accommodations)의 쿼리 규칙은 PR7, 커서 cursor의 빈 값·중복·형식은 PR6이라 제외
 * MockMvc의 multipart 요청은 실제 본문이 없어 multipart 해석(크기·깨짐)과 chunked 본문은 InputParsingHttpTest
 */
@DisplayName("입력 관문 계약 테스트")
class InputGateContractTest extends ControllerDocsTest {

	private static final String UUID_VALUE = "00000000-0000-0000-0000-000000000001";
	private static final String SEARCH = "/api/v1/search/accommodations";
	private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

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
		return Stream.of("/api/v1/accommodations;x=1/1", "/api/v1;x=1/members/wishlists", SEARCH + ";x=1")
			.map(path -> dynamicTest("고정 조각 ; " + path, () -> {
				// 공개 검색은 세션 없이 보내 세션 필터도 ; 매개변수를 뗀 경로로 공개 판정하는지 확인
				AbstractMockHttpServletRequestBuilder<?> request = MockMvcRequestBuilders.request(HttpMethod.GET,
					URI.create(path));
				MockHttpServletResponse response = perform(path.startsWith(SEARCH) ? request : request.cookie(SESSION));
				expectError(response, ErrorType.INVALID_TYPE_VALUE);
				assertThat(readBody(response).at("/error/data").isNull()).isTrue();
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("관문을 지나는 경계 경로 값(앞자리 0, 64비트 최댓값, 대문자 UUID, 소문자 공통 코드, 50자 코드, 200자 결제 키)은 읽은 값으로 서비스에 넘어간다")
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
					() -> expectPassed(api.request(Map.of(variable.getKey(), value), ""),
						isEqual(readPathValue(variable.getValue(), value)))))));
	}

	@TestFactory
	@DisplayName("관문을 지나는 경계 쿼리 값(앞자리 0, 64비트 최댓값, 정의된 enum 이름)은 읽은 값으로 서비스에 넘어간다")
	Stream<DynamicTest> passesBoundaryQueryValues() {
		return findApis().stream()
			.filter(api -> !api.pattern().equals(SEARCH))
			.flatMap(api -> api.queryParameters().values().stream()
				.flatMap(parameter -> acceptedQueryValues(parameter).entrySet().stream().map(accepted -> dynamicTest(
					"쿼리 경계 통과 " + api.operation() + " " + parameter.name() + "=" + accepted.getKey(),
					() -> expectPassed(api.request(Map.of(), api.query(parameter.name(), accepted.getKey())),
						accepted.getValue())))));
	}

	@TestFactory
	@DisplayName("이름이 빈 쿼리 조각(=x)은 쿼리 문자열을 읽지 못한 것과 같은 400(C004)이고 error.data는 null이다")
	Stream<DynamicTest> rejectsQueryPiecesWithoutName() {
		return findApis().stream()
			.filter(api -> !api.pattern().equals(SEARCH))
			.map(api -> dynamicTest("이름 없는 쿼리 " + api.operation(), () -> {
				MockHttpServletResponse response = perform(api.request(Map.of(), "x2=1&=x"));
				expectError(response, ErrorType.INVALID_TYPE_VALUE);
				assertThat(readBody(response).at("/error/data").isNull()).isTrue();
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("세션 없는 요청은 경로 표기와 관계없이 공개 API만 통과한다: 공개 API는 고정 조각의 ;면 400(C004), 퍼센트 인코딩이면 원래 경로와 같은 핸들러이고 나머지 API는 401(M004)이다")
	Stream<DynamicTest> keepsPublicJudgementAcrossPathNotations() {
		// 공개 API는 서비스까지 가야 같은 핸들러인지 서비스 호출로 확인할 수 있어 본문을 받는 둘은 유효한 본문을 보냄
		Map<String, String> publicOperations = Map.of(
			"POST /api/v1/auth/login", "{\"email\":\"guest@example.com\",\"password\":\"password-0001\"}",
			"POST /api/v1/members",
			"{\"nickname\":\"guest\",\"email\":\"guest@example.com\",\"password\":\"password-0001\"}",
			"GET /api/v1/accommodations/{accommodationId}", "",
			"GET /api/v1/accommodations/{accommodationId}/availability", "",
			"GET /api/v1/accommodations/{accommodationId}/reviews", "",
			"GET " + SEARCH, "",
			"GET /api/v1/common-codes/{group}", "");
		return findApis().stream()
			.flatMap(api -> Stream.of("", ";x=1", "%").map(notation -> dynamicTest(
				"비로그인 " + api.operation() + " " + (notation.isEmpty() ? "그대로" : notation), () -> {
					String path = api.path(notation);
					String body = publicOperations.get(api.operation());
					// 공개 API가 서비스까지 가면 목이 값을 돌려주지 않아 500이 되므로 업무 오류(404 R000)로 끝나게 함
					stubGuardedServicesToFail();
					AnonymousResult result = performAnonymously(api.method(), path, body);
					MockHttpServletResponse response = result.response();
					if (body == null) {
						expectError(response, ErrorType.UNAUTHORIZED_ACCESS, path);
						assertThat(result.serviceCalls()).as(path).isEmpty();
					} else if (notation.equals(";x=1")) {
						expectError(response, ErrorType.INVALID_TYPE_VALUE, path);
						assertThat(readBody(response).at("/error/data").isNull()).as(path).isTrue();
						assertThat(result.serviceCalls()).as(path).isEmpty();
					} else {
						AnonymousResult original = performAnonymously(api.method(), api.path(""), body);
						assertThat(response.getStatus()).as(path).isNotEqualTo(401).isLessThan(500);
						assertThat(result.handler()).as(path).isEqualTo(api.handler().getMethod());
						assertThat(result.serviceCalls()).as(path).isNotEmpty().isEqualTo(original.serviceCalls());
					}
				})));
	}

	@TestFactory
	@DisplayName("고정 조각의 ;와 경로 변수의 형식 오류가 겹치면 이름 있는 C004 항목만 담고, 0 이하 ID(C001)만 겹치면 error.data는 null이다")
	Stream<DynamicTest> rejectsLiteralMatrixParametersWithVariableErrors() {
		return Stream.of(
			dynamicTest("고정 조각 ;와 숫자 형식 오류", () -> expectRejected(
				MockMvcRequestBuilders.get(URI.create("/api/v1/accommodations;x=1/abc")).cookie(SESSION),
				ErrorType.INVALID_TYPE_VALUE, "accommodationId")),
			dynamicTest("고정 조각 ;와 0 이하 ID", () -> {
				MockHttpServletResponse response = perform(
					MockMvcRequestBuilders.get(URI.create("/api/v1/accommodations;x=1/0")).cookie(SESSION));
				expectError(response, ErrorType.INVALID_TYPE_VALUE);
				assertThat(readBody(response).at("/error/data").isNull()).isTrue();
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("모든 API(검색 제외)는 등록되지 않은 쿼리 이름을 400(C001)과 그 이름으로 거절한다")
	Stream<DynamicTest> rejectsUnregisteredQueryNames() {
		return findApis().stream()
			.filter(api -> !api.pattern().equals(SEARCH))
			.map(api -> dynamicTest("미등록 쿼리 " + api.operation(),
				() -> expectRejected(api.request(Map.of(), api.queryWith(null, "x2_unknown=1")),
					ErrorType.INVALID_INPUT_VALUE, "x2_unknown")));
	}

	@TestFactory
	@DisplayName("회원 ID 쿼리(memberId 등)도 무시하지 않고 등록되지 않은 이름으로 400(C001)이다")
	Stream<DynamicTest> rejectsMemberIdQueries() {
		return findApis().stream()
			.filter(api -> !api.pattern().equals(SEARCH))
			.flatMap(api -> Stream.of("memberId", "hostId", "member_id").map(name -> dynamicTest(
				"회원 ID 쿼리 " + api.operation() + " " + name,
				() -> expectRejected(api.request(Map.of(), api.queryWith(null, name + "=2")),
					ErrorType.INVALID_INPUT_VALUE, name))));
	}

	@TestFactory
	@DisplayName("예약 목록의 filter_type은 아직 등록되지 않은 이름이라 400(C001)이다")
	Stream<DynamicTest> rejectsSnakeCaseFilterName() {
		return findApis().stream()
			.filter(api -> api.queryParameters().containsKey("filterType"))
			.map(api -> dynamicTest("filter_type " + api.operation(),
				() -> expectRejected(api.request(Map.of(), api.queryWith(null, "filter_type=PAST")),
					ErrorType.INVALID_INPUT_VALUE, "filter_type")));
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
	@DisplayName("필수 쿼리 누락과 커서 size·limit 범위 밖은 쿼리 단계라 본문 없는 API의 본문보다 먼저 400(C001)이고 같은 단계의 다른 C001 항목과 field 오름차순으로 함께 담는다")
	Stream<DynamicTest> rejectsMissingAndOutOfRangeQueriesInTheQueryStage() {
		String membership = "/api/v1/members/wishlists/membership";
		String reviews = "/api/v1/accommodations/1/reviews";
		String manualReview = "/api/v1/admin/payment-operations/manual-review";
		return Stream.of(
			new QueryStageCase("필수 쿼리 누락", membership, List.of(ErrorField.ofMissing("accommodationId"))),
			new QueryStageCase("size 하한 밖", reviews + "?size=0", List.of(ErrorField.ofOutOfRange("size", 1, 50))),
			new QueryStageCase("size 상한 밖", "/api/v1/members/wishlists?size=51",
				List.of(ErrorField.ofOutOfRange("size", 1, 50))),
			new QueryStageCase("limit 하한 밖", manualReview + "?limit=0",
				List.of(ErrorField.ofOutOfRange("limit", 1, 100))),
			new QueryStageCase("limit 상한 밖", manualReview + "?limit=101",
				List.of(ErrorField.ofOutOfRange("limit", 1, 100))),
			new QueryStageCase("누락과 등록되지 않은 이름", membership + "?x2_unknown=1",
				List.of(ErrorField.ofMissing("accommodationId"), ErrorField.ofUnknownParameter("x2_unknown"))),
			new QueryStageCase("범위와 0 이하 ID", "/api/v1/members/wishlists?size=51&accommodationId=0",
				List.of(ErrorField.ofNotPositive("accommodationId"), ErrorField.ofOutOfRange("size", 1, 50))))
			.map(target -> dynamicTest("쿼리 단계 " + target.label(), () -> {
				MockHttpServletResponse response = perform(MockMvcRequestBuilders.get(URI.create(target.path()))
					.cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("{}"));
				expectError(response, ErrorType.INVALID_INPUT_VALUE, target.label());
				assertThat(readBody(response).at("/error/data")).as(target.label())
					.isEqualTo(mapper.valueToTree(target.fields()));
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("쿼리 단계에 형식 오류(C004)가 있으면 필수 쿼리 누락·범위 밖(C001)은 담지 않고 C004 항목만 담는다")
	Stream<DynamicTest> answersOnlyUnreadableQueriesWithMissingOrOutOfRange() {
		return Stream.of(
			new QueryStageCase("누락과 형식 오류", "/api/v1/members/wishlists/membership?wishlistId=abc",
				List.of(ErrorField.ofTypeMismatch("wishlistId", Long.class))),
			new QueryStageCase("범위와 형식 오류", "/api/v1/accommodations/1/reviews?size=0&sortType=bad",
				List.of(ErrorField.ofTypeMismatch("sortType", ReviewSortType.class))))
			.map(target -> dynamicTest("C004 우선 " + target.label(), () -> {
				MockHttpServletResponse response = perform(
					MockMvcRequestBuilders.get(URI.create(target.path())).cookie(SESSION));
				expectError(response, ErrorType.INVALID_TYPE_VALUE, target.label());
				assertThat(readBody(response).at("/error/data")).as(target.label())
					.isEqualTo(mapper.valueToTree(target.fields()));
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("고정 경로 이름에 지원하지 않는 메서드(사전 요청이 아닌 OPTIONS 포함)는 변수 경로로 해석하지 않고 405(C002)와 그 고정 경로의 Allow다")
	Stream<DynamicTest> rejectsUnsupportedMethodsOnFixedPathNames() {
		String membership = "/api/v1/members/wishlists/membership";
		String confirm = "/api/v1/payments/confirm";
		return Stream.of(
			new MethodCase(HttpMethod.PATCH, membership, Set.of("GET", "HEAD")),
			new MethodCase(HttpMethod.DELETE, membership, Set.of("GET", "HEAD")),
			new MethodCase(HttpMethod.POST, membership, Set.of("GET", "HEAD")),
			new MethodCase(HttpMethod.PUT, membership, Set.of("GET", "HEAD")),
			new MethodCase(HttpMethod.OPTIONS, membership, Set.of("GET", "HEAD")),
			new MethodCase(HttpMethod.GET, confirm, Set.of("POST")),
			new MethodCase(HttpMethod.HEAD, confirm, Set.of("POST")),
			new MethodCase(HttpMethod.PUT, confirm, Set.of("POST")),
			new MethodCase(HttpMethod.OPTIONS, confirm, Set.of("POST")),
			new MethodCase(HttpMethod.OPTIONS, "/api/v1/members/wishlists", Set.of("GET", "HEAD", "POST")),
			new MethodCase(HttpMethod.PUT, "/api/v1/members/wishlists/1", Set.of("PATCH", "DELETE")))
			.map(target -> dynamicTest("고정 경로 405 " + target.method() + " " + target.path(), () -> {
				MockHttpServletResponse response = perform(MockMvcRequestBuilders.request(target.method(),
					URI.create(target.path())).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("{}"));
				assertThat(response.getStatus()).isEqualTo(405);
				if (target.method() != HttpMethod.HEAD) {
					assertThat(readBody(response).at("/error/code").asString()).isEqualTo("C002");
				}
				assertThat(readAllow(response)).isEqualTo(target.allowed());
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("공개 경로에 세션 없이 지원하지 않는 메서드(사전 요청이 아닌 OPTIONS, 표기를 바꾼 경로 포함)를 보내면 401이 아니라 405(C002)와 그 경로의 Allow다")
	Stream<DynamicTest> answersUnsupportedMethodsOnPublicPathsWithoutSession() {
		Set<String> detail = Set.of("GET", "HEAD", "PATCH", "DELETE");
		Set<String> reviews = Set.of("GET", "HEAD", "POST");
		Set<String> readOnly = Set.of("GET", "HEAD");
		return Stream.of(
			new MethodCase(HttpMethod.PUT, "/api/v1/accommodations/1", detail),
			new MethodCase(HttpMethod.OPTIONS, "/api/v1/accommodations/1", detail),
			new MethodCase(HttpMethod.PUT, "/api/v1/accommodations/1/availability", readOnly),
			new MethodCase(HttpMethod.POST, "/api/v1/accommodations/1/availability", readOnly),
			new MethodCase(HttpMethod.OPTIONS, "/api/v1/accommodations/1/availability", readOnly),
			new MethodCase(HttpMethod.PUT, "/api/v1/accommodations/1/reviews", reviews),
			new MethodCase(HttpMethod.DELETE, "/api/v1/accommodations/1/reviews", reviews),
			new MethodCase(HttpMethod.OPTIONS, "/api/v1/accommodations/1/reviews", reviews),
			new MethodCase(HttpMethod.PUT, SEARCH, readOnly),
			new MethodCase(HttpMethod.POST, SEARCH, readOnly),
			new MethodCase(HttpMethod.OPTIONS, SEARCH, readOnly),
			new MethodCase(HttpMethod.PUT, "/api/v1/%73earch/accommodations", readOnly),
			new MethodCase(HttpMethod.PUT, "/api/v1/common-codes/AMENITY_TYPE", readOnly),
			new MethodCase(HttpMethod.POST, "/api/v1/common-codes/AMENITY_TYPE", readOnly),
			new MethodCase(HttpMethod.OPTIONS, "/api/v1/common-codes/AMENITY_TYPE", readOnly))
			.map(target -> dynamicTest("공개 경로 405 " + target.method() + " " + target.path(), () -> {
				MockHttpServletResponse response = perform(
					MockMvcRequestBuilders.request(target.method(), URI.create(target.path())));
				expectError(response, ErrorType.METHOD_NOT_ALLOWED);
				assertThat(readAllow(response)).isEqualTo(target.allowed());
				expectNoServiceCall();
			}));
	}

	@TestFactory
	@DisplayName("공개 경로라도 같은 경로의 로그인 필수 메서드와 로그인 필수 경로의 OPTIONS는 세션 없으면 405가 아니라 401(M004)이다")
	Stream<DynamicTest> keepsSignInRequiredMethodsOnPublicPaths() {
		return Stream.of(
			new MethodCase(HttpMethod.PATCH, "/api/v1/accommodations/1", Set.of()),
			new MethodCase(HttpMethod.DELETE, "/api/v1/accommodations/1", Set.of()),
			new MethodCase(HttpMethod.POST, "/api/v1/accommodations/1/reviews", Set.of()),
			new MethodCase(HttpMethod.OPTIONS, "/api/v1/members/wishlists", Set.of()),
			new MethodCase(HttpMethod.OPTIONS, "/api/v1/payments/confirm", Set.of()))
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

	@TestFactory
	@DisplayName("헤더 단계가 415·413·본문 해석·필드 검증보다 먼저이고, 경로·쿼리는 본문 없는 API의 본문보다, 415는 413·본문 해석보다 먼저다")
	Stream<DynamicTest> answersHeaderAndBodyStagesInOrder() {
		String oversized = "{}" + " ".repeat(RequestBodyJsonHttpMessageConverter.MAX_BODY_BYTES);
		String reservations = "/api/v1/reservations";
		return Stream.of(
			new StageCase("Idempotency-Key 헤더가 415보다 먼저", HttpMethod.POST, reservations, null,
				MediaType.TEXT_PLAIN_VALUE, "{", ErrorType.INVALID_INPUT_VALUE, IDEMPOTENCY_KEY),
			new StageCase("Idempotency-Key 헤더가 413보다 먼저", HttpMethod.POST, reservations, null,
				MediaType.APPLICATION_JSON_VALUE, oversized, ErrorType.INVALID_INPUT_VALUE, IDEMPOTENCY_KEY),
			new StageCase("Idempotency-Key 헤더가 본문 해석보다 먼저", HttpMethod.POST, reservations, "short",
				MediaType.APPLICATION_JSON_VALUE, "{", ErrorType.INVALID_INPUT_VALUE, IDEMPOTENCY_KEY),
			new StageCase("Idempotency-Key 헤더가 필드 검증보다 먼저", HttpMethod.POST, reservations, "short",
				MediaType.APPLICATION_JSON_VALUE, "{}", ErrorType.INVALID_INPUT_VALUE, IDEMPOTENCY_KEY),
			new StageCase("경로가 본문 없는 API의 본문보다 먼저", HttpMethod.DELETE, "/api/v1/members/wishlists/abc", null,
				MediaType.APPLICATION_JSON_VALUE, "{}", ErrorType.INVALID_TYPE_VALUE, "wishlistId"),
			new StageCase("쿼리가 본문 없는 API의 본문보다 먼저", HttpMethod.GET,
				"/api/v1/members/wishlists/membership?accommodationId=1&x2_unknown=1", null,
				MediaType.APPLICATION_JSON_VALUE, "{}", ErrorType.INVALID_INPUT_VALUE, "x2_unknown"),
			new StageCase("415가 413보다 먼저", HttpMethod.POST, "/api/v1/members/wishlists", null,
				MediaType.TEXT_PLAIN_VALUE, oversized, ErrorType.UNSUPPORTED_MEDIA_TYPE, null),
			new StageCase("415가 본문 해석보다 먼저", HttpMethod.POST, "/api/v1/members/wishlists", null,
				"application/vnd.test+json", "{", ErrorType.UNSUPPORTED_MEDIA_TYPE, null))
			.map(target -> dynamicTest("단계 " + target.label(), () -> {
				AbstractMockHttpServletRequestBuilder<?> request = MockMvcRequestBuilders
					.request(target.method(), URI.create(target.path())).cookie(SESSION)
					.contentType(target.contentType()).content(target.body());
				if (target.idempotencyKey() != null) {
					request.header(IDEMPOTENCY_KEY, target.idempotencyKey());
				}
				if (target.field() != null) {
					expectRejected(request, target.errorType(), target.field());
				} else {
					MockHttpServletResponse response = perform(request);
					expectError(response, target.errorType(), target.label());
					assertThat(readBody(response).at("/error/data").isNull()).as(target.label()).isTrue();
					expectNoServiceCall();
				}
			}));
	}

	@TestFactory
	@DisplayName("JSON 본문 API는 Content-Type이 application/json(매개변수 없음 또는 charset=UTF-8 하나)이 아니면(없음, +json, 다른 charset, 다른 매개변수, 두 번 온 charset, 값 없는 charset, 닫히지 않은 따옴표, = 주변 공백, 폼, multipart 포함) 본문을 읽지 않고 415(C011)다")
	Stream<DynamicTest> rejectsNonJsonContentTypesOnJsonBodyApis() {
		List<String> contentTypes = Arrays.asList(null, MediaType.TEXT_PLAIN_VALUE, "application/vnd.test+json",
			"application/json; charset=ISO-8859-1", "application/json; charset=EUC-KR",
			"application/json; charset=UTF-16", "application/json; version=1",
			"application/json; charset=UTF-8; version=1", "application/json; charset=ISO-8859-1; charset=UTF-8",
			"application/json; charset=UTF-8; charset=ISO-8859-1", "application/json; charset=UTF-8; charset=utf-8",
			"application/json; charset", "application/json; charset=UTF-8; charset",
			"application/json; charset=UTF-8; version=\"a\\\\\"", "application/json; \"charset",
			"application/json; charset = UTF-8",
			MediaType.APPLICATION_FORM_URLENCODED_VALUE, "multipart/form-data; boundary=x", "application/*");
		return findApis().stream()
			.filter(Api::jsonBody)
			.flatMap(api -> contentTypes.stream().map(contentType -> dynamicTest(
				"JSON 415 " + api.operation() + " " + contentType, () -> {
					MockHttpServletResponse response = perform(api.requestWithBody(contentType, "{}"));
					expectError(response, ErrorType.UNSUPPORTED_MEDIA_TYPE, api.operation() + " " + contentType);
					assertThat(readBody(response).at("/error/data").isNull()).isTrue();
					expectNoServiceCall();
				})));
	}

	@TestFactory
	@DisplayName("JSON 본문 API는 application/json의 매개변수 없음(빈 매개변수 자리 포함)·charset=UTF-8 하나(이름·값의 대소문자, 값의 따옴표 무관)를 받아 본문을 읽는다")
	Stream<DynamicTest> acceptsUtf8JsonContentTypes() {
		List<String> contentTypes = List.of(MediaType.APPLICATION_JSON_VALUE, "application/json;charset=UTF-8",
			"application/json; charset=utf-8", "Application/JSON; charset=\"UTF-8\"",
			"application/json; Charset=UTF-8", "application/json;");
		return findApis().stream()
			.filter(Api::jsonBody)
			.flatMap(api -> contentTypes.stream().map(contentType -> dynamicTest(
				"JSON 통과 " + api.operation() + " " + contentType, () -> {
					// 빈 객체는 본문 해석 뒤의 단계(필드 검증 등)에서 거절되므로 415가 아니고 본문을 읽었다는 것만 확인
					// 필드 검증을 지나 서비스에 닿으면 404로 끝나게 함(목의 null 반환으로 응답 변환이 실패하지 않도록)
					stubGuardedServicesToFail();
					MockHttpServletResponse response = perform(api.requestWithBody(contentType, "{}"));
					assertThat(response.getStatus()).as(api.operation() + " " + contentType + " "
						+ response.getContentAsString()).isNotEqualTo(415).isLessThan(500);
				})));
	}

	@TestFactory
	@DisplayName("본문 없는 API에 1바이트 이상의 본문을 보내면 Content-Type과 관계없이 처리하지 않고 400(C001)이며 error.data는 null이다")
	Stream<DynamicTest> rejectsBodiesOnBodylessApis() {
		Map<String, String> bodies = new LinkedHashMap<>();
		bodies.put(MediaType.APPLICATION_JSON_VALUE, "{}");
		bodies.put(MediaType.APPLICATION_JSON_VALUE + " ", "{\"hostId\":2}");
		bodies.put(MediaType.TEXT_PLAIN_VALUE, "x");
		bodies.put(MediaType.APPLICATION_FORM_URLENCODED_VALUE, "accommodationId=1");
		bodies.put("", " ");
		return findApis().stream()
			.filter(api -> !api.jsonBody() && !api.multipart())
			.map(api -> dynamicTest("본문 없는 API의 본문 " + api.operation(), () -> {
				for (Map.Entry<String, String> body : bodies.entrySet()) {
					String contentType = body.getKey().isBlank() ? null : body.getKey().trim();
					MockHttpServletResponse response = perform(api.requestWithBody(contentType, body.getValue()));
					String description = api.operation() + " " + contentType + " " + body.getValue();
					expectError(response, ErrorType.INVALID_INPUT_VALUE, description);
					assertThat(readBody(response).at("/error/data").isNull()).as(description).isTrue();
					expectNoServiceCall();
				}
			}));
	}

	@TestFactory
	@DisplayName("본문 없는 API는 본문 길이가 0이면 Content-Type이 무엇이든(없음 포함) 본문이 없는 요청과 같은 결과다")
	Stream<DynamicTest> passesEmptyBodiesOnBodylessApis() {
		List<String> contentTypes = List.of(MediaType.APPLICATION_JSON_VALUE, MediaType.TEXT_PLAIN_VALUE,
			"multipart/form-data; boundary=x", "not a media type");
		return findApis().stream()
			.filter(api -> !api.jsonBody() && !api.multipart())
			.map(api -> dynamicTest("본문 없는 API의 빈 본문 " + api.operation(), () -> {
				// 서비스까지 가면 업무 오류(404 R000)로 끝나게 해 본문이 없는 요청과 결과를 비교
				stubGuardedServicesToFail();
				MockHttpServletResponse expected = perform(api.request(Map.of(), api.validQuery()));
				List<AbstractMockHttpServletRequestBuilder<?>> requests = new ArrayList<>();
				requests.add(api.requestWithBody(null, ""));
				contentTypes.forEach(contentType -> requests.add(api.requestWithBody(contentType, "")));
				for (AbstractMockHttpServletRequestBuilder<?> request : requests) {
					MockHttpServletResponse response = perform(request);
					assertThat(response.getStatus()).as(api.operation() + " " + response.getContentAsString())
						.isEqualTo(expected.getStatus());
					assertThat(readBody(response).at("/error")).isEqualTo(readBody(expected).at("/error"));
				}
			}));
	}

	@TestFactory
	@DisplayName("Idempotency-Key가 없거나 두 번 오거나 8~128자의 영문자·숫자·.·_·:·- 조합이 아니면(빈 값 포함) 본문을 읽기 전에 400(C001)과 그 이름, 값 없는 사유다")
	Stream<DynamicTest> rejectsInvalidIdempotencyKeys() {
		Map<String, List<String>> cases = new LinkedHashMap<>();
		cases.put("없음", List.of());
		cases.put("빈 값", List.of(""));
		cases.put("7자", List.of("abcdefg"));
		cases.put("129자", List.of("k".repeat(129)));
		cases.put("슬래시", List.of("checkout/0001"));
		cases.put("공백", List.of("checkout 0001"));
		cases.put("더하기", List.of("checkout+0001"));
		cases.put("쉼표", List.of("checkout-0001,checkout-0002"));
		cases.put("한글", List.of("체크아웃-00000001"));
		cases.put("서로 다른 두 값", List.of("checkout-0001", "checkout-0002"));
		cases.put("같은 두 값", List.of("checkout-0001", "checkout-0001"));
		return findApis().stream()
			.filter(api -> api.headers().contains(IDEMPOTENCY_KEY))
			.flatMap(api -> cases.entrySet().stream().map(target -> dynamicTest(
				"Idempotency-Key " + target.getKey() + " " + api.operation(), () -> {
					AbstractMockHttpServletRequestBuilder<?> request = api.requestWithBody(
						MediaType.APPLICATION_JSON_VALUE, "{\"quote_uid\":\"" + UUID_VALUE + "\"}");
					MockHttpServletResponse response = perform(withoutDefaultHeader(request, target.getValue()));
					expectError(response, ErrorType.INVALID_INPUT_VALUE, target.getKey());
					JsonNode data = readBody(response).at("/error/data");
					assertThat(data.size()).as(target.getKey()).isEqualTo(1);
					assertThat(data.get(0).at("/field").asString()).isEqualTo(IDEMPOTENCY_KEY);
					assertThat(data.get(0).at("/reason").asString()).isNotBlank();
					String body = response.getContentAsString(StandardCharsets.UTF_8);
					target.getValue().stream().filter(value -> !value.isEmpty())
						.forEach(value -> assertThat(body).as(target.getKey()).doesNotContain(value));
					expectNoServiceCall();
				})));
	}

	@TestFactory
	@DisplayName("Idempotency-Key는 8자·128자와 허용 문자 전부(대소문자 구분)를 받아 그 값 그대로 서비스에 넘긴다")
	Stream<DynamicTest> passesValidIdempotencyKeys() {
		return findApis().stream()
			.filter(api -> api.headers().contains(IDEMPOTENCY_KEY))
			.flatMap(api -> Stream.of("checkout", "k".repeat(128), "Aa0._:-Zz9", "CHECKOUT-0001")
				.map(key -> dynamicTest("Idempotency-Key 통과 " + key.length() + "자 " + api.operation(), () -> {
					AbstractMockHttpServletRequestBuilder<?> request = api.requestWithBody(
						MediaType.APPLICATION_JSON_VALUE, "{\"quote_uid\":\"" + UUID_VALUE + "\"}");
					expectPassed(withoutDefaultHeader(request, List.of(key)), isEqual(key));
				})));
	}

	@TestFactory
	@DisplayName("이미지 업로드는 images 밖 이름의 파일·텍스트 파트(회원 ID 포함), 텍스트 값인 images 파트, 빠진 images 파트를 서비스 호출 없이 400(C001)과 그 이름으로 모두 거절한다")
	Stream<DynamicTest> rejectsUnregisteredParts() {
		return findApis().stream()
			.filter(Api::multipart)
			.flatMap(api -> Stream.of(
				dynamicTest("파일 파트 이름 " + api.operation(), () -> expectPartsRejected(
					api.multipartRequest().file(png("images")).file(png("file")), "file")),
				dynamicTest("텍스트 파트 이름 " + api.operation(), () -> expectPartsRejected(
					api.multipartRequest().file(png("images")).part(new MockPart("memberId", "2".getBytes())),
					"memberId")),
				dynamicTest("텍스트 images " + api.operation(), () -> expectPartsRejected(
					api.multipartRequest().part(new MockPart("images", "abc".getBytes())), "images")),
				dynamicTest("여러 이름 " + api.operation(), () -> expectPartsRejected(
					api.multipartRequest().file(png("images")).file(png("photos"))
						.part(new MockPart("hostId", "2".getBytes())),
					"hostId", "photos")),
				dynamicTest("images 없이 다른 파일만 " + api.operation(), () -> expectPartsRejected(
					api.multipartRequest().file(png("file")), "file", "images")),
				dynamicTest("파트 없음 " + api.operation(), () -> expectPartsRejected(api.multipartRequest(),
					"images"))));
	}

	@TestFactory
	@DisplayName("이미지 업로드는 images 파일 파트만 있으면 파트 수와 관계없이 모든 파일을 서비스에 넘긴다")
	Stream<DynamicTest> passesImageParts() {
		return findApis().stream()
			.filter(Api::multipart)
			.map(api -> dynamicTest("images 파트 " + api.operation(), () -> expectPassed(
				api.multipartRequest().file(png("images")).file(png("images")),
				argument -> argument instanceof List<?> files && files.size() == 2)));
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
						expectRejected(api.request(Map.of(), api.queryWith(parameter.name(), query)), errorType,
							parameter.name());
					}
				})));
	}

	/**
	 * 파트 이름 위반이 400(C001)이고 error.data에 그 이름들이 field 오름차순으로 한 항목씩 담겼는지 확인
	 */
	private void expectPartsRejected(AbstractMockHttpServletRequestBuilder<?> request, String... fields)
		throws Exception {
		MockHttpServletResponse response = perform(request);
		String description = describe(request) + " " + response.getContentAsString();
		expectError(response, ErrorType.INVALID_INPUT_VALUE, description);
		JsonNode data = readBody(response).at("/error/data");
		assertThat(data.isArray()).as(description).isTrue();
		List<String> names = new ArrayList<>();
		data.forEach(item -> names.add(item.at("/field").asString()));
		assertThat(names).as(description).containsExactly(fields);
		expectNoServiceCall();
	}

	// 기본으로 채운 Idempotency-Key를 지우고 사례의 값만 남긴 요청(값이 없으면 헤더 없음)
	private static AbstractMockHttpServletRequestBuilder<?> withoutDefaultHeader(
		AbstractMockHttpServletRequestBuilder<?> request, List<String> values) {
		return request.with(built -> {
			built.removeHeader(IDEMPOTENCY_KEY);
			values.forEach(value -> built.addHeader(IDEMPOTENCY_KEY, value));
			return built;
		});
	}

	private static MockMultipartFile png(String name) {
		return new MockMultipartFile(name, "a.png", MediaType.IMAGE_PNG_VALUE, new byte[] {1});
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
	 * 관문을 지난 요청이 읽은 값을 서비스에 넘기는지 확인
	 * 서비스 목의 모든 메서드가 업무 오류(404 R000)를 던지게 해, 응답이 그 오류이고 5xx가 아니며
	 * 서비스가 받은 인자 중 하나가 기대한 값인지 봄
	 */
	private void expectPassed(AbstractMockHttpServletRequestBuilder<?> request, Predicate<Object> expected)
		throws Exception {
		stubGuardedServicesToFail();
		MockHttpServletResponse response = perform(request);
		String description = describe(request) + " " + response.getContentAsString();
		expectError(response, ErrorType.RESOURCE_NOT_FOUND, description);
		List<Object> arguments = Stream.of(guardedServices())
			.flatMap(service -> mockingDetails(service).getInvocations().stream())
			.flatMap(invocation -> Arrays.stream(invocation.getArguments()))
			.toList();
		assertThat(arguments).as(description).anyMatch(expected);
	}

	/**
	 * 서비스 목의 모든 공개 메서드가 인자와 관계없이 업무 오류(404 R000)를 던지게 함
	 * 목이 값을 돌려주지 않아 컨트롤러가 응답을 만들다 실패하는 대신 의도한 업무 오류로 끝나게 하려는 것
	 */
	private void stubGuardedServicesToFail() throws ReflectiveOperationException {
		for (Object service : guardedServices()) {
			for (Method method : service.getClass().getMethods()) {
				if (method.getDeclaringClass() == Object.class || Modifier.isStatic(method.getModifiers())
					|| method.isBridge() || method.isSynthetic()) {
					continue;
				}
				Object stubbing = willThrow(new CoreException(ErrorType.RESOURCE_NOT_FOUND)).given(service);
				Object[] matchers = Arrays.stream(method.getParameterTypes())
					.map(type -> type.isPrimitive() ? ArgumentMatchers.any(type) : ArgumentMatchers.any())
					.toArray();
				method.invoke(stubbing, matchers);
			}
		}
	}

	/**
	 * 경로 값을 컨트롤러가 서비스에 넘길 값으로 읽음(숫자 ID는 Long, UUID, 공통 코드는 대문자)
	 */
	private static Object readPathValue(PathKind kind, String value) {
		return switch (kind) {
			case ID -> Long.parseLong(value);
			case UUID -> java.util.UUID.fromString(value);
			case COMMON_CODE -> value.toUpperCase(Locale.ROOT);
			case PAYMENT_KEY -> value;
		};
	}

	/**
	 * 쿼리 매개변수의 경계 값과 서비스가 받을 값의 판정
	 * 커서 size는 커서 요청 객체의 size(), 그 밖은 같은 값
	 * 값이 빠져 기본값(커서 size 20, limit 50)으로 읽혀도 통과하지 않도록 기본값과 다른 값
	 */
	private static Map<String, Predicate<Object>> acceptedQueryValues(QueryParameter parameter) {
		return switch (parameter.kind()) {
			case ID -> Map.of("0101", isEqual(101L), "9223372036854775807", isEqual(Long.MAX_VALUE));
			case INTEGER -> parameter.name().equals("size")
				? Map.of("007", argument -> hasSize(argument, 7))
				: Map.of("0037", isEqual(37));
			case ENUM -> Arrays.stream(parameter.enumType().getEnumConstants())
				.collect(Collectors.toMap(constant -> ((Enum<?>)constant).name(), Predicate::isEqual));
			case TEXT -> Map.of();
		};
	}

	private static boolean hasSize(Object argument, int size) {
		try {
			return argument != null
				&& Integer.valueOf(size).equals(argument.getClass().getMethod("size").invoke(argument));
		} catch (ReflectiveOperationException exception) {
			return false;
		}
	}

	private static Set<String> readAllow(MockHttpServletResponse response) {
		String allow = response.getHeader("Allow");
		return allow == null ? Set.of()
			: Arrays.stream(allow.split(",")).map(String::trim).collect(Collectors.toSet());
	}

	/**
	 * 세션 없이 보낸 요청의 응답, 선택된 핸들러 메서드, 서비스 목이 받은 호출의 메서드
	 * 가입처럼 MemberService만 부르는 API도 보도록 쿼리 수 기록 밖의 모든 서비스 목을 봄
	 */
	private AnonymousResult performAnonymously(HttpMethod method, String path, String body) throws Exception {
		Object[] services = Stream.of(MockedServices.class.getAnnotation(MockitoBean.class).types())
			.filter(type -> type != QueryCountMetricRecorder.class)
			.map(context::getBean)
			.toArray();
		clearInvocations(services);
		AbstractMockHttpServletRequestBuilder<?> request = MockMvcRequestBuilders.request(method, URI.create(path));
		if (body != null && !body.isEmpty()) {
			request.contentType(MediaType.APPLICATION_JSON).content(body);
		}
		MvcResult result = mockMvc.perform(request).andReturn();
		Method handler = result.getHandler() instanceof HandlerMethod handlerMethod ? handlerMethod.getMethod() : null;
		List<Method> serviceCalls = Stream.of(services)
			.flatMap(service -> mockingDetails(service).getInvocations().stream())
			.map(invocation -> invocation.getMethod())
			.toList();
		return new AnonymousResult(result.getResponse(), handler, serviceCalls);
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

	private record QueryParameter(String name, QueryKind kind, String validValue, Class<?> enumType) {
	}

	private record MethodCase(HttpMethod method, String path, Set<String> allowed) {
	}

	private record AnonymousResult(MockHttpServletResponse response, Method handler, List<Method> serviceCalls) {
	}

	private record OrderCase(String label, HttpMethod method, String path, MediaType contentType, String body,
		ErrorType errorType, String field) {
	}

	private record QueryStageCase(String label, String path, List<ErrorField> fields) {
	}

	// field가 null이면 error.data도 null인 오류
	private record StageCase(String label, HttpMethod method, String path, String idempotencyKey, String contentType,
		String body, ErrorType errorType, String field) {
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
						new QueryParameter(cursor.sizeParam(), QueryKind.INTEGER, "10", null));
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
				return new QueryParameter(name, QueryKind.ID, "1", null);
			}
			if (type == Integer.class || type == int.class) {
				return new QueryParameter(name, QueryKind.INTEGER, "10", null);
			}
			if (type.isEnum()) {
				return new QueryParameter(name, QueryKind.ENUM, ((Enum<?>)type.getEnumConstants()[0]).name(), type);
			}
			return new QueryParameter(name, QueryKind.TEXT, "x", null);
		}

		private static String nameOf(String declared, MethodParameter parameter) {
			return declared.isEmpty() ? parameter.getParameterName() : declared;
		}

		/**
		 * 경로 변수를 형식에 맞는 값으로 채운 경로를 표기만 바꿈
		 * ;x=1은 v1 조각에 매개변수를 붙이고, %는 v1 다음 고정 조각의 첫 글자를 퍼센트 인코딩
		 */
		String path(String notation) {
			String filled = request(Map.of(), "").buildRequest(new MockServletContext()).getRequestURI();
			if (notation.equals(";x=1")) {
				return filled.replaceFirst("^/api/v1/", "/api/v1;x=1/");
			}
			if (notation.equals("%")) {
				String rest = filled.substring("/api/v1/".length());
				return "/api/v1/%" + Integer.toHexString(rest.charAt(0)).toUpperCase(Locale.ROOT) + rest.substring(1);
			}
			return filled;
		}

		/**
		 * 등록된 쿼리를 모두 형식에 맞는 값으로 채우고 이름 하나만 주어진 값으로 바꾼 쿼리 문자열
		 * 필수 쿼리 누락으로 관문 뒤에서 먼저 거절되지 않게 하려는 것
		 */
		String query(String name, String value) {
			return queryParameters.values().stream()
				.map(parameter -> parameter.name() + "=" + (parameter.name().equals(name) ? value
					: parameter.validValue()))
				.collect(Collectors.joining("&"));
		}

		/**
		 * 경로 변수를 바꿀 값(없으면 형식에 맞는 값)으로 채우고 쿼리 문자열을 붙인 요청
		 * 값은 이미 인코딩한 원문 그대로 URI에 넣음
		 */
		AbstractMockHttpServletRequestBuilder<?> request(Map<String, String> overrides, String query) {
			String path = fillPath(overrides);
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

		/**
		 * 이름 하나(null이면 없음)를 뺀 등록된 쿼리를 형식에 맞는 값으로 채우고 주어진 조각을 붙인 쿼리 문자열
		 * 필수 쿼리 누락이 같은 쿼리 단계의 위반으로 함께 담기지 않게 하려는 것
		 */
		String queryWith(String excluded, String piece) {
			return Stream.concat(queryParameters.values().stream()
				.filter(parameter -> !parameter.name().equals(excluded))
				.map(parameter -> parameter.name() + "=" + parameter.validValue()), Stream.of(piece))
				.collect(Collectors.joining("&"));
		}

		/**
		 * 등록된 쿼리를 모두 형식에 맞는 값으로 채운 쿼리 문자열
		 */
		String validQuery() {
			return queryParameters.values().stream()
				.map(parameter -> parameter.name() + "=" + parameter.validValue())
				.collect(Collectors.joining("&"));
		}

		/**
		 * 경로 변수·등록된 쿼리·필수 헤더를 형식에 맞게 채우고 본문을 그대로 붙인 요청
		 * contentType이 null이면 Content-Type 헤더 없음
		 */
		AbstractMockHttpServletRequestBuilder<?> requestWithBody(String contentType, String body) {
			String query = validQuery();
			AbstractMockHttpServletRequestBuilder<?> request = MockMvcRequestBuilders.request(method,
				URI.create(query.isEmpty() ? fillPath(Map.of()) : fillPath(Map.of()) + "?" + query));
			if (contentType != null) {
				request.contentType(contentType);
			}
			request.content(body);
			headers.forEach(header -> request.header(header, "documentation-0001"));
			return request.cookie(SESSION);
		}

		/**
		 * 경로 변수를 형식에 맞게 채운 파트 없는 multipart 요청, 파트는 테스트가 붙임
		 */
		MockMultipartHttpServletRequestBuilder multipartRequest() {
			MockMultipartHttpServletRequestBuilder request = MockMvcRequestBuilders.multipart(method,
				URI.create(fillPath(Map.of())));
			request.cookie(SESSION);
			return request;
		}

		// 경로 변수를 바꿀 값(없으면 형식에 맞는 값)으로 채운 경로, 값은 이미 인코딩한 원문 그대로
		private String fillPath(Map<String, String> overrides) {
			return Arrays.stream(pattern.split("/", -1))
				.map(segment -> segment.startsWith("{") && segment.endsWith("}")
					? overrides.getOrDefault(segment.substring(1, segment.length() - 1),
						validValue(pathVariables.get(segment.substring(1, segment.length() - 1))))
					: segment)
				.collect(Collectors.joining("/"));
		}
	}
}
