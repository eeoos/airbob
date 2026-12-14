package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.mock;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.servlet.autoconfigure.HttpEncodingAutoConfiguration;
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
import kr.kro.airbob.core.domain.accommodation.AccommodationImageService;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.commoncode.CommonCodeService;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.reservation.ReservationCheckoutService;
import kr.kro.airbob.core.domain.review.ReviewImageService;
import kr.kro.airbob.core.domain.review.ReviewPage;
import kr.kro.airbob.core.domain.review.ReviewService;
import kr.kro.airbob.core.domain.review.ReviewSortType;
import kr.kro.airbob.core.domain.search.AccommodationSearchService;
import kr.kro.airbob.core.domain.wishlist.WishlistMembership;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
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
	// 잘못된 charset 값에 넣는 식별용 문자열, 다른 테스트의 SECRET 기록과 섞이지 않게 따로 둠
	private static final String CHARSET_MARKER = "x2-charset-marker";
	private static final String SESSION_ID = "x2-input-session";
	private static final String BOUNDARY = "x2-input-boundary";
	private static final byte[] CRLF = "\r\n".getBytes(StandardCharsets.ISO_8859_1);
	private static final byte[] HEADER_END = "\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
	private static final String SIGNUP_BODY = """
		{"nickname":"café 여행","email":"x2-charset@example.invalid","password":"password-1234"}
		""";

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
	@Autowired
	AccommodationImageService accommodationImageService;
	@Autowired
	ReviewImageService reviewImageService;
	@Autowired
	WishlistService wishlistService;
	@Autowired
	ReservationCheckoutService reservationCheckoutService;
	@MockitoBean
	RedisTemplate<String, Object> redis;

	@Test
	@DisplayName("JSON 본문 API에 잘못된 퍼센트 인코딩의 폼 본문을 보내면 본문을 해석하지 않고 415(C011)이며 매개변수 값을 로그에 남기지 않는다")
	void rejectsFormBodyOnJsonApiWithoutLoggingValues(CapturedOutput output) throws Exception {
		RawResponse response = send("POST /api/v1/auth/login", "email=x%40example.invalid&password=" + SECRET + "%zz",
			"Content-Type: application/x-www-form-urlencoded");

		assertError(response, 415, "C011");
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
	@DisplayName("Tomcat이 검색 쿼리를 해석하지 못한 매개변수 해석 실패는 400(C004)이고 그 쿼리 값을 로그에 남기지 않는다")
	void doesNotLogUnparsableSearchQueryValues(CapturedOutput output) throws Exception {
		RawResponse response = send("GET /api/v1/search/accommodations?destination=" + SECRET + "%zz", "");

		assertError(response, 400, "C004");
		assertThat(output).contains("Request parameters could not be parsed").doesNotContain(SECRET);
		then(accommodationSearchService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("JSON 본문 API에 보낸 boundary 없는 multipart는 로그인 없이 보내도 해석하지 않고 415(C011)로 응답한다")
	void rejectsMultipartOnJsonApi() throws Exception {
		assertError(send("POST /api/v1/auth/login", "x", "Content-Type: multipart/form-data"), 415, "C011");
		then(authService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"multipart/form-data", "multipart/form-data; boundary=" + BOUNDARY})
	@DisplayName("이미지 업로드의 깨진 multipart(boundary 없음, 중간에 끊김)는 500 대신 서비스 호출 없이 400(C001)이고 error.data는 null이다")
	void rejectsMalformedUploadMultipart(String contentType) throws Exception {
		signIn();

		RawResponse response = send("POST /api/v1/accommodations/1/images",
			"--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"images\"; filename=\"a.png\"\r\n",
			"Content-Type: " + contentType, "Cookie: SESSION_ID=" + SESSION_ID);

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
		then(accommodationImageService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"PUT /api/v1/search/accommodations|405|C002|",
		"GET /api/v1/accommodations/abc/availability|400|C004|accommodationId",
		"GET /api/v1/accommodations/1/availability?=x|400|C004|",
		"PUT /api/v1/accommodations/1/images|405|C002|",
		"POST /api/v1/accommodations/abc/images|400|C004|accommodationId",
		"POST /api/v1/reviews/1/images?x2_unknown=1|400|C001|x2_unknown"})
	@DisplayName("깨진 multipart는 핸들러를 정한 뒤 늦게 해석해 지원하지 않는 메서드(405)와 경로·쿼리 형식 오류가 먼저다")
	void answersMethodPathAndQueryBeforeMalformedMultipart(String requestLine, int status, String code, String field)
		throws Exception {
		signIn();

		RawResponse response = send(requestLine, "x", "Content-Type: multipart/form-data",
			"Cookie: SESSION_ID=" + SESSION_ID);

		assertError(response, status, code);
		JsonNode data = mapper.readTree(response.body()).at("/error/data");
		if (field == null) {
			assertThat(data.isNull()).isTrue();
		} else {
			assertThat(data.at("/0/field").asString()).isEqualTo(field);
		}
		then(accommodationImageService).shouldHaveNoInteractions();
		then(reviewImageService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"PUT /api/v1/accommodations/1/images|405|C002",
		"POST /api/v1/accommodations/abc/images|400|C004",
		"POST /api/v1/accommodations/1/images?x2_unknown=1|400|C001",
		"POST /api/v1/accommodations/1/images|413|I009"})
	@DisplayName("요청 전체 한도(20MiB)를 넘는다고 선언한 multipart도 지원하지 않는 메서드(405)와 경로·쿼리 형식 오류가 413(I009)보다 먼저다")
	void answersMethodPathAndQueryBeforeUploadSizeLimit(String requestLine, int status, String code)
		throws Exception {
		signIn();

		// 헤더만 보내고 본문은 보내지 않음, 앱이 본문을 읽지 않고 답하는지 확인
		RawResponse response = sendRaw(requestLine + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n"
			+ "Content-Type: multipart/form-data; boundary=" + BOUNDARY + "\r\n"
			+ "Content-Length: " + (21 * 1024 * 1024) + "\r\nCookie: SESSION_ID=" + SESSION_ID + "\r\n\r\n");

		assertError(response, status, code);
		then(accommodationImageService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"file|a.png|images", "memberId||images"})
	@DisplayName("이미지 업로드의 images 밖 이름의 파트는 실제 multipart 해석에서도 서비스 호출 없이 400(C001)과 그 이름이다")
	void rejectsUnregisteredPartsOfRealMultipart(String name, String fileName, String registered) throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST /api/v1/accommodations/1/images", part(registered, "a.png"),
			part(name, fileName));

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data/0/field").asString()).isEqualTo(name);
		then(accommodationImageService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"/api/v1/accommodations/1/images|'images '",
		"/api/v1/reviews/1/images|' photos '"})
	@DisplayName("이미지 업로드의 앞뒤 공백이 붙은 이름의 파일 파트는 웹 서버가 공백을 지워도 보낸 이름 그대로 등록되지 않은 파트 400(C001)이고 서비스를 부르지 않는다")
	void rejectsPartNamesWithSurroundingSpaces(String path, String name) throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST " + path, part("images", "a.png"), part(name, "b.png"));

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data")).isEqualTo(mapper.readTree(
			"[{\"field\":\"" + name + "\",\"reason\":\"등록되지 않은 파트입니다.\"}]"));
		then(accommodationImageService).shouldHaveNoInteractions();
		then(reviewImageService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("이미지 업로드에 공백이 붙은 images 파일만 보내면 그 이름의 등록되지 않은 파트와 빠진 images 두 항목이다")
	void rejectsOnlySpacedImagesPart() throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST /api/v1/accommodations/1/images", part("images ", "a.png"));

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data")).isEqualTo(mapper.readTree("""
			[{"field":"images","reason":"필수 입력 항목입니다."},{"field":"images ","reason":"등록되지 않은 파트입니다."}]
			"""));
		then(accommodationImageService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"name*=UTF-8''images", "name*=UTF-8''images%20"})
	@DisplayName("이미지 업로드의 name 없이 name*(RFC 2231)만 있는 파트는 이름을 읽지 못한 깨진 multipart로 서비스 호출 없이 400(C001)이고 error.data는 null이다")
	void rejectsPartsWithoutPlainName(String nameParameter) throws Exception {
		signIn();

		RawResponse response = send("POST /api/v1/accommodations/1/images", "--" + BOUNDARY
			+ "\r\nContent-Disposition: form-data; " + nameParameter + "; filename=\"a.png\"\r\n"
			+ "Content-Type: image/png\r\n\r\nPNG\r\n--" + BOUNDARY + "--\r\n",
			"Content-Type: multipart/form-data; boundary=" + BOUNDARY, "Cookie: SESSION_ID=" + SESSION_ID);

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
		then(accommodationImageService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("extendedNameParts")
	@DisplayName("이미지 업로드의 name*(RFC 2231) 매개변수가 있는 파트는 name과의 순서, 이름 대소문자와 관계없이 이름을 하나로 정할 수 없는 깨진 multipart로 정상 파일이 함께 와도 서비스 호출 없이 400(C001)이고 error.data는 null이다")
	void rejectsPartsWithExtendedName(String path, String nameParameters) throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST " + path, part("images", "a.png"),
			filePart(nameParameters, "b.png"));

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
		then(accommodationImageService).shouldHaveNoInteractions();
		then(reviewImageService).shouldHaveNoInteractions();
	}

	static Stream<Arguments> extendedNameParts() {
		return Stream.of("/api/v1/accommodations/1/images", "/api/v1/reviews/1/images").flatMap(path -> Stream.of(
			Arguments.of(path, "name=\"images\"; name*=UTF-8''photos"),
			Arguments.of(path, "name*=UTF-8''photos; name=\"images\""),
			Arguments.of(path, "name=\"images\"; NAME* =UTF-8''images")));
	}

	@Test
	@DisplayName("이미지 업로드의 RFC 2047로 인코딩한 name은 웹 서버가 풀어 읽은 이름과 앞뒤 공백 말고도 달라 이름을 하나로 정할 수 없는 깨진 multipart로 서비스 호출 없이 400(C001)이고 error.data는 null이다")
	void rejectsPartsWhoseNameDiffersFromServerName() throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST /api/v1/accommodations/1/images", part("images", "a.png"),
			filePart("name=\"=?UTF-8?B?aW1hZ2Vz?=\"", "b.png"));

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
		then(accommodationImageService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"/api/v1/accommodations/1/images", "/api/v1/reviews/1/images"})
	@DisplayName("이미지 업로드의 filename 따옴표 안에 든 name*=(;와 역슬래시로 이스케이프한 따옴표 뒤)는 매개변수가 아니라 그 파일을 서비스에 넘긴다")
	void acceptsExtendedNameInsideQuotedFileName(String path) throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST " + path, filePart("name=\"images\"", "a\\\"; name*=UTF-8''b.png"));

		assertThat(response.status()).as(response.body()).isEqualTo(201);
		if (path.contains("accommodations")) {
			then(accommodationImageService).should().uploadImages(eq(1L), argThat(files -> files.size() == 1), eq(10L));
		} else {
			then(reviewImageService).should().uploadReviewImages(eq(1L), argThat(files -> files.size() == 1), eq(10L));
		}
	}

	@Test
	@DisplayName("이미지 업로드에 images 없이 다른 이름의 파일만 보내면 실제 multipart 해석에서도 서비스 호출 없이 400(C001)과 그 이름·images 두 항목이다")
	void rejectsUploadWithoutImagesPart() throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST /api/v1/accommodations/1/images", part("file", "a.png"));

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data")).isEqualTo(mapper.readTree("""
			[{"field":"file","reason":"등록되지 않은 파트입니다."},{"field":"images","reason":"필수 입력 항목입니다."}]
			"""));
		then(accommodationImageService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("이미지 업로드의 images 파트가 파일이 아닌 텍스트 값이면 서비스 호출 없이 400(C001)과 images다")
	void rejectsTextImagesPart() throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST /api/v1/reviews/1/images", part("images", null));

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data/0/field").asString()).isEqualTo("images");
		then(reviewImageService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("images 파일 파트만 보낸 업로드는 관문 뒤에 해석한 파일을 서비스에 넘겨 201이다")
	void passesImagePartsOfRealMultipart() throws Exception {
		signIn();

		RawResponse response = sendMultipart("POST /api/v1/accommodations/1/images", part("images", "a.png"),
			part("images", "b.png"));

		assertThat(response.status()).as(response.body()).isEqualTo(201);
		then(accommodationImageService).should().uploadImages(eq(1L), argThat(files -> files.size() == 2), eq(10L));
	}

	@ParameterizedTest
	@ValueSource(strings = {"multipart/form-data; boundary=" + BOUNDARY, "application/x-www-form-urlencoded"})
	@DisplayName("본문 없는 API의 multipart·폼 본문 값은 쿼리로 읽히지 않고 서비스 호출 없이 본문 거절 400(C001)이며 error.data는 null이다")
	void rejectsBodyValuesOnBodylessApi(String contentType) throws Exception {
		signIn();
		String body = contentType.startsWith("multipart/")
			? "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"wishlistId\"\r\n\r\n0\r\n--"
				+ BOUNDARY + "--\r\n"
			: "wishlistId=0";

		RawResponse response = send("GET /api/v1/members/wishlists/membership?accommodationId=1", body,
			"Content-Type: " + contentType, "Cookie: SESSION_ID=" + SESSION_ID);

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data").isNull()).isTrue();
		then(wishlistService).shouldHaveNoInteractions();
	}

	// PR6(커서)·PR7(검색 쿼리)이 이 둘을 입력 관문의 쿼리 단계로 옮기면 본문이 있어도 C010·C004로 바뀜
	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"/api/v1/accommodations/1/reviews?cursor=x|C010|cursor",
		"/api/v1/search/accommodations?adultOccupancy=abc|C004|adultOccupancy"})
	@DisplayName("PR6·PR7에서 바뀜: 지금은 풀 수 없는 커서(C010)와 검색 조건의 형 오류(C004)를 인자 해석에서 판정해 본문 없는 API의 본문 거절보다 늦고, 본문이 함께 오면 400(C001)·error.data null이다")
	void judgesCursorAndSearchQueryAfterBodyUntilPr6AndPr7(String target, String code, String field)
		throws Exception {
		RawResponse withoutBody = send("GET " + target, "");
		RawResponse withBody = send("GET " + target, "x");

		assertError(withoutBody, 400, code);
		assertThat(mapper.readTree(withoutBody.body()).at("/error/data/0/field").asString()).isEqualTo(field);
		assertError(withBody, 400, "C001");
		assertThat(mapper.readTree(withBody.body()).at("/error/data").isNull()).isTrue();
		then(reviewService).shouldHaveNoInteractions();
		then(accommodationSearchService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("본문 없는 API에 Content-Length 없이 chunked로 보낸 본문도 1바이트 이상이면 400(C001)이다")
	void rejectsChunkedBodiesOnBodylessApi() throws Exception {
		RawResponse response = sendRaw("GET /api/v1/common-codes/AMENITY_TYPE HTTP/1.1\r\nHost: 127.0.0.1:" + port
			+ "\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
			+ "2\r\n{}\r\n0\r\n\r\n");

		assertError(response, 400, "C001");
		then(commonCodeService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"Transfer-Encoding: chunked\r\nContent-Type: application/json\r\n", "Content-Length: 0\r\n"
		+ "Content-Type: text/plain\r\n", ""})
	@DisplayName("본문 없는 API는 chunked 0바이트, Content-Length: 0, 길이 헤더 없음을 모두 본문 없음으로 받는다")
	void passesEmptyBodiesOnBodylessApi(String headers) throws Exception {
		String body = headers.startsWith("Transfer-Encoding") ? "0\r\n\r\n" : "";

		RawResponse response = sendRaw("GET /api/v1/common-codes/AMENITY_TYPE HTTP/1.1\r\nHost: 127.0.0.1:" + port
			+ "\r\n" + headers + "Connection: close\r\n\r\n" + body);

		assertThat(response.status()).as(response.body()).isEqualTo(200);
		then(commonCodeService).should().getCodes("AMENITY_TYPE");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"/api/v1/common-codes/AMENITY_TYPE||200",
		"/api/v1/common-codes/AMENITY_TYPE|x|400",
		"/api/v1/accommodations/1/reviews||200", "/api/v1/accommodations/1/reviews|x|400"})
	@DisplayName("공개 GET의 HEAD는 빈 본문·1바이트 본문 모두 같은 GET과 같은 상태·Content-Type이고 응답 본문은 0바이트다")
	void answersHeadLikeGetWithAndWithoutBody(String path, String body, int status) throws Exception {
		given(reviewService.getReviews(eq(1L), any(), eq(ReviewSortType.LATEST)))
			.willReturn(new ReviewPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));
		String sent = body == null ? "" : body;

		RawResponse get = send("GET " + path, sent);
		RawResponse head = send("HEAD " + path, sent);

		assertThat(get.status()).as(get.body()).isEqualTo(status);
		assertThat(get.body()).isNotEmpty();
		assertThat(head.status()).isEqualTo(get.status());
		assertThat(head.contentType()).isEqualTo(get.contentType());
		assertThat(head.body()).isEmpty();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"/api/v1/members/wishlists/membership?accommodationId=1|Content-Length: 0",
		"/api/v1/members/wishlists/membership?accommodationId=1|",
		"/api/v1/members/wishlists/membership?accommodationId=1|Transfer-Encoding: chunked",
		"/api/v1/accommodations/1/reviews|Content-Length: 0", "/api/v1/accommodations/1/reviews|",
		"/api/v1/accommodations/1/reviews|Transfer-Encoding: chunked"})
	@DisplayName("본문 없는 API는 0바이트 본문에 boundary 없는 multipart Content-Type이 붙어도 multipart를 해석하지 않고 200이다")
	void ignoresMultipartContentTypeOfEmptyBodiesOnBodylessApi(String target, String lengthHeader) throws Exception {
		signIn();
		given(wishlistService.getMembership(10L, 1L, null)).willReturn(new WishlistMembership(false, null, false));
		given(reviewService.getReviews(eq(1L), any(), eq(ReviewSortType.LATEST)))
			.willReturn(new ReviewPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));
		String length = lengthHeader == null ? "" : lengthHeader + "\r\n";
		String body = length.startsWith("Transfer-Encoding") ? "0\r\n\r\n" : "";

		RawResponse response = sendRaw("GET " + target + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n"
			+ "Content-Type: multipart/form-data\r\n" + length + "Cookie: SESSION_ID=" + SESSION_ID
			+ "\r\nConnection: close\r\n\r\n" + body);

		assertThat(response.status()).as(response.body()).isEqualTo(200);
	}

	@Test
	@DisplayName("이미지 업로드의 0바이트 본문에 boundary 없는 multipart Content-Type은 서비스 호출 없이 400(C001)이다")
	void rejectsEmptyUploadMultipartWithoutBoundary() throws Exception {
		signIn();

		RawResponse response = send("POST /api/v1/reviews/1/images", "", "Content-Type: multipart/form-data",
			"Cookie: SESSION_ID=" + SESSION_ID);

		assertError(response, 400, "C001");
		then(reviewImageService).shouldHaveNoInteractions();
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("emptyCharsetRequests")
	@DisplayName("값 없는 charset(charset, charset=, charset=\"\")을 선언해도 500 없이 본문 없는 API는 200, JSON 본문 API는 415(C011), 로그인 필요 API는 401(M004), 관리자 API는 403(M006)이다")
	void answersEmptyCharsetsWithoutServerError(String charset, String requestLine, String contentType, String body,
		int status, String code) throws Exception {
		signIn();

		RawResponse response = send(requestLine, body, "Content-Type: " + contentType + "; " + charset,
			"Cookie: SESSION_ID=" + (requestLine.contains("/members/") ? "x2-signed-out" : SESSION_ID));

		if (code == null) {
			assertThat(response.status()).as(response.body()).isEqualTo(status);
		} else {
			assertError(response, status, code);
		}
	}

	static Stream<Arguments> emptyCharsetRequests() {
		return Stream.of("charset", "charset=", "charset=\"\"").flatMap(charset -> Stream.of(
			Arguments.of(charset, "GET /api/v1/common-codes/AMENITY_TYPE", "text/plain", "", 200, null),
			Arguments.of(charset, "GET /api/v1/members/wishlists", "text/plain", "", 401, "M004"),
			Arguments.of(charset, "GET /api/v1/admin/payment-operations/manual-review", "text/plain", "", 403,
				"M006")));
	}

	@ParameterizedTest
	@ValueSource(strings = {"charset", "charset=", "charset=\"\"", "version=1", "charset=ISO-8859-1; charset=UTF-8",
		"charset=UTF-8; charset=UTF-8", "charset=UTF-8; version=\"a\\\\\"", "\"charset", "charset=\"UTF-8;x\"",
		"charset = UTF-8", "charset =UTF-8", "charset= UTF-8"})
	@DisplayName("JSON 본문 API에 charset=UTF-8 하나 밖의 매개변수(값 없는 charset, 다른 매개변수, 두 번 온 charset, 닫히지 않은 따옴표, 따옴표 안의 ;, = 주변 공백)를 선언하면 500 없이 415(C011)다")
	void rejectsOtherParametersOnJsonApi(String parameters) throws Exception {
		RawResponse response = send("POST /api/v1/auth/login",
			"{\"email\":\"x2@example.invalid\",\"password\":\"wrong-password\"}",
			"Content-Type: application/json; " + parameters);

		assertError(response, 415, "C011");
		then(authService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"application/json; charset=UTF-8|application/json; charset=ISO-8859-1",
		"application/json|application/json", "application/json|text/plain"})
	@DisplayName("JSON 본문 API에 Content-Type 헤더를 두 줄 보내면 첫 줄이 맞아도 본문을 읽지 않고 415(C011)다")
	void rejectsRepeatedContentTypeOnJsonApi(String first, String second) throws Exception {
		RawResponse response = send("POST /api/v1/members", SIGNUP_BODY, "Content-Type: " + first,
			"Content-Type: " + second);

		assertError(response, 415, "C011");
		then(memberService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"charset|201", "charset=|415", "charset=\"\"|415"})
	@DisplayName("이미지 업로드에 값 없는 charset을 선언해도 500이 아니다(값 없는 이름만은 무시, = 뒤가 빈 값은 Content-Type을 읽지 못한 415)")
	void answersEmptyCharsetsOnUploadWithoutServerError(String charset, int status) throws Exception {
		signIn();

		RawResponse response = send("POST /api/v1/accommodations/1/images",
			part("images", "a.png") + "--" + BOUNDARY + "--\r\n",
			"Content-Type: multipart/form-data; boundary=" + BOUNDARY + "; " + charset,
			"Cookie: SESSION_ID=" + SESSION_ID);

		assertThat(response.status()).as(response.body()).isEqualTo(status);
	}

	@ParameterizedTest
	@ValueSource(strings = {"ISO-8859-1", "x-unknown"})
	@DisplayName("UTF-8이 아닌 charset(모르는 이름 포함)을 선언한 JSON 본문은 다른 글자로 다시 읽지 않고 415(C011)로 거절한다")
	void rejectsNonUtf8Charset(String charset) throws Exception {
		RawResponse response = send("POST /api/v1/members", SIGNUP_BODY,
			"Content-Type: application/json; charset=" + charset);

		assertError(response, 415, "C011");
		then(memberService).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"application/json", "application/json; charset=UTF-8", "application/json;charset=utf-8",
		"application/json ;Charset=\"UTF-8\"", "application/json;"})
	@DisplayName("charset이 없거나 UTF-8인 JSON 본문(빈 매개변수 자리, ; 앞뒤 공백, 이름·값의 대소문자, 값의 따옴표 포함)의 UTF-8 바이트는 바뀌지 않고 서비스에 넘어간다")
	void keepsUtf8BytesOfJsonBody(String contentType) throws Exception {
		RawResponse response = send("POST /api/v1/members", SIGNUP_BODY, "Content-Type: " + contentType);

		assertThat(response.status()).as(response.body()).isEqualTo(201);
		then(memberService).should().createMember(argThat(member -> member.nickname().equals("café 여행")));
	}

	@Test
	@DisplayName("Idempotency-Key 헤더가 두 번 오면 실제 요청에서도 본문을 읽기 전에 400(C001)과 Idempotency-Key다")
	void rejectsRepeatedIdempotencyKey() throws Exception {
		signIn();

		RawResponse response = send("POST /api/v1/reservations",
			"{\"quote_uid\":\"00000000-0000-0000-0000-000000000001\"}",
			"Content-Type: application/json", "Idempotency-Key: checkout-0001", "Idempotency-Key: checkout-0002",
			"Cookie: SESSION_ID=" + SESSION_ID);

		assertError(response, 400, "C001");
		assertThat(mapper.readTree(response.body()).at("/error/data/0/field").asString()).isEqualTo("Idempotency-Key");
		then(reservationCheckoutService).shouldHaveNoInteractions();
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

	@ParameterizedTest(name = "[{index}] Content-Type: {0}")
	@MethodSource("containerErrorContentTypes")
	@DisplayName("Tomcat이 막은 TRACE의 /error 응답은 값 없는·잘못된 charset을 선언해도 Allow 헤더를 남긴 공통 봉투의 405(C002)이고 그 charset 값을 로그에 남기지 않는다")
	void answersTraceWithEnvelope(String contentType, CapturedOutput output) throws Exception {
		RawResponse response = send("TRACE /api/v1/common-codes/AMENITY_TYPE", "", contentTypeHeaders(contentType));

		assertError(response, 405, "C002");
		assertThat(response.headers()).containsPattern("(?im)^Allow: .*GET");
		assertThat(output).doesNotContain(CHARSET_MARKER);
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

	@ParameterizedTest(name = "[{index}] {0} Content-Type: {1}")
	@MethodSource("containerNotFoundRequests")
	@DisplayName("컨테이너가 404로 막은 경로와 오류 전달 없이 부른 /error는 값 없는·잘못된 charset을 선언해도 공통 봉투의 404(R000)이고 그 charset 값을 로그에 남기지 않는다")
	void answersContainerNotFoundWithEnvelope(String path, String contentType, CapturedOutput output)
		throws Exception {
		RawResponse response = send("GET " + path, "", contentTypeHeaders(contentType));

		assertError(response, 404, "R000");
		assertThat(response.body()).doesNotContain("WEB-INF").doesNotContain("timestamp");
		assertThat(output).doesNotContain(CHARSET_MARKER);
	}

	// Content-Type 없음, 값 없는 charset 셋, 인코딩 이름이 될 수 없는 charset(식별용 문자열 포함)
	static Stream<String> containerErrorContentTypes() {
		return Stream.of("", "text/plain; charset", "text/plain; charset=", "text/plain; charset=\"\"",
			"text/plain; charset=\"" + CHARSET_MARKER + " x\"");
	}

	static Stream<Arguments> containerNotFoundRequests() {
		return Stream.of("/WEB-INF/web.xml", "/error")
			.flatMap(path -> containerErrorContentTypes().map(contentType -> Arguments.of(path, contentType)));
	}

	private static String[] contentTypeHeaders(String contentType) {
		return contentType.isEmpty() ? new String[0] : new String[] {"Content-Type: " + contentType};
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

	// 이미지 업로드 multipart 본문을 만들어 세션 쿠키와 함께 보냄
	private RawResponse sendMultipart(String requestLine, String... parts) throws IOException {
		return send(requestLine, String.join("", parts) + "--" + BOUNDARY + "--\r\n",
			"Content-Type: multipart/form-data; boundary=" + BOUNDARY, "Cookie: SESSION_ID=" + SESSION_ID);
	}

	// Content-Disposition의 이름 매개변수를 그대로 적은 파일 파트 하나
	private static String filePart(String nameParameters, String fileName) {
		return "--" + BOUNDARY + "\r\nContent-Disposition: form-data; " + nameParameters + "; filename=\"" + fileName
			+ "\"\r\nContent-Type: image/png\r\n\r\nPNG\r\n";
	}

	// multipart 파트 하나, 파일 이름이 없으면 텍스트 파트
	private static String part(String name, String fileName) {
		return "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"" + name + "\""
			+ (fileName == null ? "" : "; filename=\"" + fileName + "\"\r\nContent-Type: image/png") + "\r\n\r\n"
			+ (fileName == null ? "abc" : "PNG") + "\r\n";
	}

	// 요청 줄과 헤더를 그대로 써 응답 하나를 읽음
	// 응답 길이(Content-Length·chunked)를 알면 연결이 닫히기를 기다리지 않음, 보내지 않은 본문을 Tomcat이 기다려도 응답만 확인
	private RawResponse sendRaw(String request) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(5000);
			OutputStream out = socket.getOutputStream();
			out.write(request.getBytes(StandardCharsets.UTF_8));
			out.flush();
			InputStream in = socket.getInputStream();
			ByteArrayOutputStream received = new ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			for (int read = in.read(buffer); read != -1; read = in.read(buffer)) {
				received.write(buffer, 0, read);
				RawResponse response = RawResponse.fromComplete(received.toByteArray());
				if (response != null) {
					return response;
				}
			}
			return RawResponse.fromClosed(received.toByteArray());
		}
	}

	private record RawResponse(int status, String headers, String contentType, String body) {

		// 길이를 알 수 있고 다 받은 응답, 아니면 null
		static RawResponse fromComplete(byte[] response) {
			int headerEnd = indexOf(response, HEADER_END, 0);
			if (headerEnd == -1) {
				return null;
			}
			String headers = new String(response, 0, headerEnd, StandardCharsets.ISO_8859_1);
			int bodyStart = headerEnd + HEADER_END.length;
			String length = header(headers, "Content-Length");
			if (!length.isEmpty()) {
				int end = bodyStart + Integer.parseInt(length);
				return response.length < end ? null : of(headers, Arrays.copyOfRange(response, bodyStart, end));
			}
			if (header(headers, "Transfer-Encoding").equalsIgnoreCase("chunked")) {
				byte[] body = readChunks(response, bodyStart);
				return body == null ? null : of(headers, body);
			}
			return null;
		}

		// 연결이 닫힐 때까지 받은 응답(길이 없는 HTTP/1.0 응답)
		static RawResponse fromClosed(byte[] response) {
			int headerEnd = indexOf(response, HEADER_END, 0);
			return of(new String(response, 0, headerEnd, StandardCharsets.ISO_8859_1),
				Arrays.copyOfRange(response, headerEnd + HEADER_END.length, response.length));
		}

		private static RawResponse of(String headers, byte[] body) {
			return new RawResponse(Integer.parseInt(headers.split("\r\n")[0].split(" ")[1]), headers,
				header(headers, "Content-Type"), new String(body, StandardCharsets.UTF_8));
		}

		private static String header(String headers, String name) {
			for (String line : headers.split("\r\n")) {
				if (line.regionMatches(true, 0, name + ":", 0, name.length() + 1)) {
					return line.substring(name.length() + 1).trim();
				}
			}
			return "";
		}

		// chunked 본문의 조각을 이어 붙인 바이트, 마지막 조각까지 오지 않았으면 null
		private static byte[] readChunks(byte[] response, int position) {
			ByteArrayOutputStream content = new ByteArrayOutputStream();
			while (true) {
				int lineEnd = indexOf(response, CRLF, position);
				if (lineEnd == -1) {
					return null;
				}
				int size = Integer.parseInt(new String(response, position, lineEnd - position,
					StandardCharsets.ISO_8859_1).trim(), 16);
				int dataStart = lineEnd + CRLF.length;
				if (size == 0) {
					return content.toByteArray();
				}
				if (response.length < dataStart + size + CRLF.length) {
					return null;
				}
				content.write(response, dataStart, size);
				position = dataStart + size + CRLF.length;
			}
		}

		private static int indexOf(byte[] source, byte[] target, int from) {
			for (int index = from; index <= source.length - target.length; index++) {
				if (Arrays.equals(source, index, index + target.length, target, 0, target.length)) {
					return index;
				}
			}
			return -1;
		}
	}

	@Configuration(proxyBeanMethods = false)
	@ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
		MultipartAutoConfiguration.class, HttpEncodingAutoConfiguration.class, ErrorMvcAutoConfiguration.class})
	@Import({ControllerTestApplication.class, ApiErrorController.class, ContainerErrorReportCustomizer.class})
	static class Application {}
}
