package kr.kro.airbob;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

/**
 * 운영 MVC 설정과 실제 JPA 저장소를 함께 올린 전체 앱의 내장 Tomcat 기동 확인
 * 다른 컨텍스트 테스트는 모의 웹 환경이거나, 내장 Tomcat을 쓰더라도 필요한 빈만 넣은 전용 앱이라
 * 서버 시작 때 먼저 만드는 필터 등록 빈이 JPA까지 끌어오는 경로를 타지 않음
 * Spring Boot 4 전환 때 이 경로에서만 EntityManager 빈을 찾지 못해 운영 배포가 시작 실패
 */
@Testcontainers
// ANSI 색을 끄고 운영 docker 로그와 같은 조건에서 로그 열을 확인
@SpringBootTest(properties = {"spring.cloud.aws.s3.enabled=false",
	"spring.output.ansi.enabled=never"}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@MockElasticsearchAndS3
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("앱 서버 시작 테스트")
class ApplicationServerStartupTest extends ContextTest {

	private static final String ALLOWED_ORIGIN = "http://localhost:3000";

	@Container
	private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.11")
		.withDatabaseName("airbobdb_server_startup")
		.withCommand("--log-bin-trust-function-creators=1", "--skip-log-bin");

	@Container
	private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
		.withExposedPorts(6379);

	@Autowired
	private Environment environment;

	@LocalServerPort
	private int port;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
		registry.add("spring.datasource.username", MYSQL::getUsername);
		registry.add("spring.datasource.password", MYSQL::getPassword);
		registry.add("spring.flyway.url", MYSQL::getJdbcUrl);
		registry.add("spring.flyway.user", MYSQL::getUsername);
		registry.add("spring.flyway.password", MYSQL::getPassword);
		registry.add("spring.data.redis.host", REDIS::getHost);
		registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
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
		assertThat(output).contains("[SessionAuthFilter] 필수 인증 실패 (401): GET /api/v1/members/wishlists");
		// 테스트 프로필의 logback 파일로 초기화하고, 요청 처리 중 로그는 트레이싱이 MDC에 넣은 traceId·spanId와 스레드 이름을 열로 남김
		assertThat(environment.getProperty("logging.config")).isEqualTo("classpath:logback/logback-test.xml");
		assertThat(output.getOut()).containsPattern(
			"(?m)^\\d{4}-\\d{2}-\\d{2}T[^|]+Z\\|[^|]+\\|[0-9a-f]{32},[0-9a-f]{16}\\|[^|]{15}\\|.*"
				+ "\\[SessionAuthFilter\\] 필수 인증 실패 \\(401\\): GET /api/v1/members/wishlists$");
	}
}
