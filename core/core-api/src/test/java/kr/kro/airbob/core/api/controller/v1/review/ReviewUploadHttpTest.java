package kr.kro.airbob.core.api.controller.v1.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.servlet.autoconfigure.MultipartAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.controller.ApiControllerAdvice;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.domain.auth.SessionReader;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.review.ReviewImageService;
import kr.kro.airbob.core.domain.review.ReviewService;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(classes = ReviewUploadHttpTest.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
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
	@MockitoBean
	ReviewService reviewService;
	@MockitoBean
	ReviewImageService reviewImageService;
	@MockitoBean
	SessionRedisRepository sessions;

	@BeforeEach
	void session() {
		given(sessions.touch("upload-contract-session")).willReturn(Optional.of(10L));
	}

	@Test
	@DisplayName("10MiB를 넘는 파일은 서블릿 한도에서 413과 다른 오류와 같은 형식의 본문(I009)으로 거절한다")
	void fileOverTenMiBIsRejectedByServletMultipartLimit() throws Exception {
		HttpResponse<String> response = upload(10 * MIB + 1);

		assertError(response, 413, "I009");
		assertThat(mapper.readTree(response.body())).isEqualTo(mapper.readTree(
			"""
				{"result":"ERROR","data":null,"error":{"code":"I009","message":"파일 또는 요청 전체의 업로드 허용 크기를 초과했습니다.","data":null}}"""));
	}

	@Test
	@DisplayName("파일 하나는 정확히 10MiB까지, 요청 전체는 구분자와 헤더를 합해 정확히 20MiB까지 받는다")
	void acceptsExactSizeLimits() throws Exception {
		assertThat(upload(10 * MIB).statusCode()).isEqualTo(201);

		int overhead = multipartBody(0, 0, 0).length;
		int first = (20 * MIB - overhead) / 2;
		byte[] exactRequest = multipartBody(0, first, 20 * MIB - overhead - first);
		assertThat(exactRequest).hasSize(20 * MIB);
		assertThat(send(exactRequest).statusCode()).isEqualTo(201);
	}

	@Test
	@DisplayName("크기 한도 안에서 한 요청의 multipart 파트는 이름과 관계없이 50개까지 받고 51개부터는 파트 수 한도에 걸려 413(I009)으로 응답한다")
	void rejectsRequestsOverFiftyPartsAsUploadLimitExceeded() throws Exception {
		int[] tenImages = new int[10];
		Arrays.fill(tenImages, 1);
		assertError(send(multipartBody(41, tenImages)), 413, "I009");

		assertThat(send(multipartBody(40, tenImages)).statusCode()).isEqualTo(201);
		then(reviewImageService).should().uploadReviewImages(eq(101L), argThat(files -> files.size() == 10), eq(10L));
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

	private HttpResponse<String> upload(int... imageSizes) throws Exception {
		return send(multipartBody(0, imageSizes));
	}

	/** images 파트 여러 개와 서버가 무시하는 다른 이름의 파트로 이루어진 본문 */
	private static byte[] multipartBody(int otherParts, int... imageSizes) throws IOException {
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		for (int index = 0; index < imageSizes.length; index++) {
			body.write(("--" + BOUNDARY + "\r\n"
				+ "Content-Disposition: form-data; name=\"images\"; filename=\"image-" + index + ".png\"\r\n"
				+ "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
			body.write(new byte[imageSizes[index]]);
			body.write("\r\n".getBytes(StandardCharsets.US_ASCII));
		}
		for (int index = 0; index < otherParts; index++) {
			body.write(("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"other\"\r\n\r\n1\r\n")
				.getBytes(StandardCharsets.US_ASCII));
		}
		body.write(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII));
		return body.toByteArray();
	}

	private HttpResponse<String> send(byte[] body) throws Exception {
		HttpRequest request = HttpRequest
			.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/reviews/101/images"))
			.timeout(Duration.ofSeconds(15)).expectContinue(true)
			.header("Cookie", "SESSION_ID=upload-contract-session")
			.header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
			.POST(BodyPublishers.ofByteArray(body)).build();
		return client.send(request, HttpResponse.BodyHandlers.ofString());
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({PropertyPlaceholderAutoConfiguration.class,
		TomcatServletWebServerAutoConfiguration.class,
		DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class, MultipartAutoConfiguration.class,
		JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
	@Import({ReviewController.class, ApiControllerAdvice.class, SessionAuthFilter.class,
		SessionAuthenticationService.class, SessionReader.class, SessionRedisRepository.class, ClockConfiguration.class,
		CurrentMemberIdArgumentResolver.class})
	static class Application {
		@Bean
		WebMvcConfigurer memberIdResolver(CurrentMemberIdArgumentResolver resolver) {
			return new WebMvcConfigurer() {
				@Override
				public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
					resolvers.add(resolver);
				}
			};
		}
	}
}
