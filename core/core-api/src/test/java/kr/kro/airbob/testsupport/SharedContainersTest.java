package kr.kro.airbob.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.io.ClassPathResource;

@Tag("context")
@DisplayName("공유 테스트 컨테이너")
class SharedContainersTest {

	@BeforeAll
	static void createProbeTables() throws SQLException {
		// 마이그레이션 직후 스냅샷에 없는 테이블이라 정리 때 비워지기만 함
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
		@DisplayName("마이그레이션이 넣은 기준 데이터는 새 DB처럼 되돌린다")
		void restoresMigrationSeedData() throws SQLException {
			SharedContainers.clean();
			long groups = count("common_code_group");
			long codes = count("common_code");
			assertThat(groups).isPositive();
			assertThat(codes).isPositive();
			String firstCode = stringValue("SELECT code FROM common_code ORDER BY group_code, code LIMIT 1");
			execute("DELETE FROM common_code WHERE code = '" + firstCode + "'");
			execute("INSERT INTO common_code_group (group_code, group_name, is_active, updated_at) "
				+ "VALUES ('SHARED_PROBE', 'probe', TRUE, NOW())");

			SharedContainers.clean();

			assertThat(count("common_code_group")).isEqualTo(groups);
			assertThat(count("common_code")).isEqualTo(codes);
			assertThat(longValue("SELECT COUNT(*) FROM common_code WHERE code = '" + firstCode + "'")).isEqualTo(1L);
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
	@DisplayName("마이그레이션은 앱과 같은 설정으로 적용한다")
	class FlywayTest {

		@Test
		@DisplayName("Flyway 설정이 application.yaml의 spring.flyway와 같다")
		void matchesApplicationFlywaySettings() {
			YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
			yaml.setResources(new ClassPathResource("application.yaml"));
			Properties application = yaml.getObject();
			Configuration configuration = SharedContainers.flyway().getConfiguration();

			assertThat(configuration.getLocations()).extracting(Location::getDescriptor)
				.containsExactly(application.getProperty("spring.flyway.locations"));
			assertThat(configuration.isBaselineOnMigrate())
				.isEqualTo(Boolean.parseBoolean(application.getProperty("spring.flyway.baseline-on-migrate")));
			assertThat(configuration.getBaselineVersion().getVersion())
				.isEqualTo(application.getProperty("spring.flyway.baseline-version"));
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

	private static String stringValue(String sql) throws SQLException {
		try (Connection connection = connection();
			Statement statement = connection.createStatement();
			ResultSet resultSet = statement.executeQuery(sql)) {
			resultSet.next();
			return resultSet.getString(1);
		}
	}

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(SharedContainers.MYSQL.getJdbcUrl(), SharedContainers.MYSQL.getUsername(),
			SharedContainers.MYSQL.getPassword());
	}
}
