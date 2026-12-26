package kr.kro.airbob;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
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
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
				VALUES (10, '일반 회원', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6))
				""");
		String sessionId = UUID.randomUUID().toString();
		sessions.save(sessionId, 10L);
		try {
			// 발급 기록 재건 경로는 POST만 있어 GET은 MVC에서라면 405
			HttpResponse<String> response = HttpClient.newHttpClient().send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/admin/coupon-issuance/rebuild"))
					.header("Cookie", "SESSION_ID=" + sessionId)
					.GET()
					.build(),
				HttpResponse.BodyHandlers.ofString());

			assertThat(response.statusCode()).isEqualTo(403);
			assertThat(response.body()).contains("\"code\":\"M006\"");
			assertThat(response.headers().firstValue("Allow")).isEmpty();
		} finally {
			sessions.delete(sessionId);
		}
	}

	@Test
	@DisplayName("20MB를 넘는 multipart를 관리자 경로에 보내면 일반 회원은 413 대신 403, 관리자는 413을 받는다")
	void rejectsMemberOnAdminPathBeforeMultipartSizeCheck() throws Exception {
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
				VALUES (20, '큰 본문 회원', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6)), (21, '큰 본문 관리자', 'ACTIVE', 'ADMIN', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6))
				""");
		String memberSession = UUID.randomUUID().toString();
		String adminSession = UUID.randomUUID().toString();
		sessions.save(memberSession, 20L);
		sessions.save(adminSession, 21L);
		try {
			assertThat(oversizedMultipartStatusLine(memberSession)).startsWith("HTTP/1.1 403");
			assertThat(oversizedMultipartStatusLine(adminSession)).startsWith("HTTP/1.1 413");
		} finally {
			sessions.delete(memberSession);
			sessions.delete(adminSession);
		}
	}

	@Test
	@DisplayName("앱 전체에서도 /error로 보낸 오류는 공통 봉투로, Tomcat이 앱 전에 거절한 경로는 내부 정보 없는 기본 400으로 응답한다")
	void answersContainerErrorsWithoutInternals() throws IOException {
		assertThat(rawResponse("GET /api/v1/payments/%zz HTTP/1.0\r\n\r\n"))
			.startsWith("HTTP/1.1 400")
			.doesNotContainIgnoringCase("tomcat")
			.doesNotContain("payments", "Exception");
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

		assertThat(sendWithContentType("GET", "/api/v1/common-codes/AMENITY_TYPE", contentType))
			.startsWith("HTTP/1.1 200");
		assertThat(sendWithContentType("GET", "/api/v1/members/wishlists", contentType))
			.startsWith("HTTP/1.1 401")
			.contains("\"code\":\"M004\"");
		assertThat(sendWithContentType("TRACE", "/api/v1/common-codes/AMENITY_TYPE", contentType))
			.startsWith("HTTP/1.1 405")
			.contains("\"code\":\"C002\"");
		assertThat(sendWithContentType("GET", "/WEB-INF/web.xml", contentType))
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

	// 본문 없이 Content-Type만 선언한 요청을 보낸 뒤 연결이 닫힐 때까지 응답을 읽음
	private String sendWithContentType(String method, String path, String contentType) throws IOException {
		return rawResponse(method + " " + path + " HTTP/1.1\r\n"
			+ "Host: 127.0.0.1:" + port + "\r\n"
			+ "Content-Type: " + contentType + "\r\n"
			+ "Content-Length: 0\r\n"
			+ "Connection: close\r\n\r\n");
	}

	// 헤더만 보내 본문 크기 한도 판정을 받음
	// 큰 본문을 실제로 보내면 Tomcat의 swallow 한도가 연결을 끊어 응답을 받기 전에 끊길 수 있음(AccommodationUploadHttpTest와 같은 방식)
	private String oversizedMultipartStatusLine(String sessionId) throws IOException {
		try (Socket socket = new Socket("127.0.0.1", port)) {
			socket.setSoTimeout(5000);
			String headers = "POST /api/v1/admin/promotions/1/image HTTP/1.1\r\n"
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
