package kr.kro.airbob;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 운영 MVC 설정과 실제 JPA 저장소를 함께 올린 전체 앱의 내장 Tomcat 기동 확인
 * 다른 컨텍스트 테스트는 모의 웹 환경이거나, 내장 Tomcat을 쓰더라도 필요한 빈만 넣은 전용 앱이라
 * 서버 시작 때 먼저 만드는 필터 등록 빈이 JPA까지 끌어오는 경로를 타지 않음
 * Spring Boot 4 전환 때 이 경로에서만 EntityManager 빈을 찾지 못해 운영 배포가 시작 실패
 * 공유 MySQL 안의 빈 데이터베이스를 써, 앱 시작 때 Flyway가 처음부터 마이그레이션하는 경로도 함께 확인
 */
// ANSI 색을 끄고 운영 docker 로그와 같은 조건에서 로그 열을 확인
// 공유 Redis 고정이 환경 변수 같은 낮은 우선순위의 다른 Redis 설정을 이기는지 보려고 엉뚱한 값을 함께 넣음
@SpringBootTest(properties = {"spring.cloud.aws.s3.enabled=false", "spring.output.ansi.enabled=never",
	"spring.data.redis.url=redis://unreachable.invalid:1", "accommodation.detail-cache.redis.username=outside",
	"accommodation.detail-cache.redis.password=outside"}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@MockElasticsearchAndS3
@ExtendWith(OutputCaptureExtension.class)
// 내장 Tomcat과 스케줄러가 도는 전체 앱 컨텍스트를 클래스가 끝나면 닫음
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("앱 서버 시작 테스트")
class ApplicationServerStartupTest extends ContextTest {

	private static final String ALLOWED_ORIGIN = "http://localhost:3000";
	private static final int JSON_BODY_LIMIT = 1024 * 1024;

	private static final String DATABASE_NAME = "airbobdb_server_startup";
	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase(DATABASE_NAME);

	@Autowired
	private Environment environment;

	@Autowired
	private Flyway flyway;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private SessionRedisRepository sessions;

	@LocalServerPort
	private int port;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", DATABASE::jdbcUrl);
		registry.add("spring.datasource.username", DATABASE::username);
		registry.add("spring.datasource.password", DATABASE::password);
		registry.add("spring.flyway.url", DATABASE::jdbcUrl);
		registry.add("spring.flyway.user", DATABASE::username);
		registry.add("spring.flyway.password", DATABASE::password);
		// 환경 변수의 Redis URL·인증 정보 대신 공유 Redis를 쓰도록 고정(SharedContainers.PropertiesInitializer와 같음)
		for (String prefix : List.of("spring.data.redis", "accommodation.detail-cache.redis")) {
			registry.add(prefix + ".host", SharedContainers.REDIS::getHost);
			registry.add(prefix + ".port", () -> SharedContainers.REDIS.getMappedPort(6379));
		}
		registry.add("spring.data.redis.url",
			() -> "redis://" + SharedContainers.REDIS.getHost() + ":" + SharedContainers.REDIS.getMappedPort(6379));
		registry.add("accommodation.detail-cache.redis.username", () -> "");
		registry.add("accommodation.detail-cache.redis.password", () -> "");
	}

	@Test
	@DisplayName("내장 Tomcat으로 앱 전체가 시작되고 CORS 다음 세션 인증 필터가 요청을 거절한다")
	void startsTheEmbeddedServerAndAppliesTheRegisteredFilters(CapturedOutput output) throws Exception {
		// 세션이 필요한 경로를 세션 없이 호출: 서버 기동, 세션 필터 등록, 그보다 앞선 CORS 필터를 한 요청으로 확인
		HttpResponse<String> response = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/wishlists"))
				.header("Origin", ALLOWED_ORIGIN)
				.GET()
				.build(),
			HttpResponse.BodyHandlers.ofString());

		assertThat(response.statusCode()).isEqualTo(401);
		assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED_ORIGIN);
		// 핸들러의 @CurrentMemberId 처리도 같은 401을 내므로 세션 필터가 거절했는지는 필터 로그로 확인
		assertThat(output).contains("[SessionAuthFilter] Authentication required (401): GET /api/v1/members/wishlists");
		// 테스트 프로필의 logback 파일로 초기화하고, 요청 처리 중 로그는 트레이싱이 MDC에 넣은 traceId·spanId와 스레드 이름을 열로 남김
		assertThat(environment.getProperty("logging.config")).isEqualTo("classpath:logback/logback-test.xml");
		assertThat(output.getOut()).containsPattern(
			"(?m)^\\d{4}-\\d{2}-\\d{2}T[^|]+Z\\|[^|]+\\|[0-9a-f]{32},[0-9a-f]{16}\\|[^|]{15}\\|.*"
				+ "\\[SessionAuthFilter\\] Authentication required \\(401\\): GET /api/v1/members/wishlists$");
	}

	@Test
	@DisplayName("관리자 인가 필터가 세션 필터 다음, 핸들러 조회 전에 돌아 일반 회원의 지원하지 않는 메서드 요청을 405 대신 403(M006)으로 거절한다")
	void rejectsMemberOnAdminPathBeforeMethodCheck() throws Exception {
		// 이 테스트만 쓰는 빈 데이터베이스라 고정 ID로 일반 회원 하나를 만듦
		jdbc.update("""
			INSERT INTO member (id, nickname, status, role, updated_at)
			VALUES (10, '일반 회원', 'ACTIVE', 'MEMBER', NOW(6))
			""");
		String sessionId = UUID.randomUUID().toString();
		sessions.saveSession(sessionId, 10L);
		try {
			// 관리자 쿠폰 경로는 POST만 있어 GET은 MVC에서라면 405
			HttpResponse<String> response = HttpClient.newHttpClient().send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/coupons"))
					.header("Cookie", "SESSION_ID=" + sessionId)
					.GET()
					.build(),
				HttpResponse.BodyHandlers.ofString());

			assertThat(response.statusCode()).isEqualTo(403);
			assertThat(response.body()).contains("\"code\":\"M006\"");
			assertThat(response.headers().firstValue("Allow")).isEmpty();
		} finally {
			sessions.deleteSession(sessionId);
		}
	}

	@Test
	@DisplayName("20MB를 넘는 multipart를 관리자 경로에 보내면 일반 회원은 413 대신 403, 관리자는 413을 받는다")
	void rejectsMemberOnAdminPathBeforeMultipartSizeCheck() throws Exception {
		jdbc.update("""
			INSERT INTO member (id, nickname, status, role, updated_at)
			VALUES (20, '큰 본문 회원', 'ACTIVE', 'MEMBER', NOW(6)), (21, '큰 본문 관리자', 'ACTIVE', 'ADMIN', NOW(6))
			""");
		String memberSession = UUID.randomUUID().toString();
		String adminSession = UUID.randomUUID().toString();
		sessions.saveSession(memberSession, 20L);
		sessions.saveSession(adminSession, 21L);
		try {
			assertThat(oversizedMultipartStatusLine(memberSession)).startsWith("HTTP/1.1 403");
			assertThat(oversizedMultipartStatusLine(adminSession)).startsWith("HTTP/1.1 413");
		} finally {
			sessions.deleteSession(memberSession);
			sessions.deleteSession(adminSession);
		}
	}

	@Test
	@DisplayName("1MiB를 넘는 JSON 본문을 관리자 경로에 보내면 일반 회원은 413 대신 403, 관리자는 413을 받는다")
	void rejectsMemberOnAdminPathBeforeJsonBodySizeCheck() throws Exception {
		jdbc.update("""
			INSERT INTO member (id, nickname, status, role, updated_at)
			VALUES (30, 'JSON 본문 회원', 'ACTIVE', 'MEMBER', NOW(6)), (31, 'JSON 본문 관리자', 'ACTIVE', 'ADMIN', NOW(6))
			""");
		String memberSession = UUID.randomUUID().toString();
		String adminSession = UUID.randomUUID().toString();
		sessions.saveSession(memberSession, 30L);
		sessions.saveSession(adminSession, 31L);
		try {
			// 본문 크기는 본문 인자를 읽을 때 판정하므로 본문까지 모두 보냄
			assertThat(postJson("/api/v1/admin/coupons", memberSession, loginBody(JSON_BODY_LIMIT + 1), false))
				.startsWith("HTTP/1.1 403")
				.contains("\"code\":\"M006\"");
			assertThat(postJson("/api/v1/admin/coupons", adminSession, loginBody(JSON_BODY_LIMIT + 1), false))
				.startsWith("HTTP/1.1 413")
				.contains("\"code\":\"C012\"");
		} finally {
			sessions.deleteSession(memberSession);
			sessions.deleteSession(adminSession);
		}
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = {
		"세션 없음|false|POST|application/json|401|M004",
		"관리자, 지원하지 않는 PUT|true|PUT|application/json|405|C002",
		"관리자, text/plain 본문|true|POST|text/plain|415|C011"})
	@DisplayName("1MiB를 넘는 본문을 관리자 경로에 보내도 401(세션 없음)·405(지원하지 않는 메서드)·415(JSON이 아닌 Content-Type)가 413보다 먼저이고 캠페인을 만들지 않는다")
	void answersEarlierFailuresBeforeJsonBodySizeCheck(String label, boolean admin, String method,
		String contentType, int status, String code) throws Exception {
		jdbc.update("""
			INSERT IGNORE INTO member (id, nickname, status, role, updated_at)
			VALUES (40, '순서 확인 관리자', 'ACTIVE', 'ADMIN', NOW(6))
			""");
		String adminSession = UUID.randomUUID().toString();
		sessions.saveSession(adminSession, 40L);
		try {
			// 본문 크기는 본문 인자를 읽을 때 판정하므로 본문까지 모두 보냄
			assertThat(send(method, "/api/v1/admin/coupons", admin ? adminSession : null, contentType,
				loginBody(JSON_BODY_LIMIT + 1), false))
				.startsWith("HTTP/1.1 " + status)
				.contains("\"code\":\"" + code + "\"");
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Integer.class)).isZero();
		} finally {
			sessions.deleteSession(adminSession);
		}
	}

	@Test
	@DisplayName("JSON 본문은 1MiB(1,048,576바이트)까지 읽고 1바이트라도 넘으면 Content-Length로 보내든 chunked로 보내든 413(C012)으로 답한다")
	void limitsJsonBodiesToOneMebibyte() throws IOException {
		// 공개 로그인 API, 한도 안의 본문은 빈 이메일·비밀번호의 필드 검증까지 가서 400(C001)
		for (boolean chunked : List.of(false, true)) {
			assertThat(postJson("/api/v1/auth/login", null, loginBody(JSON_BODY_LIMIT), chunked))
				.startsWith("HTTP/1.1 400")
				.contains("\"code\":\"C001\"");
			assertThat(postJson("/api/v1/auth/login", null, loginBody(JSON_BODY_LIMIT + 1), chunked))
				.startsWith("HTTP/1.1 413")
				.containsPattern("(?im)^Content-Type: application/json")
				.contains("\"code\":\"C012\"");
		}
	}

	@Test
	@DisplayName("앱 전체에서도 Tomcat이 앱 전에 거절한 경로와 /error로 보낸 오류를 HTML 대신 공통 봉투로 응답한다")
	void answersContainerErrorsWithTheEnvelope() throws IOException {
		assertThat(rawResponse("GET /api/v1/payments/%zz HTTP/1.0\r\n\r\n"))
			.startsWith("HTTP/1.1 400")
			.containsPattern("(?im)^Content-Type: application/json")
			.contains("\"code\":\"C004\"")
			.doesNotContain("<html");
		assertThat(rawResponse("GET /WEB-INF/web.xml HTTP/1.0\r\n\r\n"))
			.startsWith("HTTP/1.1 404")
			.contains("\"code\":\"R000\"")
			.doesNotContain("timestamp");
	}

	@ParameterizedTest
	@ValueSource(strings = {"charset", "charset=", "charset=\"\""})
	@DisplayName("값 없는 charset을 선언한 요청도 500 없이 공개 GET은 200, 세션 없는 요청은 401, Tomcat이 막은 TRACE는 405, /WEB-INF는 404이고 예외 로그를 남기지 않는다")
	void answersEmptyCharsetsWithoutServerError(String charset, CapturedOutput output) throws IOException {
		String contentType = "text/plain; " + charset;

		assertThat(send("GET", "/api/v1/common-codes/AMENITY_TYPE", null, contentType, new byte[0], false))
			.startsWith("HTTP/1.1 200");
		assertThat(send("GET", "/api/v1/members/wishlists", null, contentType, new byte[0], false))
			.startsWith("HTTP/1.1 401")
			.contains("\"code\":\"M004\"");
		assertThat(send("TRACE", "/api/v1/common-codes/AMENITY_TYPE", null, contentType, new byte[0], false))
			.startsWith("HTTP/1.1 405")
			.contains("\"code\":\"C002\"");
		assertThat(send("GET", "/WEB-INF/web.xml", null, contentType, new byte[0], false))
			.startsWith("HTTP/1.1 404")
			.contains("\"code\":\"R000\"");
		assertThat(output).doesNotContain("IllegalCharsetNameException", "Unhandled exception occurred");
	}

	@Test
	@DisplayName("앱 시작 때 Flyway가 이 테스트의 빈 데이터베이스에 마이그레이션을 모두 적용한다")
	void migratesItsEmptyDatabaseOnStartup() throws SQLException {
		// createDatabase가 비워 만들고 다른 누구도 마이그레이션하지 않는 데이터베이스라, 남은 것이 없으면 앱 시작 때 적용한 것
		try (Connection connection = flyway.getConfiguration().getDataSource().getConnection()) {
			assertThat(connection.getCatalog()).isEqualTo(DATABASE_NAME);
		}
		assertThat(flyway.info().applied()).isNotEmpty();
		assertThat(flyway.info().pending()).isEmpty();
	}

	@Test
	@DisplayName("다른 Redis URL·상세 캐시 인증 정보가 있어도 공유 Redis 주소와 인증 없음으로 시작한다")
	void pinsRedisToTheSharedContainer() {
		assertThat(environment.getProperty("spring.data.redis.url")).isEqualTo(
			"redis://" + SharedContainers.REDIS.getHost() + ":" + SharedContainers.REDIS.getMappedPort(6379));
		assertThat(environment.getProperty("accommodation.detail-cache.redis.username")).isEmpty();
		assertThat(environment.getProperty("accommodation.detail-cache.redis.password")).isEmpty();
	}

	// 요청을 소켓에 그대로 써 연결이 닫힐 때까지 응답을 읽음
	// 잘못된 퍼센트 인코딩은 Java HTTP 클라이언트가 보내지 않음
	private String rawResponse(String request) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(5000);
			socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
			socket.getOutputStream().flush();
			return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	// 로그인 본문 뒤를 공백으로 채워 정확히 size바이트로 맞춘 JSON
	private static byte[] loginBody(int size) {
		byte[] body = new byte[size];
		Arrays.fill(body, (byte)' ');
		byte[] json = "{\"email\":\"\",\"password\":\"\"}".getBytes(StandardCharsets.US_ASCII);
		System.arraycopy(json, 0, body, 0, json.length);
		return body;
	}

	// 본문을 Content-Length 또는 chunked(64KiB 조각)로 모두 보낸 뒤 연결이 닫힐 때까지 응답을 읽음
	// 세션 ID가 null이면 쿠키 없이 보냄
	private String postJson(String path, String sessionId, byte[] body, boolean chunked) throws IOException {
		return send("POST", path, sessionId, "application/json", body, chunked);
	}

	private String send(String method, String path, String sessionId, String contentType, byte[] body,
		boolean chunked) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(10000);
			OutputStream output = socket.getOutputStream();
			output.write((method + " " + path + " HTTP/1.1\r\n"
				+ "Host: 127.0.0.1:" + port + "\r\n"
				+ (sessionId == null ? "" : "Cookie: SESSION_ID=" + sessionId + "\r\n")
				+ "Content-Type: " + contentType + "\r\n"
				+ (chunked ? "Transfer-Encoding: chunked\r\n" : "Content-Length: " + body.length + "\r\n")
				+ "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
			if (!chunked) {
				output.write(body);
			} else {
				for (int offset = 0; offset < body.length; offset += 65536) {
					int length = Math.min(65536, body.length - offset);
					output.write((Integer.toHexString(length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
					output.write(body, offset, length);
					output.write("\r\n".getBytes(StandardCharsets.US_ASCII));
				}
				output.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
			}
			output.flush();
			return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	// 헤더만 보내 본문 크기 한도 판정을 받음
	// 큰 본문을 실제로 보내면 Tomcat의 swallow 한도가 연결을 끊어 응답을 받기 전에 끊길 수 있음(AccommodationUploadHttpTest와 같은 방식)
	private String oversizedMultipartStatusLine(String sessionId) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(5000);
			String headers = "POST /api/v1/admin/coupons HTTP/1.1\r\n"
				+ "Host: 127.0.0.1:" + port + "\r\n"
				+ "Cookie: SESSION_ID=" + sessionId + "\r\n"
				+ "Content-Type: multipart/form-data; boundary=admin-order-boundary\r\n"
				+ "Content-Length: " + (20 * 1024 * 1024 + 1) + "\r\nExpect: 100-continue\r\n\r\n";
			socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
			socket.getOutputStream().flush();
			BufferedReader reader = new BufferedReader(
				new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
			String status = reader.readLine();
			if (status != null && status.startsWith("HTTP/1.1 100")) {
				while (!reader.readLine().isEmpty()) {
					// 100 Continue 응답의 헤더를 건너뜀
				}
				status = reader.readLine();
			}
			return status;
		}
	}
}
