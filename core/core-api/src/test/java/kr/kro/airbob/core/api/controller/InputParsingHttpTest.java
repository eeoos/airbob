package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import kr.kro.airbob.ContextTest;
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
@SpringBootTest(classes = InputParsingHttpTest.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "spring.output.ansi.enabled=never")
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
	@DisplayName("형식이 틀린 Cookie 헤더의 값을 Tomcat 로그에 남기지 않는다")
	void doesNotLogMalformedCookieValues(CapturedOutput output) throws Exception {
		RawResponse response = send("GET /api/v1/common-codes/AMENITY_TYPE", "",
			"Cookie: SESSION_ID=" + SECRET + "\"tail");

		assertThat(response.status()).isEqualTo(200);
		assertThat(output).doesNotContain(SECRET);
		then(commonCodeService).should().getCodes("AMENITY_TYPE");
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
		byte[] content = body.getBytes(StandardCharsets.UTF_8);
		StringBuilder head = new StringBuilder(requestLine).append(" HTTP/1.0\r\n")
			.append("Host: 127.0.0.1:").append(port).append("\r\n")
			.append("Content-Length: ").append(content.length).append("\r\n");
		for (String header : headers) {
			head.append(header).append("\r\n");
		}
		head.append("\r\n");
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(5000);
			OutputStream out = socket.getOutputStream();
			out.write(head.toString().getBytes(StandardCharsets.UTF_8));
			out.write(content);
			out.flush();
			return RawResponse.from(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private record RawResponse(int status, String contentType, String body) {

		static RawResponse from(String response) {
			int headerEnd = response.indexOf("\r\n\r\n");
			String[] headerLines = response.substring(0, headerEnd).split("\r\n");
			String contentType = "";
			for (String line : headerLines) {
				if (line.regionMatches(true, 0, "Content-Type:", 0, "Content-Type:".length())) {
					contentType = line.substring("Content-Type:".length()).trim();
				}
			}
			return new RawResponse(Integer.parseInt(headerLines[0].split(" ")[1]), contentType,
				response.substring(headerEnd + 4));
		}
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
		MultipartAutoConfiguration.class, ErrorMvcAutoConfiguration.class})
	@Import(ControllerTestApplication.class)
	static class Application {}
}
