package kr.kro.airbob.testsupport;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 한 번의 테스트 실행(JVM)에서 공유하는 MySQL·Redis 컨테이너
 * 정적 초기화에서 시작, 멈춤은 JVM 종료 때 Testcontainers Ryuk 몫
 * JUnit @Container는 클래스가 끝나면 컨테이너를 멈춰 캐시된 컨텍스트와 부딪히므로 미사용
 * 테스트는 없지만 Testcontainers를 쓰는 클래스라 테스트 분류 규칙상 context 태그
 */
@Tag("context")
public final class SharedContainers {

	private static final String FLYWAY_HISTORY = "flyway_schema_history";
	private static final int REDIS_PORT = 6379;

	// 바이너리 로그는 운영(Debezium이 읽음)처럼 켜 둠, 프로시저를 만드는 마이그레이션(V29·V31·V32)용 설정만 추가
	public static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.11")
		.withDatabaseName("airbobdb_test")
		.withUsername("airbob")
		.withPassword("airbob")
		.withCommand("--log-bin-trust-function-creators=1");

	public static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
		.withExposedPorts(REDIS_PORT);

	static {
		Startables.deepStart(MYSQL, REDIS).join();
	}

	private SharedContainers() {}

	/**
	 * 새 컨테이너처럼 비우기
	 * MySQL은 flyway_schema_history만 남기고 모든 테이블, Redis는 모든 키
	 * DELETE가 아닌 TRUNCATE로 자동 증가 값까지 처음으로 되돌림
	 */
	public static void clean() {
		truncateTables();
		flushRedis();
	}

	private static void truncateTables() {
		try (Connection connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(),
			MYSQL.getPassword()); Statement statement = connection.createStatement()) {
			List<String> tables = new ArrayList<>();
			try (ResultSet resultSet = statement.executeQuery("SELECT table_name FROM information_schema.tables "
				+ "WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' AND table_name <> '" + FLYWAY_HISTORY
				+ "'")) {
				while (resultSet.next()) {
					tables.add(resultSet.getString(1));
				}
			}
			// 외래 키 검사는 이 연결(세션)에서만 끔
			statement.execute("SET FOREIGN_KEY_CHECKS = 0");
			for (String table : tables) {
				statement.execute("TRUNCATE TABLE `" + table + "`");
			}
			statement.execute("SET FOREIGN_KEY_CHECKS = 1");
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to truncate the shared MySQL tables", exception);
		}
	}

	private static void flushRedis() {
		try {
			ExecResult result = REDIS.execInContainer("redis-cli", "FLUSHALL");
			if (result.getExitCode() != 0) {
				throw new IllegalStateException("Failed to flush the shared Redis: " + result.getStderr());
			}
		} catch (IOException exception) {
			throw new IllegalStateException("Failed to flush the shared Redis", exception);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while flushing the shared Redis", exception);
		}
	}

	/**
	 * 컨텍스트 생성 전 공유 컨테이너 주소를 spring.datasource·spring.data.redis 속성으로 등록
	 * 앱의 Redisson 설정이 @Value로 spring.data.redis를 읽어 @ServiceConnection 대신 속성 사용
	 */
	public static class PropertiesInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

		@Override
		public void initialize(ConfigurableApplicationContext applicationContext) {
			TestPropertyValues.of(
				"spring.datasource.url=" + MYSQL.getJdbcUrl(),
				"spring.datasource.username=" + MYSQL.getUsername(),
				"spring.datasource.password=" + MYSQL.getPassword(),
				"spring.data.redis.host=" + REDIS.getHost(),
				"spring.data.redis.port=" + REDIS.getMappedPort(REDIS_PORT))
				.applyTo(applicationContext);
		}
	}

	/**
	 * 각 테스트 클래스 시작 전 정리
	 * 클래스마다 새 컨테이너로 빈 DB에서 시작하던 보장 유지
	 */
	public static class CleanupExtension implements BeforeAllCallback {

		@Override
		public void beforeAll(ExtensionContext context) {
			clean();
		}
	}
}
