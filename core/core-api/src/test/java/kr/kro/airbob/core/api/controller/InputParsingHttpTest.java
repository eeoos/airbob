package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.mock;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.servlet.autoconfigure.MultipartAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.core.api.config.ContainerErrorReportCustomizer;
import kr.kro.airbob.core.api.config.RequestBodyJsonHttpMessageConverter;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.commoncode.CommonCodeService;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.review.ReviewService;
import kr.kro.airbob.core.domain.search.AccommodationSearchService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 내장 Tomcat이 요청을 해석하는 단계의 실패와 응답 형식 확인
 * MockMvc는 Tomcat의 매개변수·multipart·쿠키 해석과 /error 전달을 거치지 않아 실제 서버로 확인
 * 잘못된 퍼센트 인코딩은 Java HTTP 클라이언트가 보내지 않아 소켓에 요청을 직접 씀
 */
// Tomcat은 처리기마다 같은 종류의 첫 해석 오류만 INFO로 남기고 다음부터 DEBUG로 낮춤
// 처리기를 다시 쓰지 않게(processor-cache=0) 해 테스트 순서와 무관하게 첫 오류의 INFO 기록 경로를 탐
@SpringBootTest(classes = InputParsingHttpTest.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
	"spring.output.ansi.enabled=never", "server.tomcat.processor-cache=0"})
@ActiveProfiles("test")
@MockedServices
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("내장 Tomcat의 입력 해석과 응답 형식 테스트")
class InputParsingHttpTest extends ContextTest {

	private static final String SECRET = "x2-secret-value";
	private static final String SESSION_ID = "x2-input-session";

	@LocalServerPort
	int port;
	@Autowired
	ObjectMapper mapper;
	@Autowired
	AuthService authService;
	@Autowired
	MemberService memberService;
	@Autowired
	CommonCodeService commonCodeService;
	@Autowired
	ReviewService reviewService;
	@Autowired
	AccommodationSearchService accommodationSearchService;
	@MockitoBean
	RedisTemplate<String, Object> redis;

