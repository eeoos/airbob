package kr.kro.airbob.testsupport;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance.Lifecycle;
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
 * 정적 초기화에서 시작하고 마이그레이션까지 적용, 멈춤은 JVM 종료 때 Testcontainers Ryuk 몫
 * JUnit @Container는 클래스가 끝나면 컨테이너를 멈춰 캐시된 컨텍스트와 부딪히므로 미사용
 * 테스트는 없지만 Testcontainers를 쓰는 클래스라 테스트 분류 규칙상 context 태그
 */
@Tag("context")
public final class SharedContainers {

	private static final String FLYWAY_HISTORY = "flyway_schema_history";
	private static final int REDIS_PORT = 6379;
	private static final Pattern AUTO_INCREMENT_OPTION = Pattern.compile(" AUTO_INCREMENT=\\d+");
	private static final Pattern DATABASE_NAME = Pattern.compile("[a-z][a-z0-9_]{0,63}");

	// 바이너리 로그는 운영(Debezium이 읽음)처럼 켜 둠, 프로시저를 만드는 마이그레이션(V29·V31·V32)용 설정만 추가
	public static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.11")
		.withDatabaseName("airbobdb_test")
		.withUsername("airbob")
		.withPassword("airbob")
		.withCommand("--log-bin-trust-function-creators=1");

	public static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
		.withExposedPorts(REDIS_PORT);

	// 마이그레이션 직후 행이 있던 테이블의 행(공통 코드 등 마이그레이션이 넣은 기준 데이터), 정리 뒤 다시 넣음
	private static final Map<String, List<Map<String, Object>>> SEED_ROWS;
	// 마이그레이션 직후의 트리거 이름, 테스트가 실패 주입용으로 만들고 남긴 트리거를 정리 때 지우는 기준
	private static final Set<String> MIGRATED_TRIGGERS;
	// 마이그레이션 직후 테이블마다의 정의, 테스트가 바꾼 스키마를 정리 때 찾는 기준
	private static final Map<String, String> MIGRATED_DEFINITIONS;

	// 정리 확장으로 마지막에 정리를 마친 테스트 클래스, 다음 정리에서 스키마 변경을 찾으면 원인으로 알림
	private static volatile String lastCleanedTestClass;

