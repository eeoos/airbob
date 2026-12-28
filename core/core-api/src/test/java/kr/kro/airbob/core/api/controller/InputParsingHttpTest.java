package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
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
// 쿠키 해석 오류는 처리기가 아니라 JVM마다 첫 한 번만 INFO라 형식이 틀린 쿠키를 보내는 테스트는 하나만 둠
@SpringBootTest(classes = InputParsingHttpTest.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
	"spring.output.ansi.enabled=never", "server.tomcat.processor-cache=0"})
@ActiveProfiles("test")
@MockedServices
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("내장 Tomcat의 입력 해석과 응답 형식 테스트")
class InputParsingHttpTest extends ContextTest {

	private static final String SECRET = "x2-secret-value";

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
	SessionRedisRepository sessions;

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
	@DisplayName("multipart는 해석하지 않아, 본문을 받는 API에 boundary 없이 보내도 415(C011)로 응답한다")
	void rejectsMultipartWithoutParsing() throws Exception {
		assertError(send("POST /api/v1/auth/login", "x", "Content-Type: multipart/form-data"), 415, "C011");
		then(authService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("본문이 없는 API는 boundary 없는 multipart도 다른 본문처럼 읽지 않고 200으로 응답한다")
	void ignoresMultipartOnApiWithoutBody() throws Exception {
		RawResponse response = send("GET /api/v1/common-codes/AMENITY_TYPE", "x", "Content-Type: multipart/form-data");

		assertThat(response.status()).isEqualTo(200);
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
	@DisplayName("허용 밖 문자가 있는 요청 대상은 쿼리 값을 Tomcat 로그에 남기지 않고 400으로 거절한다")
	void doesNotLogMalformedRequestTargets(CapturedOutput output) throws Exception {
		RawResponse response = send("GET /api/v1/search/accommodations?destination=" + SECRET + "&amenityTypes[]=WIFI",
			"");

		assertThat(response.status()).isEqualTo(400);
		assertThat(output).doesNotContain(SECRET);
	}

	@Test
	@DisplayName("제어 문자가 섞인 Cookie 헤더는 헤더 줄을 Tomcat 로그에 남기지 않고 400으로 거절한다")
	void doesNotLogMalformedHeaderLines(CapturedOutput output) throws Exception {
		RawResponse response = send("GET /api/v1/common-codes/AMENITY_TYPE", "",
			"Cookie: SESSION_ID=" + SECRET + "\u0001");

		assertThat(response.status()).isEqualTo(400);
		assertThat(output).doesNotContain(SECRET);
	}

	@Test
	@DisplayName("쉼표로 이어 형식이 틀린 Cookie 헤더의 세션 ID를 Tomcat 로그에 남기지 않는다")
	void doesNotLogMalformedCookieValues(CapturedOutput output) throws Exception {
		RawResponse response = send("GET /api/v1/common-codes/AMENITY_TYPE", "",
			"Cookie: theme=dark, SESSION_ID=" + SECRET);

		assertThat(response.status()).isEqualTo(200);
		assertThat(output).doesNotContain(SECRET);
		then(commonCodeService).should().getCodes("AMENITY_TYPE");
	}

	@ParameterizedTest
	@ValueSource(strings = {"/api/v1/common-codes/x2%0AFORGED-LINE", "/x2-no-such-path%0AFORGED-LINE"})
	@DisplayName("경로의 인코딩된 줄바꿈은 세션 필터와 404 로그에 인코딩된 그대로 남아 새 로그 줄을 만들지 않는다")
	void keepsEncodedLineBreaksInPathLogs(String path, CapturedOutput output) throws Exception {
		send("GET " + path, "");

		assertThat(output).contains(path.substring(1)).doesNotContainPattern("(?m)^FORGED-LINE");
	}

	@ParameterizedTest
	@ValueSource(strings = {"/api/v1/payments/" + SECRET + "%zz", "/api/v1/payments/" + SECRET + "%2Fb",
		"/api/v1/pay{ments" + SECRET})
	@DisplayName("앱에 닿기 전 Tomcat이 거절한 경로의 기본 400 응답은 요청 경로·예외 문구·서버 버전을 담지 않는다")
	void answersMalformedPathWithoutInternals(String path) throws Exception {
		RawResponse response = send("GET " + path, "");

		assertThat(response.status()).isEqualTo(400);
		assertThat(response.body()).doesNotContainIgnoringCase("tomcat").doesNotContain(SECRET, "Exception", "URI");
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
	@DisplayName("필터에서 새어 나온 예외의 /error 응답은 공통 봉투의 500(C003)이고 예외 문구·경로를 담지 않는다")
	void answersFilterFailuresWithEnvelope() throws Exception {
		// 로그인이 필요한 경로에서 세션 저장소가 실패하면 세션 필터 밖으로 예외가 나감(SessionAuthFilter)
		willThrow(new IllegalStateException(SECRET)).given(sessions).touch(anyString());

		RawResponse response = send("GET /api/v1/members/wishlists", "", "Cookie: SESSION_ID=x2-session");

		assertError(response, 500, "C003");
		assertThat(response.body()).doesNotContain(SECRET).doesNotContain("wishlists").doesNotContain("Exception");
	}

	@Test
	@DisplayName("공개 GET은 세션 저장소가 실패해도 쿠키 없이 보낸 요청과 같은 응답이고 세션 값을 로그에 남기지 않는다")
	void answersPublicGetAnonymouslyWhenSessionStoreFails(CapturedOutput output) throws Exception {
		willThrow(new IllegalStateException("session store down")).given(sessions).touch(anyString());
		willThrow(new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND))
			.given(commonCodeService).getCodes("NO_SUCH_GROUP");

		RawResponse withCookie = send("GET /api/v1/common-codes/NO_SUCH_GROUP", "", "Cookie: SESSION_ID=" + SECRET);
		RawResponse withoutCookie = send("GET /api/v1/common-codes/NO_SUCH_GROUP", "");

		assertError(withCookie, 404, "CC001");
		assertThat(withCookie.body()).isEqualTo(withoutCookie.body());
		assertThat(output).contains("session store down").doesNotContain(SECRET);
	}

	@ParameterizedTest
	@ValueSource(strings = {"/WEB-INF/web.xml", "/error"})
	@DisplayName("컨테이너가 404로 막은 경로와 오류 전달 없이 부른 /error는 공통 봉투의 404(R000)다")
	void answersContainerNotFoundWithEnvelope(String path) throws Exception {
		RawResponse response = send("GET " + path, "");

		assertError(response, 404, "R000");
		assertThat(response.body()).doesNotContain("WEB-INF").doesNotContain("timestamp");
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
	@Import({ControllerTestApplication.class, ApiErrorController.class})
	static class Application {}
}