	@Test
	@DisplayName("폼 본문의 잘못된 퍼센트 인코딩은 400(C004)으로 응답하고 매개변수 값을 로그에 남기지 않는다")
	void rejectsMalformedFormEncodingWithoutLoggingValues(CapturedOutput output) throws Exception {
		RawResponse response = send("POST /api/v1/auth/login", "email=x%40example.invalid&password=" + SECRET + "%zz",
			"Content-Type: application/x-www-form-urlencoded");

		assertError(response, 400, "C004");
		assertThat(output).doesNotContain(SECRET);
		then(authService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"/api/v1/accommodations/1/reviews?x=%zz", "/api/v1/search/accommodations?destination=%ff"})
	@DisplayName("쿼리의 잘못된 퍼센트 인코딩·UTF-8은 공개 API에서도 500 대신 400(C004)으로 응답한다")
	void rejectsMalformedQueryEncoding(String target) throws Exception {
		assertError(send("GET " + target, ""), 400, "C004");
		then(reviewService).shouldHaveNoInteractions();
		then(accommodationSearchService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("boundary 없는 multipart는 로그인 없이 보내도 500 대신 400(C001)으로 응답한다")
	void rejectsMalformedMultipart() throws Exception {
		assertError(send("POST /api/v1/auth/login", "x", "Content-Type: multipart/form-data"), 400, "C001");
		then(authService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"PUT /api/v1/search/accommodations", "GET /api/v1/accommodations/abc/availability",
		"GET /api/v1/accommodations/1/availability?=x"})
	@DisplayName("깨진 multipart는 핸들러를 찾기 전에 해석해 지원하지 않는 메서드(405)와 경로·쿼리 형식 오류(C004)보다 먼저 400(C001)이고 error.data는 null이다")
	void rejectsMalformedMultipartBeforeMethodAndPath(String requestLine) throws Exception {
		RawResponse response = send(requestLine, "x", "Content-Type: multipart/form-data");

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
	}

	@Test
	@DisplayName("깨진 폼 본문의 PATCH도 인증 전에 해석하지 않아 세션이 없으면 401(M004)로 응답한다")
	void doesNotParseFormBodiesBeforeAuthentication() throws Exception {
		assertError(send("PATCH /api/v1/reviews/abc", "a=%zz", "Content-Type: application/x-www-form-urlencoded"), 401,
			"M004");
	}

	@ParameterizedTest
	@ValueSource(strings = {"text/html", "application/xml", "not a media type"})
	@DisplayName("Accept와 관계없이 서비스 오류도 원래 상태와 코드의 JSON으로 응답한다")
	void writesErrorsAsJsonRegardlessOfAccept(String accept) throws Exception {
		willThrow(new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND))
			.given(commonCodeService).getCodes("NO_SUCH_GROUP");

		assertError(send("GET /api/v1/common-codes/NO_SUCH_GROUP", "", "Accept: " + accept), 404, "CC001");
	}

	@ParameterizedTest
	@ValueSource(strings = {"text/html", "application/xml"})
	@DisplayName("Accept가 JSON을 허용하지 않아도 변경 요청은 406 없이 JSON 성공 응답을 받는다")
	void writesSuccessAsJsonRegardlessOfAccept(String accept) throws Exception {
		RawResponse response = send("POST /api/v1/members", """
			{"nickname":"입력확인","email":"x2-accept@example.invalid","password":"password-1234"}
			""", "Content-Type: application/json", "Accept: " + accept);

		assertThat(response.status()).isEqualTo(201);
		assertThat(response.contentType()).startsWith("application/json");
		assertThat(mapper.readTree(response.body()).at("/result").asString()).isEqualTo("SUCCESS");
		then(memberService).should().createMember(any());
	}

	@Test
	@DisplayName("요청 대상에 허용 밖 문자가 있는 요청 줄 해석 오류는 요청 대상을 Tomcat 로그에 남기지 않는다")
	void doesNotLogMalformedRequestTargets(CapturedOutput output) throws Exception {
		RawResponse response = send("GET /api/v1/payments/" + SECRET + "{", "");

		assertError(response, 400, "C004");
		assertThat(output).doesNotContain(SECRET);
	}

	@Test
	@DisplayName("형식이 틀린 Cookie 헤더의 값을 Tomcat 로그에 남기지 않는다")
	void doesNotLogMalformedCookieValues(CapturedOutput output) throws Exception {
		RawResponse response = send("GET /api/v1/common-codes/AMENITY_TYPE", "",
			"Cookie: SESSION_ID=" + SECRET + "\"tail");

		assertThat(response.status()).isEqualTo(200);
		assertThat(output).doesNotContain(SECRET);
		then(commonCodeService).should().getCodes("AMENITY_TYPE");
	}

	@ParameterizedTest
	@ValueSource(strings = {"/api/v1/payments/%zz", "/api/v1/payments/%00", "/api/v1/payments/a%2Fb",
		"/api/v1/payments/%", "/api/v1/pay{ments"})
	@DisplayName("앱에 닿기 전 Tomcat이 거절한 경로 인코딩·요청 줄 오류도 HTML 대신 공통 봉투의 400(C004)으로 응답한다")
	void answersMalformedPathWithEnvelope(String path) throws Exception {
		RawResponse response = send("GET " + path, "");

		assertError(response, 400, "C004");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
		assertThat(response.body()).doesNotContainIgnoringCase("tomcat").doesNotContain("<").doesNotContain("URI");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"헤더", "요청 줄"})
	@DisplayName("요청 줄과 헤더를 합친 크기가 한도(8KB)를 넘으면 HTML 대신 공통 봉투의 400(C001)으로 응답한다")
	void answersOversizedHeadersWithEnvelope(String part) throws Exception {
		String padding = "a".repeat(9000);
		RawResponse response = part.equals("헤더")
			? send("GET /api/v1/common-codes/AMENITY_TYPE", "", "X-Padding: " + padding)
			: send("GET /api/v1/common-codes/" + padding, "");

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
		then(commonCodeService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource({"HTTP/2.5, 505", "HTTP/1.1, 501"})
	@DisplayName("Tomcat이 요청 줄·전송 방식에서 거절한 5xx도 상태를 그대로 두고 공통 봉투의 C003으로 응답한다")
	void answersContainerServerErrorsWithEnvelope(String version, int status) throws Exception {
		String transferEncoding = status == 501 ? "Transfer-Encoding: gzip\r\n" : "";
		RawResponse response = sendRaw("POST /api/v1/auth/login " + version + "\r\nHost: 127.0.0.1\r\n"
			+ transferEncoding + "Connection: close\r\n\r\n");

		assertError(response, status, "C003");
		then(authService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("Tomcat이 막은 TRACE의 /error 응답은 Allow 헤더를 남긴 공통 봉투의 405(C002)다")
	void answersTraceWithEnvelope() throws Exception {
		RawResponse response = send("TRACE /api/v1/common-codes/AMENITY_TYPE", "");

		assertError(response, 405, "C002");
		assertThat(response.headers()).containsPattern("(?im)^Allow: .*GET");
		then(commonCodeService).shouldHaveNoInteractions();
	}

	@Test
	@SuppressWarnings("unchecked")
	@DisplayName("필터에서 새어 나온 예외의 /error 응답은 공통 봉투의 500(C003)이고 예외 문구·경로를 담지 않는다")
	void answersFilterFailuresWithEnvelope() throws Exception {
		// 세션 값은 읽히고 회원별 활성 키 확인이 실패하면 세션 필터 밖으로 예외가 나감(SessionReader)
		ValueOperations<String, Object> sessionValues = mock(ValueOperations.class);
		given(redis.opsForValue()).willReturn(sessionValues);
		given(sessionValues.get(anyString())).willReturn(1L);
		willThrow(new IllegalStateException(SECRET)).given(redis).hasKey(anyString());

		RawResponse response = send("GET /api/v1/members/wishlists", "", "Cookie: SESSION_ID=x2-session");

		assertError(response, 500, "C003");
		assertThat(response.body()).doesNotContain(SECRET).doesNotContain("wishlists").doesNotContain("Exception");
	}

	@ParameterizedTest
	@ValueSource(strings = {"/WEB-INF/web.xml", "/error"})
	@DisplayName("컨테이너가 404로 막은 경로와 오류 전달 없이 부른 /error는 공통 봉투의 404(R000)다")
	void answersContainerNotFoundWithEnvelope(String path) throws Exception {
		RawResponse response = send("GET " + path, "");

		assertError(response, 404, "R000");
		assertThat(response.body()).doesNotContain("WEB-INF").doesNotContain("timestamp");
	}

	@ParameterizedTest
	@CsvSource({"/api/v1/accommodations/1;x=2, accommodationId", "/api/v1/common-codes/AMENITY_TYPE;x=1, group",
		"/api/v1/accommodations/1;jsessionid=x/reviews, accommodationId"})
	@DisplayName("Tomcat이 잘라 낸 경로 변수의 ; 매개변수도 원래 URI로 판정해 400(C004)과 그 이름으로 응답한다")
	void rejectsMatrixParametersByTheOriginalUri(String path, String field) throws Exception {
		RawResponse response = send("GET " + path, "");

		assertError(response, 400, "C004");
		assertThat(mapper.readTree(response.body()).at("/error/data/0/field").asString()).isEqualTo(field);
		then(commonCodeService).shouldHaveNoInteractions();
		then(reviewService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("고정 경로 조각의 ; 매개변수는 400(C004)이고 어느 매개변수인지 알 수 없어 error.data는 null이다")
	void rejectsMatrixParametersInLiteralSegments() throws Exception {
		signIn();

		RawResponse response = send("GET /api/v1;x=1/members/wishlists", "", "Cookie: SESSION_ID=" + SESSION_ID);

		assertError(response, 400, "C004");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
	}

	@Test
	@DisplayName("등록되지 않은 쿼리가 있으면 JSON이 아닌 Content-Type(415)보다 먼저 400(C001)으로 응답한다")
	void rejectsUnregisteredQueryBeforeUnsupportedMediaType() throws Exception {
		RawResponse response = send("POST /api/v1/members?x2_unknown=1", "{}", "Content-Type: text/plain");

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data/0/field").asString()).isEqualTo("x2_unknown");
		then(memberService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("등록되지 않은 쿼리가 있으면 1MiB를 넘는 본문(413)보다 먼저 400(C001)으로 응답한다")
	void rejectsUnregisteredQueryBeforeOversizedBody() throws Exception {
		String body = "{\"email\":\"\",\"password\":\"\"}"
			+ " ".repeat(RequestBodyJsonHttpMessageConverter.MAX_BODY_BYTES);

		RawResponse response = send("POST /api/v1/auth/login?x2_unknown=1", body, "Content-Type: application/json");

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data/0/field").asString()).isEqualTo("x2_unknown");
		then(authService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("이미지 업로드도 경로 형식 오류가 multipart가 아닌 Content-Type(415)보다 먼저다")
	void rejectsMalformedPathBeforeUploadMediaType() throws Exception {
		signIn();

		RawResponse response = send("POST /api/v1/accommodations/abc/images", "{}", "Content-Type: application/json",
			"Cookie: SESSION_ID=" + SESSION_ID);

		assertError(response, 400, "C004");
		assertThat(mapper.readTree(response.body()).at("/error/data/0/field").asString())
			.isEqualTo("accommodationId");
	}

	@Test
	@DisplayName("공개 경로에 세션 없이 지원하지 않는 메서드를 보내면 405(C002)와 Allow 헤더로 응답한다")
	void answersUnsupportedMethodOnPublicPathWithoutSession() throws Exception {
		RawResponse response = send("PUT /api/v1/common-codes/AMENITY_TYPE", "{}", "Content-Type: application/json");

		assertError(response, 405, "C002");
		assertThat(response.headers()).containsPattern("(?im)^Allow: .*GET");
		then(commonCodeService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"/api/v1/reservations|POST|content-type,idempotency-key",
		"/api/v1/members/wishlists/membership|GET|",
		"/api/v1/members/wishlists/membership|PATCH|content-type",
		"/api/v1/accommodations/1|PATCH|content-type",
		"/api/v1/accommodations/abc?x2_unknown=1|GET|",
		"/api/v1/accommodations/1/images|POST|",
		"/api/v1/payments/confirm|POST|content-type"})
	@DisplayName("허용한 출처의 CORS 사전 요청은 경로·쿼리·메서드 검사 없이 CORS 필터가 200으로 답한다")
	void answersCorsPreflightBeforeTheInputGate(String path, String method, String headers) throws Exception {
		List<String> preflight = new ArrayList<>(List.of("Origin: http://localhost:3000",
			"Access-Control-Request-Method: " + method));
		if (headers != null) {
			preflight.add("Access-Control-Request-Headers: " + headers);
		}

		RawResponse response = send("OPTIONS " + path, "", preflight.toArray(String[]::new));

		assertThat(response.status()).as(response.headers()).isEqualTo(200);
		assertThat(response.headers()).containsPattern("(?im)^Access-Control-Allow-Origin: http://localhost:3000$")
			.containsPattern("(?im)^Access-Control-Allow-Methods: .*" + method);
		then(commonCodeService).shouldHaveNoInteractions();
		then(reviewService).shouldHaveNoInteractions();
	}

	// 세션 쿠키 SESSION_ID가 회원 10의 활성 세션이 되도록 세션 저장소 목을 채움
	@SuppressWarnings("unchecked")
	private void signIn() {
		ValueOperations<String, Object> sessionValues = mock(ValueOperations.class);
		given(redis.opsForValue()).willReturn(sessionValues);
		given(sessionValues.get("SESSION:" + SESSION_ID)).willReturn(10L);
		given(redis.hasKey("MEMBER_SESSION_ACTIVE:10")).willReturn(true);
	}

	private void assertError(RawResponse response, int status, String code) {
		assertThat(response.status()).as(response.body()).isEqualTo(status);
		assertThat(response.contentType()).as(response.body()).startsWith("application/json");
		JsonNode body = mapper.readTree(response.body());
		assertThat(body.at("/result").asString()).isEqualTo("ERROR");
		assertThat(body.at("/error/code").asString()).isEqualTo(code);
	}

	// HTTP/1.0으로 보내 청크 인코딩 없이 연결이 닫힐 때까지 응답을 읽음
	private RawResponse send(String requestLine, String body, String... headers) throws IOException {
		StringBuilder head = new StringBuilder(requestLine).append(" HTTP/1.0\r\n")
			.append("Host: 127.0.0.1:").append(port).append("\r\n")
			.append("Content-Length: ").append(body.getBytes(StandardCharsets.UTF_8).length).append("\r\n");
		for (String header : headers) {
			head.append(header).append("\r\n");
		}
		head.append("\r\n");
		return sendRaw(head + body);
	}

	// 요청 줄과 헤더를 그대로 써 연결이 닫힐 때까지 응답을 읽음
	private RawResponse sendRaw(String request) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(5000);
			OutputStream out = socket.getOutputStream();
			out.write(request.getBytes(StandardCharsets.UTF_8));
			out.flush();
			return RawResponse.from(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private record RawResponse(int status, String headers, String contentType, String body) {

		static RawResponse from(String response) {
			int headerEnd = response.indexOf("\r\n\r\n");
			String headers = response.substring(0, headerEnd);
			String[] headerLines = headers.split("\r\n");
			String contentType = "";
			for (String line : headerLines) {
				if (line.regionMatches(true, 0, "Content-Type:", 0, "Content-Type:".length())) {
					contentType = line.substring("Content-Type:".length()).trim();
				}
			}
			return new RawResponse(Integer.parseInt(headerLines[0].split(" ")[1]), headers, contentType,
				response.substring(headerEnd + 4));
		}
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
		MultipartAutoConfiguration.class, ErrorMvcAutoConfiguration.class})
	@Import({ControllerTestApplication.class, ApiErrorController.class, ContainerErrorReportCustomizer.class})
	static class Application {}
}