	static {
		Startables.deepStart(MYSQL, REDIS).join();
		configureFlyway().migrate();
		SEED_ROWS = readSeedRows();
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			MIGRATED_TRIGGERS = readTriggers(statement);
			MIGRATED_DEFINITIONS = readTableDefinitions(statement);
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to read the migrated schema", exception);
		}
	}

	private SharedContainers() {}

	/**
	 * 앱과 같은 마이그레이션 설정(application.yaml의 spring.flyway: locations, baseline-on-migrate, baseline-version)
	 * 앱 컨텍스트의 Flyway는 이미 적용된 이력을 확인만 함
	 */
	static Flyway configureFlyway() {
		return Flyway.configure()
			.dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
			.locations("classpath:db/migration")
			.baselineOnMigrate(true)
			.baselineVersion("1")
			.load();
	}

	/**
	 * 공유 MySQL 안의 빈 새 데이터베이스(같은 이름이 있으면 지우고 다시 만듦)
	 * 특정 버전까지만 마이그레이션하는 검증처럼 빈 DB가 필요한 테스트용, 공유 DB(airbobdb_test)의 정리·스키마 감시와 무관
	 * 접속 사용자는 공유 DB와 같은 airbob, urlParameters는 key=value
	 */
	public static Database createDatabase(String name, String... urlParameters) {
		if (!DATABASE_NAME.matcher(name).matches() || name.equals(MYSQL.getDatabaseName())) {
			throw new IllegalArgumentException("Use a lowercase name other than the shared database: " + name);
		}
		// 데이터베이스를 만들고 권한을 줄 수 있는 root(비밀번호는 컨테이너 사용자와 같음, Testcontainers MySQL 모듈)
		try (Connection connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
			Statement statement = connection.createStatement()) {
			statement.execute("DROP DATABASE IF EXISTS `" + name + "`");
			statement.execute("CREATE DATABASE `" + name + "`");
			statement.execute("GRANT ALL PRIVILEGES ON `" + name + "`.* TO '" + MYSQL.getUsername() + "'@'%'");
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to create the database " + name, exception);
		}
		String jdbcUrl = MYSQL.getJdbcUrl().replace("/" + MYSQL.getDatabaseName(), "/" + name);
		if (urlParameters.length > 0) {
			jdbcUrl += (jdbcUrl.contains("?") ? "&" : "?") + String.join("&", urlParameters);
		}
		return new Database(jdbcUrl, MYSQL.getUsername(), MYSQL.getPassword());
	}

	/**
	 * 새 데이터베이스의 접속 정보
	 */
	public record Database(String jdbcUrl, String username, String password) {
	}

	/** 공유 MySQL에 잠금을 기다리는 트랜잭션이 있는지 */
	public static boolean hasLockWaits() {
		return countLockWaits() > 0;
	}

	/**
	 * 공유 MySQL에서 잠금을 기다리는 트랜잭션 수
	 * 앱 계정(airbob)에는 innodb_trx를 볼 PROCESS 권한이 없어 root로 조회
	 * 한 트랜잭션이 잠금을 쥔 채 다른 요청이 그 잠금을 기다리는 시점을 맞추는 동시성 테스트용
	 */
	public static long countLockWaits() {
		try (Connection connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
			Statement statement = connection.createStatement();
			ResultSet result = statement.executeQuery(
				"SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_state = 'LOCK WAIT'")) {
			result.next();
			return result.getLong(1);
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to read InnoDB lock waits", exception);
		}
	}

	/**
	 * 새 컨테이너처럼 되돌리기
	 * MySQL은 flyway_schema_history만 남기고 모든 테이블을 비운 뒤 마이그레이션 직후의 기준 데이터를 다시 넣음, Redis는 모든 키 삭제
	 * DELETE가 아닌 TRUNCATE로 자동 증가 값까지 처음으로 되돌림
	 * 마이그레이션 뒤 생긴 트리거는 삭제, 마이그레이션 테이블의 정의가 바뀌었으면 되돌릴 수 없어 실패
	 * 직접 부르면 실패 메시지에 원인 클래스를 적지 않음(정리 확장의 기록은 확장을 거친 정리에서만 사용)
	 */
	public static void clean() {
		clean(null);
	}

	/**
	 * previousTestClass: 정리 확장으로 직전에 정리한 클래스, 스키마 변경을 찾으면 원인 후보로 알림
	 */
	private static void clean(String previousTestClass) {
		resetDatabase(previousTestClass);
		flushRedis();
	}

	private static void resetDatabase(String previousTestClass) {
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			dropTriggersCreatedAfterMigration(statement);
			failIfMigratedTablesChanged(statement, previousTestClass);
			// 외래 키 검사는 이 연결(세션)에서만 끔
			statement.execute("SET FOREIGN_KEY_CHECKS = 0");
			for (String table : listTables(statement)) {
				statement.execute("TRUNCATE TABLE `" + table + "`");
			}
			for (Map.Entry<String, List<Map<String, Object>>> seed : SEED_ROWS.entrySet()) {
				insert(connection, seed.getKey(), seed.getValue());
			}
			statement.execute("SET FOREIGN_KEY_CHECKS = 1");
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to reset the shared MySQL tables", exception);
		}
	}

	private static void dropTriggersCreatedAfterMigration(Statement statement) throws SQLException {
		for (String trigger : readTriggers(statement)) {
			if (!MIGRATED_TRIGGERS.contains(trigger)) {
				statement.execute("DROP TRIGGER IF EXISTS `" + trigger + "`");
			}
		}
	}

	private static void failIfMigratedTablesChanged(Statement statement, String previousTestClass)
		throws SQLException {
		Map<String, String> current = readTableDefinitions(statement);
		List<String> changed = MIGRATED_DEFINITIONS.keySet().stream()
			.filter(table -> !Objects.equals(MIGRATED_DEFINITIONS.get(table), current.get(table)))
			.toList();
		if (!changed.isEmpty()) {
			// 정리 확장 없이 도는 클래스(createDatabase를 쓰는 테스트 등)도 사이에 돌 수 있어 단정하지 않음
			String culprit = previousTestClass == null ? "A previous test class"
				: "The test class cleaned before this one through the cleanup extension (" + previousTestClass
					+ "), or a class that ran after it without the extension,";
			throw new IllegalStateException(culprit + " changed the definition of the migrated tables "
				+ changed + " in the shared MySQL, so the next class cannot start from the migrated schema. "
				+ "Remove that DDL or undo it in @AfterEach or @AfterAll");
		}
	}

	private static Set<String> readTriggers(Statement statement) throws SQLException {
		Set<String> triggers = new TreeSet<>();
		try (ResultSet resultSet = statement.executeQuery(
			"SELECT trigger_name FROM information_schema.triggers WHERE trigger_schema = DATABASE()")) {
			while (resultSet.next()) {
				triggers.add(resultSet.getString(1));
			}
		}
		return triggers;
	}

	/**
	 * 테이블마다 SHOW CREATE TABLE 결과(컬럼 콜레이션, 인덱스 정렬 방향, 외래 키 규칙까지 포함)
	 * 행 수에 따라 바뀌는 AUTO_INCREMENT 표 옵션은 제외, 정리 대상이 아닌 Flyway 이력 테이블도 비교에는 포함
	 */
	static Map<String, String> readTableDefinitions(Statement statement) throws SQLException {
		Map<String, String> definitions = new TreeMap<>();
		for (String table : listAllTables(statement)) {
			try (ResultSet resultSet = statement.executeQuery("SHOW CREATE TABLE `" + table + "`")) {
				resultSet.next();
				definitions.put(table, AUTO_INCREMENT_OPTION.matcher(resultSet.getString(2)).replaceAll(""));
			}
		}
		return definitions;
	}

	private static Map<String, List<Map<String, Object>>> readSeedRows() {
		Map<String, List<Map<String, Object>>> seed = new LinkedHashMap<>();
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			for (String table : listTables(statement)) {
				List<Map<String, Object>> rows = new ArrayList<>();
				try (ResultSet resultSet = statement.executeQuery("SELECT * FROM `" + table + "`")) {
					ResultSetMetaData metaData = resultSet.getMetaData();
					while (resultSet.next()) {
						Map<String, Object> row = new LinkedHashMap<>();
						for (int column = 1; column <= metaData.getColumnCount(); column++) {
							row.put(metaData.getColumnLabel(column), resultSet.getObject(column));
						}
						rows.add(row);
					}
				}
				if (!rows.isEmpty()) {
					seed.put(table, rows);
				}
			}
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to read the migration seed rows", exception);
		}
		return Collections.unmodifiableMap(seed);
	}

	private static void insert(Connection connection, String table, List<Map<String, Object>> rows)
		throws SQLException {
		List<String> columns = List.copyOf(rows.get(0).keySet());
		String sql = "INSERT INTO `" + table + "` ("
			+ columns.stream().map(column -> "`" + column + "`").collect(Collectors.joining(", "))
			+ ") VALUES (" + columns.stream().map(column -> "?").collect(Collectors.joining(", ")) + ")";
		try (PreparedStatement insert = connection.prepareStatement(sql)) {
			for (Map<String, Object> row : rows) {
				for (int index = 0; index < columns.size(); index++) {
					insert.setObject(index + 1, row.get(columns.get(index)));
				}
				insert.addBatch();
			}
			insert.executeBatch();
		}
	}

	/**
	 * 비우고 다시 넣을 테이블(Flyway 이력 제외)
	 */
	private static List<String> listTables(Statement statement) throws SQLException {
		return listAllTables(statement).stream().filter(table -> !table.equals(FLYWAY_HISTORY)).toList();
	}

	private static List<String> listAllTables(Statement statement) throws SQLException {
		List<String> tables = new ArrayList<>();
		try (ResultSet resultSet = statement.executeQuery("SELECT table_name FROM information_schema.tables "
			+ "WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' ORDER BY table_name")) {
			while (resultSet.next()) {
				tables.add(resultSet.getString(1));
			}
		}
		return tables;
	}

	private static Connection connect() throws SQLException {
		return DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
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
	 * 컨텍스트 생성 전 공유 컨테이너 주소를 spring.datasource·spring.flyway·spring.data.redis·상세 캐시 Redis 속성으로 등록
	 * 테스트 프로필의 상세 캐시 Redis 주소가 spring.data.redis 속성을 기본값으로 참조해 @ServiceConnection(연결 정보 빈) 대신 속성 사용
	 */
	public static class PropertiesInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

		@Override
		public void initialize(ConfigurableApplicationContext applicationContext) {
			TestPropertyValues.of(
				"spring.datasource.url=" + MYSQL.getJdbcUrl(),
				"spring.datasource.username=" + MYSQL.getUsername(),
				"spring.datasource.password=" + MYSQL.getPassword(),
				// Spring Boot는 spring.flyway.url이 있으면 별도 데이터소스로 마이그레이션, 환경 변수가 있어도 같은 컨테이너를 쓰도록 고정
				"spring.flyway.url=" + MYSQL.getJdbcUrl(),
				"spring.flyway.user=" + MYSQL.getUsername(),
				"spring.flyway.password=" + MYSQL.getPassword(),
				"spring.data.redis.host=" + REDIS.getHost(),
				"spring.data.redis.port=" + REDIS.getMappedPort(REDIS_PORT),
				// 환경 변수의 URL·인증 정보가 있으면 그 Redis를 써 클래스 시작 전 정리를 벗어나므로 공유 컨테이너로 고정
				// URL은 host·port·username·password보다 우선, 상세 캐시는 빈 username·password를 인증 없음으로 처리
				"spring.data.redis.url=redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(REDIS_PORT),
				"accommodation.detail-cache.redis.host=" + REDIS.getHost(),
				"accommodation.detail-cache.redis.port=" + REDIS.getMappedPort(REDIS_PORT),
				"accommodation.detail-cache.redis.username=",
				"accommodation.detail-cache.redis.password=")
				.applyTo(applicationContext);
		}
	}

	/**
	 * 각 테스트 클래스 시작 전 정리
	 * 클래스마다 새 컨테이너로 빈 DB에서 시작하던 보장 유지
	 * 두 진입점 모두 SpringExtension의 beforeAll 뒤에 돌지만, PER_METHOD에서는 컨텍스트가 테스트 인스턴스를 만들 때 떠 이 정리가 먼저
	 * 클래스 단계 @Sql(BEFORE_TEST_CLASS)로 넣은 데이터는 이 정리에 지워짐(지금 사용 0건)
	 */
	public static class CleanupExtension implements BeforeAllCallback {

		private static final String PARALLEL_ENABLED = "junit.jupiter.execution.parallel.enabled";

		@Override
		public void beforeAll(ExtensionContext context) {
			// PER_CLASS는 테스트 인스턴스를 먼저 만들어 Spring 컨텍스트가 이 정리보다 먼저 뜸
			if (context.getTestInstanceLifecycle().orElse(Lifecycle.PER_METHOD) == Lifecycle.PER_CLASS) {
				throw new IllegalStateException(
					"Shared containers support only the PER_METHOD test instance lifecycle: "
						+ "with PER_CLASS the Spring context starts before the class-level cleanup");
			}
			rejectParallelExecution(context);
			clean(lastCleanedTestClass);
			lastCleanedTestClass = context.getRequiredTestClass().getName();
		}

		/**
		 * 병렬 실행에서는 한 클래스의 정리가 동시에 도는 다른 클래스의 데이터를 지움
		 * 공유 Elasticsearch 정리도 씀, 이 중첩 클래스만 참조해 바깥 클래스의 컨테이너는 뜨지 않음
		 */
		static void rejectParallelExecution(ExtensionContext context) {
			if (context.getConfigurationParameter(PARALLEL_ENABLED).map(Boolean::parseBoolean).orElse(false)) {
				throw new IllegalStateException("Shared containers do not support JUnit parallel execution ("
					+ PARALLEL_ENABLED + "=true): the class-level cleanup would wipe the data of a class running "
					+ "at the same time");
			}
		}
	}
}
