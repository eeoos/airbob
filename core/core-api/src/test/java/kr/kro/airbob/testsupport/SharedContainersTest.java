package kr.kro.airbob.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtensionContext;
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

			assertThat(readLong("SELECT id FROM shared_containers_probe_parent WHERE name = 'after'")).isEqualTo(1L);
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
			String firstCode = readString("SELECT code FROM common_code ORDER BY group_code, code LIMIT 1");
			execute("DELETE FROM common_code WHERE code = '" + firstCode + "'");
			execute("INSERT INTO common_code_group (group_code, group_name, is_active, updated_at) "
				+ "VALUES ('SHARED_PROBE', 'probe', TRUE, NOW())");

			SharedContainers.clean();

			assertThat(count("common_code_group")).isEqualTo(groups);
			assertThat(count("common_code")).isEqualTo(codes);
			assertThat(readLong("SELECT COUNT(*) FROM common_code WHERE code = '" + firstCode + "'")).isEqualTo(1L);
		}

		@Test
		@DisplayName("마이그레이션 직후에 없던 트리거는 지운다")
		void dropsTriggersCreatedAfterMigration() throws SQLException {
			try {
				execute("CREATE TRIGGER shared_containers_probe_reject BEFORE INSERT ON shared_containers_probe_parent "
					+ "FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'probe'");

				SharedContainers.clean();

				assertThat(readLong("SELECT COUNT(*) FROM information_schema.triggers "
					+ "WHERE trigger_schema = DATABASE() AND trigger_name = 'shared_containers_probe_reject'"))
					.isZero();
			} finally {
				execute("DROP TRIGGER IF EXISTS shared_containers_probe_reject");
			}
		}

		@Test
		@DisplayName("앞 클래스가 마이그레이션 테이블의 컬럼을 바꿨으면 그 테이블 이름과 함께 실패한다")
		void failsWhenMigrationTableColumnsChanged() throws SQLException {
			try {
				execute("ALTER TABLE common_code_group ADD COLUMN shared_containers_probe INT NULL");

				assertThatThrownBy(SharedContainers::clean)
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("[common_code_group]");
			} finally {
				execute("ALTER TABLE common_code_group DROP COLUMN shared_containers_probe");
			}
		}

		@Test
		@DisplayName("앞 클래스가 마이그레이션 테이블의 인덱스를 바꿨으면 그 테이블 이름과 함께 실패한다")
		void failsWhenMigrationTableIndexesChanged() throws SQLException {
			try {
				execute("CREATE INDEX shared_containers_probe_idx ON common_code (name)");

				assertThatThrownBy(SharedContainers::clean)
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("[common_code]");
			} finally {
				execute("DROP INDEX shared_containers_probe_idx ON common_code");
			}
		}

		@Test
		@DisplayName("앞 클래스가 Flyway 이력 테이블의 정의를 바꿨으면 그 테이블 이름과 함께 실패한다")
		void failsWhenFlywayHistoryDefinitionChanged() throws SQLException {
			try {
				execute("ALTER TABLE flyway_schema_history ADD COLUMN shared_containers_probe INT NULL");

				assertThatThrownBy(SharedContainers::clean)
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("[flyway_schema_history]");
			} finally {
				execute("ALTER TABLE flyway_schema_history DROP COLUMN shared_containers_probe");
			}
		}

		@Test
		@DisplayName("정리 확장으로 직전에 돈 클래스가 스키마를 바꿨으면 그 클래스 이름을 함께 알린다")
		void namesTestClassThatRanBefore() throws SQLException {
			SharedContainers.CleanupExtension extension = new SharedContainers.CleanupExtension();
			extension.beforeAll(classContext(SharedContainersTest.class));
			try {
				execute("ALTER TABLE common_code_group ADD COLUMN shared_containers_probe INT NULL");

				assertThatThrownBy(() -> extension.beforeAll(classContext(CleanTest.class)))
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("(" + SharedContainersTest.class.getName() + ")")
					.hasMessageContaining("or a class that ran after it without the extension")
					.hasMessageContaining("[common_code_group]");
			} finally {
				execute("ALTER TABLE common_code_group DROP COLUMN shared_containers_probe");
			}
		}

		@Test
		@DisplayName("정리 확장을 거치지 않고 정리를 직접 부르면 확장이 기록한 클래스를 원인으로 지목하지 않는다")
		void doesNotBlameRecordedClassOnDirectClean() throws SQLException {
			new SharedContainers.CleanupExtension().beforeAll(classContext(SharedContainersTest.class));
			try {
				execute("ALTER TABLE common_code_group ADD COLUMN shared_containers_probe INT NULL");

				assertThatThrownBy(SharedContainers::clean)
					.isInstanceOf(IllegalStateException.class)
					.hasMessageStartingWith("A previous test class")
					.hasMessageNotContaining(SharedContainersTest.class.getName());
			} finally {
				execute("ALTER TABLE common_code_group DROP COLUMN shared_containers_probe");
			}
		}

		private ExtensionContext classContext(Class<?> testClass) {
			ExtensionContext context = mock(ExtensionContext.class);
			given(context.getTestInstanceLifecycle()).willReturn(Optional.of(TestInstance.Lifecycle.PER_METHOD));
			given(context.getRequiredTestClass()).willAnswer(invocation -> testClass);
			return context;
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
	@DisplayName("테이블 정의 비교는 동작이 달라지는 속성 변경을 모두 구분한다")
	class TableDefinitionTest {

		@Test
		@DisplayName("컬럼 콜레이션만 바꿔도 정의가 달라진다")
		void distinguishesColumnCollation() throws SQLException {
			try {
				execute("CREATE TABLE shared_containers_probe_definition (id BIGINT PRIMARY KEY, "
					+ "name VARCHAR(20) COLLATE utf8mb4_0900_ai_ci)");
				Object before = readDefinition("shared_containers_probe_definition");

				execute("ALTER TABLE shared_containers_probe_definition MODIFY name VARCHAR(20) COLLATE utf8mb4_bin");

				assertThat(readDefinition("shared_containers_probe_definition")).isNotEqualTo(before);
			} finally {
				execute("DROP TABLE IF EXISTS shared_containers_probe_definition");
			}
		}

		@Test
		@DisplayName("인덱스 정렬 방향만 바꿔도 정의가 달라진다")
		void distinguishesIndexOrder() throws SQLException {
			try {
				execute("CREATE TABLE shared_containers_probe_definition (id BIGINT PRIMARY KEY, rating INT, "
					+ "INDEX shared_containers_probe_rating (rating DESC))");
				Object before = readDefinition("shared_containers_probe_definition");

				execute("ALTER TABLE shared_containers_probe_definition DROP INDEX shared_containers_probe_rating, "
					+ "ADD INDEX shared_containers_probe_rating (rating ASC)");

				assertThat(readDefinition("shared_containers_probe_definition")).isNotEqualTo(before);
			} finally {
				execute("DROP TABLE IF EXISTS shared_containers_probe_definition");
			}
		}

		@Test
		@DisplayName("외래 키의 삭제 규칙만 바꿔도 정의가 달라진다")
		void distinguishesForeignKeyRule() throws SQLException {
			try {
				execute("CREATE TABLE shared_containers_probe_definition (id BIGINT PRIMARY KEY, parent_id BIGINT, "
					+ "CONSTRAINT shared_containers_probe_fk FOREIGN KEY (parent_id) "
					+ "REFERENCES shared_containers_probe_parent (id) ON DELETE CASCADE)");
				Object before = readDefinition("shared_containers_probe_definition");

				execute("ALTER TABLE shared_containers_probe_definition DROP FOREIGN KEY shared_containers_probe_fk");
				execute("ALTER TABLE shared_containers_probe_definition ADD CONSTRAINT shared_containers_probe_fk "
					+ "FOREIGN KEY (parent_id) REFERENCES shared_containers_probe_parent (id) ON DELETE RESTRICT");

				assertThat(readDefinition("shared_containers_probe_definition")).isNotEqualTo(before);
			} finally {
				execute("DROP TABLE IF EXISTS shared_containers_probe_definition");
			}
		}

		@Test
		@DisplayName("행이 늘어 자동 증가 값만 달라진 것은 같은 정의로 본다")
		void ignoresAutoIncrementValue() throws SQLException {
			execute("INSERT INTO shared_containers_probe_parent (name) VALUES ('before')");
			Object before = readDefinition("shared_containers_probe_parent");

			execute("INSERT INTO shared_containers_probe_parent (name) VALUES ('after')");

			assertThat(readDefinition("shared_containers_probe_parent")).isEqualTo(before);
		}

		private Object readDefinition(String table) throws SQLException {
			try (Connection connection = connect(); Statement statement = connection.createStatement()) {
				Object definition = SharedContainers.readTableDefinitions(statement).get(table);
				// 테이블이 비교 대상에서 빠지면 null끼리 같다고 통과하므로 조회부터 확인
				assertThat(definition).as(table).isNotNull();
				return definition;
			}
		}
	}

	@Nested
	@DisplayName("새 데이터베이스는 공유 DB와 분리된 빈 데이터베이스다")
	class CreateDatabaseTest {

		@Test
		@DisplayName("이름대로 만든 빈 데이터베이스에 접속한다")
		void connectsToEmptyDatabaseWithGivenName() throws SQLException {
			SharedContainers.Database database = SharedContainers.createDatabase("shared_containers_probe_db");

			try (Connection connection = DriverManager.getConnection(database.jdbcUrl(), database.username(),
				database.password()); Statement statement = connection.createStatement()) {
				assertThat(readString(statement, "SELECT DATABASE()")).isEqualTo("shared_containers_probe_db");
				assertThat(readString(statement,
					"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()")).isEqualTo("0");
			}
		}

		@Test
		@DisplayName("같은 이름으로 다시 만들면 앞의 테이블이 없는 빈 데이터베이스다")
		void recreatesDatabaseWithSameName() throws SQLException {
			SharedContainers.Database first = SharedContainers.createDatabase("shared_containers_probe_db");
			try (Connection connection = DriverManager.getConnection(first.jdbcUrl(), first.username(),
				first.password()); Statement statement = connection.createStatement()) {
				statement.execute("CREATE TABLE IF NOT EXISTS left_behind (id INT PRIMARY KEY)");
			}

			SharedContainers.Database second = SharedContainers.createDatabase("shared_containers_probe_db");

			try (Connection connection = DriverManager.getConnection(second.jdbcUrl(), second.username(),
				second.password()); Statement statement = connection.createStatement()) {
				assertThat(readString(statement,
					"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()")).isEqualTo("0");
			}
		}

		@Test
		@DisplayName("URL 파라미터를 접속 주소에 붙인다")
		void appendsUrlParameters() throws SQLException {
			SharedContainers.Database database = SharedContainers.createDatabase("shared_containers_probe_db",
				"connectionTimeZone=UTC", "forceConnectionTimeZoneToSession=true");

			assertThat(database.jdbcUrl()).contains("connectionTimeZone=UTC")
				.contains("forceConnectionTimeZoneToSession=true");
			try (Connection connection = DriverManager.getConnection(database.jdbcUrl(), database.username(),
				database.password()); Statement statement = connection.createStatement()) {
				assertThat(readString(statement, "SELECT @@session.time_zone")).isIn("+00:00", "UTC");
			}
		}

		@Test
		@DisplayName("공유 DB 이름으로는 만들 수 없다")
		void rejectsSharedDatabaseName() {
			assertThatThrownBy(() -> SharedContainers.createDatabase(SharedContainers.MYSQL.getDatabaseName()))
				.isInstanceOf(IllegalArgumentException.class);
		}

		private String readString(Statement statement, String sql) throws SQLException {
			try (ResultSet resultSet = statement.executeQuery(sql)) {
				resultSet.next();
				return resultSet.getString(1);
			}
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
			Configuration configuration = SharedContainers.configureFlyway().getConfiguration();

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
		@DisplayName("데이터소스와 Flyway의 MySQL 접속 정보, 일반·상세 캐시 Redis 주소와 인증 없음을 스프링 속성으로 등록한다")
		void registersMysqlAndRedisProperties() {
			try (GenericApplicationContext context = new GenericApplicationContext()) {
				new SharedContainers.PropertiesInitializer().initialize(context);

				ConfigurableEnvironment environment = context.getEnvironment();
				for (String prefix : List.of("spring.datasource", "spring.flyway")) {
					assertThat(environment.getProperty(prefix + ".url")).isEqualTo(SharedContainers.MYSQL.getJdbcUrl());
					assertThat(
						environment.getProperty(prefix + (prefix.equals("spring.flyway") ? ".user" : ".username")))
						.isEqualTo(SharedContainers.MYSQL.getUsername());
					assertThat(environment.getProperty(prefix + ".password"))
						.isEqualTo(SharedContainers.MYSQL.getPassword());
				}
				for (String prefix : List.of("spring.data.redis", "accommodation.detail-cache.redis")) {
					assertThat(environment.getProperty(prefix + ".host")).isEqualTo(SharedContainers.REDIS.getHost());
					assertThat(environment.getProperty(prefix + ".port"))
						.isEqualTo(String.valueOf(SharedContainers.REDIS.getMappedPort(6379)));
				}
				// 환경 변수의 URL·인증 정보가 공유 Redis 대신 다른 Redis를 가리키지 않게 고정
				assertThat(environment.getProperty("spring.data.redis.url")).isEqualTo(
					"redis://" + SharedContainers.REDIS.getHost() + ":" + SharedContainers.REDIS.getMappedPort(6379));
				assertThat(environment.getProperty("accommodation.detail-cache.redis.username")).isEmpty();
				assertThat(environment.getProperty("accommodation.detail-cache.redis.password")).isEmpty();
			}
		}
	}

	private static void execute(String sql) throws SQLException {
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	private static long count(String table) throws SQLException {
		return readLong("SELECT COUNT(*) FROM " + table);
	}

	private static long readLong(String sql) throws SQLException {
		try (Connection connection = connect();
			Statement statement = connection.createStatement();
			ResultSet resultSet = statement.executeQuery(sql)) {
			resultSet.next();
			return resultSet.getLong(1);
		}
	}

	private static String readString(String sql) throws SQLException {
		try (Connection connection = connect();
			Statement statement = connection.createStatement();
			ResultSet resultSet = statement.executeQuery(sql)) {
			resultSet.next();
			return resultSet.getString(1);
		}
	}

	private static Connection connect() throws SQLException {
		return DriverManager.getConnection(SharedContainers.MYSQL.getJdbcUrl(), SharedContainers.MYSQL.getUsername(),
			SharedContainers.MYSQL.getPassword());
	}
}
