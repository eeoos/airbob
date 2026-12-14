package kr.kro.airbob.core.api.controller.v1.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.servlet.autoconfigure.MultipartAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.core.api.controller.ControllerTestApplication;
import kr.kro.airbob.core.api.controller.MockedServices;
import kr.kro.airbob.core.domain.review.ReviewImageService;
import kr.kro.airbob.core.domain.review.ReviewService;
import tools.jackson.databind.ObjectMapper;

/**
 * 운영 MVC 설정(WebMvcConfiguration의 multipart 해석기, 입력 관문)과 서블릿 multipart 한도로 띄운 내장 Tomcat의 이미지 업로드 한도 확인
 * 파일당 10MiB, 파트 50개, 선언한 요청 전체 20MiB
 */
@SpringBootTest(classes = ReviewUploadHttpTest.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@MockedServices
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReviewUploadHttpTest extends ContextTest {

	private static final int MIB = 1024 * 1024;
	private static final String BOUNDARY = "airbob-documentation-multipart-boundary";
	private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
		.version(HttpClient.Version.HTTP_1_1).build();

	@LocalServerPort
	int port;
	@Autowired
	ObjectMapper mapper;
	@Autowired
	ReviewService reviewService;
	@Autowired
	ReviewImageService reviewImageService;
	@MockitoBean
	RedisTemplate<String, Object> redis;

	@BeforeEach
	void session() {
		ValueOperations<String, Object> values = mock(ValueOperations.class);
		given(redis.opsForValue()).willReturn(values);
		given(values.get("SESSION:upload-contract-session")).willReturn(10L);
		given(redis.hasKey("MEMBER_SESSION_ACTIVE:10")).willReturn(true);
	}

	@Test
	void fileOverTenMiBIsRejectedByServletMultipartLimit() throws Exception {
		assertError(upload(10 * MIB + 1), 413, "I009");
	}

	@Test
	@DisplayName("크기 한도 안에서 한 요청의 multipart 파트는 50개까지 받고 51개부터는 파트 수 한도에 걸려 413(I009)으로 응답한다")
	void rejectsRequestsOverFiftyPartsAsUploadLimitExceeded() throws Exception {
		int[] fiftyOne = new int[51];
		Arrays.fill(fiftyOne, 1);
		assertError(upload(fiftyOne), 413, "I009");

		int[] fifty = new int[50];
		Arrays.fill(fifty, 1);
		assertThat(upload(fifty).statusCode()).isEqualTo(201);
		then(reviewImageService).should().uploadReviewImages(eq(101L), argThat(files -> files.size() == 50), eq(10L));
	}

	@Test
	void declaredRequestOverTwentyMiBIsRejectedBeforeReadingFiles() throws Exception {
		// 헤더만 전송
		// 큰 본문을 실제로 보내면 Tomcat의 별도 swallow 한도가 연결을 끊어 HTTP 클라이언트가 multipart 오류 응답을 받기 전에 끊길 수 있음
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(5000);
			String headers = "POST /api/v1/reviews/101/images HTTP/1.1\r\n"
				+ "Host: 127.0.0.1:" + port + "\r\n"
				+ "Cookie: SESSION_ID=upload-contract-session\r\n"
				+ "Content-Type: multipart/form-data; boundary=" + BOUNDARY + "\r\n"
				+ "Content-Length: " + (20 * MIB + 1) + "\r\nExpect: 100-continue\r\n\r\n";
			socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
			socket.getOutputStream().flush();
			BufferedReader reader = new BufferedReader(
				new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
			String status = reader.readLine();
			if (status != null && status.startsWith("HTTP/1.1 100")) {
				while (!reader.readLine().isEmpty()) {}
				status = reader.readLine();
			}
			assertThat(status).startsWith("HTTP/1.1 413");
		}
		then(reviewService).shouldHaveNoInteractions();
		then(reviewImageService).shouldHaveNoInteractions();
	}

	private void assertError(HttpResponse<String> response, int status, String code) throws Exception {
		assertThat(response.statusCode()).isEqualTo(status);
		assertThat(mapper.readTree(response.body()).at("/error/code").asString()).isEqualTo(code);
		then(reviewService).shouldHaveNoInteractions();
		then(reviewImageService).shouldHaveNoInteractions();
	}

	private HttpResponse<String> upload(int... sizes) throws Exception {
		List<BodyPublisher> parts = new ArrayList<>();
		for (int index = 0; index < sizes.length; index++) {
			parts.add(BodyPublishers.ofString("--" + BOUNDARY + "\r\n"
				+ "Content-Disposition: form-data; name=\"images\"; filename=\"image-" + index + ".png\"\r\n"
				+ "Content-Type: image/png\r\n\r\n"));
			parts.add(BodyPublishers.ofByteArray(new byte[sizes[index]]));
			parts.add(BodyPublishers.ofString("\r\n"));
		}
		parts.add(BodyPublishers.ofString("--" + BOUNDARY + "--\r\n"));
		HttpRequest request = HttpRequest
			.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/reviews/101/images"))
			.timeout(Duration.ofSeconds(15)).expectContinue(true)
			.header("Cookie", "SESSION_ID=upload-contract-session")
			.header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
			.POST(BodyPublishers.concat(parts.toArray(BodyPublisher[]::new))).build();
		return client.send(request, HttpResponse.BodyHandlers.ofString());
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
		MultipartAutoConfiguration.class})
	@Import(ControllerTestApplication.class)
	static class Application {}
}
