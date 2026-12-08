package kr.kro.airbob;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

/**
 * 내장 Tomcat으로 앱 전체를 띄우는 시작 확인
 * 다른 컨텍스트 테스트는 모의 웹 환경이라 서버 시작 때 먼저 만드는 필터 등록 빈의 의존 경로를 타지 않음
 * Spring Boot 4 전환 때 이 경로에서만 EntityManager 빈을 찾지 못해 운영 배포가 시작 실패
 */
@Testcontainers
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false", webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DisplayName("앱 서버 시작 테스트")
class ApplicationServerStartupTest extends ContextTest {

	@Container
	private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.11")
		.withDatabaseName("airbobdb_server_startup")
		.withCommand("--log-bin-trust-function-creators=1", "--skip-log-bin");

	@Container
	private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
		.withExposedPorts(6379);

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
	@DisplayName("내장 Tomcat으로 앱 전체가 시작되고 요청에 응답한다")
	void startsTheEmbeddedServerWithTheWholeApplication() throws Exception {
		HttpResponse<String> response = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health")).GET().build(),
			HttpResponse.BodyHandlers.ofString());

		assertThat(response.statusCode()).isIn(200, 503);
	}
}
