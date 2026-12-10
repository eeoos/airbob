package kr.kro.airbob.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

@Tag("context")
@DisplayName("공유 테스트 컨테이너")
class SharedContainersTest {

	@BeforeAll
	static void migrateAndCreateProbeTables() throws SQLException {
		// 앱의 Flyway 설정(application.yaml)과 같은 이력, 이미 적용됐으면 그대로
		Flyway.configure()
			.dataSource(SharedContainers.MYSQL.getJdbcUrl(), SharedContainers.MYSQL.getUsername(),
				SharedContainers.MYSQL.getPassword())
			.locations("classpath:db/migration")
			.baselineOnMigrate(true)
			.baselineVersion("1")
			.load()
			.migrate();
		execute("CREATE TABLE IF NOT EXISTS shared_containers_probe_parent ("
			+ "id BIGINT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(20) NOT NULL)");
		execute("CREATE TABLE IF NOT EXISTS shared_containers_probe_child ("
			+ "id BIGINT AUTO_INCREMENT PRIMARY KEY, parent_id BIGINT NOT NULL, "
			+ "FOREIGN KEY (parent_id) REFERENCES shared_containers_probe_parent (id))");
	}

	@AfterAll
	static void dropProbeTables() throws SQLException {
		execute("DROP TABLE IF EXISTS shared_containers_probe_child");
		execute("DROP TABLE IF EXISTS shared_containers_probe_parent");
	}

	@Nested
	@DisplayName("정리는 새 컨테이너처럼 비운다")
	class CleanTest {

		@Test
		@DisplayName("앞 클래스가 남긴 행은 외래 키로 묶여 있어도 지운다")
		void deletesRowsLinkedByForeignKeys() throws SQLException {
			execute("INSERT INTO shared_containers_probe_parent (name) VALUES ('left')");
			execute("INSERT INTO shared_containers_probe_child (parent_id) "
				+ "SELECT MAX(id) FROM shared_containers_probe_parent");

			SharedContainers.clean();

			assertThat(count("shared_containers_probe_parent")).isZero();
			assertThat(count("shared_containers_probe_child")).isZero();
		}

		@Test
		@DisplayName("자동 증가 값을 처음으로 되돌린다")
		void resetsAutoIncrement() throws SQLException {
			execute("INSERT INTO shared_containers_probe_parent (name) VALUES ('first')");
			execute("INSERT INTO shared_containers_probe_parent (name) VALUES ('second')");

			SharedContainers.clean();
			execute("INSERT INTO shared_containers_probe_parent (name) VALUES ('after')");

			assertThat(longValue("SELECT id FROM shared_containers_probe_parent WHERE name = 'after'")).isEqualTo(1L);
		}

		@Test
		@DisplayName("Flyway 이력은 남겨 마이그레이션을 다시 돌리지 않는다")
		void keepsFlywayHistory() throws SQLException {
			long before = count("flyway_schema_history");

			SharedContainers.clean();

			assertThat(before).isPositive();
			assertThat(count("flyway_schema_history")).isEqualTo(before);
		}

		@Test
		@DisplayName("Redis 키를 모두 지운다")
		void flushesRedis() throws Exception {
			SharedContainers.REDIS.execInContainer("redis-cli", "SET", "shared-containers-probe", "left");

			SharedContainers.clean();

			assertThat(SharedContainers.REDIS.execInContainer("redis-cli", "EXISTS", "shared-containers-probe")
				.getStdout().trim()).isEqualTo("0");
		}
	}

	@Nested
	@DisplayName("속성 초기화기는 공유 컨테이너 주소를 넣는다")
	class PropertiesInitializerTest {

		@Test
		@DisplayName("MySQL 접속 정보와 Redis 주소를 스프링 속성으로 등록한다")
		void registersMysqlAndRedisProperties() {
			try (GenericApplicationContext context = new GenericApplicationContext()) {
				new SharedContainers.PropertiesInitializer().initialize(context);

				ConfigurableEnvironment environment = context.getEnvironment();
				assertThat(environment.getProperty("spring.datasource.url"))
					.isEqualTo(SharedContainers.MYSQL.getJdbcUrl());
				assertThat(environment.getProperty("spring.datasource.username"))
					.isEqualTo(SharedContainers.MYSQL.getUsername());
				assertThat(environment.getProperty("spring.datasource.password"))
					.isEqualTo(SharedContainers.MYSQL.getPassword());
				assertThat(environment.getProperty("spring.data.redis.host"))
					.isEqualTo(SharedContainers.REDIS.getHost());
				assertThat(environment.getProperty("spring.data.redis.port"))
					.isEqualTo(String.valueOf(SharedContainers.REDIS.getMappedPort(6379)));
			}
		}
	}

	private static void execute(String sql) throws SQLException {
		try (Connection connection = connection(); Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	private static long count(String table) throws SQLException {
		return longValue("SELECT COUNT(*) FROM " + table);
	}

	private static long longValue(String sql) throws SQLException {
		try (Connection connection = connection();
			Statement statement = connection.createStatement();
			ResultSet resultSet = statement.executeQuery(sql)) {
			resultSet.next();
			return resultSet.getLong(1);
		}
	}

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(SharedContainers.MYSQL.getJdbcUrl(), SharedContainers.MYSQL.getUsername(),
			SharedContainers.MYSQL.getPassword());
	}
}
