package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 숙소 스키마 제약 마이그레이션 확인
 * V40은 숙소, V41은 편의시설, V42는 사진·주소·인원 정책에 코드가 지키는 규칙을 제약으로 추가
 * 채울 수 있는 옛 값(통화, 생성 시각)만 채우고 다른 행은 그대로 둠
 * 끝 버전을 V42로 고정해 뒤 마이그레이션이 숙소 테이블을 바꿔도 이 확인은 유지
 */
@Tag("context")
class AccommodationConstraintsMigrationIntegrationTest {

	private static final String TIME = "'2026-12-17 01:00:00.123456'";
	private static final String UPDATED = "'2026-12-17 02:00:00.654321'";

	private static final SharedContainers.Database CLEANUP_DATABASE = SharedContainers.createDatabase(
		"airbobdb_accommodation_constraints_cleanup");
	private static final SharedContainers.Database CONSTRAINT_DATABASE = SharedContainers.createDatabase(
		"airbobdb_accommodation_constraints");

	@Test
	@DisplayName("V40~V42는 빠진 통화를 KRW로, 빠진 숙소·사진 생성 시각을 수정 시각으로 채우고 나머지 행은 그대로 둔다")
	void fillsMissingCurrencyAndCreatedAtAndKeepsOtherRows() throws SQLException {
		flyway(CLEANUP_DATABASE, "39").migrate();
		List<String> keptAccommodations;
		List<String> keptDetails;
		try (Connection connection = connect(CLEANUP_DATABASE); Statement statement = connection.createStatement()) {
			insertMember(statement);
			insertAddressAndPolicy(statement, 40);
			insertAccommodation(statement, 10, "'PUBLISHED'", "100000", "'KRW'", "'게시 숙소'", "40", "40",
				"'15:00:00'", "'11:00:00'", TIME);
			insertAccommodation(statement, 11, "'DRAFT'", "NULL", "NULL", "NULL", "NULL", "NULL", "'15:00:00'",
				"'11:00:00'", "NULL");
			statement.executeUpdate("""
				INSERT INTO accommodation_amenity (id, accommodation_id, amenity_code, count, created_at, updated_at)
				VALUES (50, 10, 'WIFI', 1, %1$s, %1$s)
				""".formatted(TIME));
			insertImage(statement, 60, "10", "'https://image/kept'", TIME);
			insertImage(statement, 61, "10", "'https://image/no-time'", "NULL");
			keptAccommodations = rows(statement, "SELECT * FROM accommodation WHERE id = 10");
			keptDetails = details(statement);
		}

		flyway(CLEANUP_DATABASE, "42").migrate();

		try (Connection connection = connect(CLEANUP_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT * FROM accommodation WHERE id = 10")).isEqualTo(keptAccommodations);
			assertThat(details(statement)).isEqualTo(keptDetails);
			assertThat(rows(statement, "SELECT currency, created_at, base_price FROM accommodation WHERE id = 11"))
				.containsExactly("currency=KRW;created_at=2026-12-17 02:00:00.654321;base_price=null;");
			assertThat(rows(statement, "SELECT id, created_at FROM accommodation_image ORDER BY id")).containsExactly(
				"id=60;created_at=2026-12-17 01:00:00.123456;", "id=61;created_at=2026-12-17 02:00:00.654321;");
		}
	}

	@Test
	@DisplayName("V40~V42 뒤에는 필수 값이 없는 행과 규칙 밖의 상태·요금·시간·인원·편의시설 개수, 공유한 주소·인원 정책, 겹친 편의시설 코드를 DB가 거절한다")
	void rejectsRowsBreakingTheRulesAfterMigration() throws SQLException {
		flyway(CONSTRAINT_DATABASE, "42").migrate();

		try (Connection connection = connect(CONSTRAINT_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(nullableColumns(statement, "accommodation", "currency", "created_at")).isEmpty();
			assertThat(nullableColumns(statement, "accommodation_amenity", "accommodation_id", "amenity_code",
				"count")).isEmpty();
			assertThat(nullableColumns(statement, "accommodation_image", "accommodation_id", "image_url",
				"created_at")).isEmpty();
			assertThat(nullableColumns(statement, "address", "country", "city", "street", "postal_code", "latitude",
				"longitude")).isEmpty();
			assertThat(nullableColumns(statement, "occupancy_policy", "max_occupancy", "infant_occupancy",
				"pet_occupancy")).isEmpty();
			assertThat(rows(statement, """
				SELECT CONSTRAINT_NAME, TABLE_NAME, COLUMN_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME
				FROM information_schema.KEY_COLUMN_USAGE
				WHERE TABLE_SCHEMA = DATABASE()
				  AND TABLE_NAME IN ('accommodation', 'accommodation_amenity', 'accommodation_image')
				  AND REFERENCED_TABLE_NAME IN ('accommodation', 'address', 'occupancy_policy')
				ORDER BY CONSTRAINT_NAME
				""")).containsExactly(
				foreignKey("FK_accommodation_address_id", "accommodation", "address_id", "address"),
				foreignKey("FK_accommodation_amenity_accommodation_id", "accommodation_amenity", "accommodation_id",
					"accommodation"),
				foreignKey("FK_accommodation_image_accommodation_id", "accommodation_image", "accommodation_id",
					"accommodation"),
				foreignKey("FK_accommodation_occupancy_policy_id", "accommodation", "occupancy_policy_id",
					"occupancy_policy"));
			// 새 유일 키가 외래 키의 인덱스를 겸함
			assertThat(rows(statement, """
				SELECT DISTINCT TABLE_NAME, INDEX_NAME FROM information_schema.STATISTICS
				WHERE TABLE_SCHEMA = DATABASE()
				  AND ((TABLE_NAME = 'accommodation' AND COLUMN_NAME IN ('address_id', 'occupancy_policy_id'))
				    OR (TABLE_NAME = 'accommodation_amenity' AND COLUMN_NAME = 'accommodation_id'))
				ORDER BY TABLE_NAME, INDEX_NAME
				""")).containsExactly("TABLE_NAME=accommodation;INDEX_NAME=uk_accommodation_address;",
				"TABLE_NAME=accommodation;INDEX_NAME=uk_accommodation_occupancy_policy;",
				"TABLE_NAME=accommodation_amenity;INDEX_NAME=uk_accommodation_amenity_code;");

			insertMember(statement);
			insertAddressAndPolicy(statement, 40);
			insertAddressAndPolicy(statement, 41);
			insertAddressAndPolicy(statement, 42);
			// 허용: 요금 없는 초안, 경계 요금, 같은 체크인·체크아웃 시간, 이름 없는 게시 중단 숙소
			insertAccommodation(statement, 10, "'DRAFT'", "NULL", "'KRW'", "NULL", "NULL", "NULL", "'15:00:00'",
				"'11:00:00'", TIME);
			insertAccommodation(statement, 11, "'PUBLISHED'", "10000000", "'KRW'", "'게시 숙소'", "40", "40",
				"'11:00:00'", "'11:00:00'", TIME);
			insertAccommodation(statement, 12, "'UNPUBLISHED'", "1", "'KRW'", "NULL", "NULL", "NULL", "'15:00:00'",
				"'11:00:00'", TIME);

			// 게시 CHECK는 통과하도록 게시에 필요한 값을 모두 채움
			for (String status : List.of("'HIDDEN'", "'published'")) {
				assertThatThrownBy(() -> insertAccommodation(statement, 20, status, "1", "'KRW'", "'이름'", "42", "42",
					"'15:00:00'", "'11:00:00'", TIME)).as(status).isInstanceOf(SQLException.class)
					.hasMessageContaining("chk_accommodation_status");
			}
			for (String price : List.of("0", "10000001")) {
				assertThatThrownBy(() -> insertAccommodation(statement, 20, "'DRAFT'", price, "'KRW'", "NULL", "NULL",
					"NULL", "'15:00:00'", "'11:00:00'", TIME)).as(price).isInstanceOf(SQLException.class)
					.hasMessageContaining("chk_accommodation_base_price");
			}
			assertThatThrownBy(() -> insertAccommodation(statement, 20, "'DRAFT'", "NULL", "'KRW'", "NULL", "NULL",
				"NULL", "'15:00:00'", "'15:00:01'", TIME)).isInstanceOf(SQLException.class)
				.hasMessageContaining("chk_accommodation_stay_times");
			assertThatThrownBy(() -> statement.executeUpdate("UPDATE accommodation SET status = 'PUBLISHED' "
				+ "WHERE id = 12")).isInstanceOf(SQLException.class)
				.hasMessageContaining("chk_accommodation_published");
			assertThatThrownBy(() -> statement.executeUpdate("UPDATE accommodation SET address_id = 40 WHERE id = 12"))
				.isInstanceOf(SQLException.class).hasMessageContaining("uk_accommodation_address");
			assertThatThrownBy(
				() -> statement.executeUpdate("UPDATE accommodation SET occupancy_policy_id = 40 WHERE id = 12"))
				.isInstanceOf(SQLException.class).hasMessageContaining("uk_accommodation_occupancy_policy");
			statement.executeUpdate("UPDATE accommodation SET address_id = 41, occupancy_policy_id = 41 WHERE id = 12");

			statement.executeUpdate("""
				INSERT INTO accommodation_amenity (accommodation_id, amenity_code, count, created_at, updated_at)
				VALUES (11, 'WIFI', 1, %1$s, %1$s), (12, 'WIFI', 1, %1$s, %1$s)
				""".formatted(TIME));
			assertThatThrownBy(() -> statement.executeUpdate("""
				INSERT INTO accommodation_amenity (accommodation_id, amenity_code, count, created_at, updated_at)
				VALUES (11, 'WIFI', 2, %1$s, %1$s)
				""".formatted(TIME))).isInstanceOf(SQLException.class)
				.hasMessageContaining("uk_accommodation_amenity_code");
			assertThatThrownBy(() -> statement.executeUpdate("""
				INSERT INTO accommodation_amenity (accommodation_id, amenity_code, count, created_at, updated_at)
				VALUES (11, 'TV', 0, %1$s, %1$s)
				""".formatted(TIME))).isInstanceOf(SQLException.class)
				.hasMessageContaining("chk_accommodation_amenity_count");
			for (String counts : List.of("0, 0, 0", "1, -1, 0", "1, 0, -1")) {
				assertThatThrownBy(() -> statement.executeUpdate("""
					INSERT INTO occupancy_policy (max_occupancy, infant_occupancy, pet_occupancy, updated_at)
					VALUES (%s, %s)
					""".formatted(counts, TIME))).as(counts).isInstanceOf(SQLException.class)
					.hasMessageContaining("chk_occupancy_policy_counts");
			}
		}
	}

	@ParameterizedTest(name = "V{0}")
	@CsvSource({"40, V40__enforce_accommodation_constraints.sql",
		"41, V41__enforce_accommodation_amenity_constraints.sql",
		"42, V42__enforce_accommodation_detail_constraints.sql"})
	@DisplayName("V40~V42 각각이 마지막 문장 직전에 끊겨도 처음부터 다시 실행해 끝까지 적용한다")
	void appliesAgainAfterInterruption(int version, String file) throws SQLException, IOException {
		SharedContainers.Database database = SharedContainers.createDatabase(
			"airbobdb_accommodation_constraints_interrupted_" + version);
		flyway(database, String.valueOf(version - 1)).migrate();
		try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
			insertMember(statement);
			insertAddressAndPolicy(statement, 40);
			// V40 전에만 통화가 빠진 행을 넣을 수 있음
			insertAccommodation(statement, 10, "'DRAFT'", "NULL", version == 40 ? "NULL" : "'KRW'", "NULL", "40", "40",
				"'15:00:00'", "'11:00:00'", version == 40 ? "NULL" : TIME);
			List<String> statements = statements(file);
			for (String sql : statements.subList(0, statements.size() - 1)) {
				statement.execute(sql);
			}
		}

		flyway(database, String.valueOf(version)).migrate();

		try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, """
				SELECT CONSTRAINT_NAME FROM information_schema.TABLE_CONSTRAINTS
				WHERE TABLE_SCHEMA = DATABASE()
				  AND TABLE_NAME IN ('accommodation', 'accommodation_amenity', 'occupancy_policy')
				  AND (CONSTRAINT_NAME LIKE 'chk\\_%' OR CONSTRAINT_NAME LIKE 'uk\\_%')
				""")).containsExactlyInAnyOrderElementsOf(constraintsUpTo(version));
			assertThat(rows(statement, "SELECT currency FROM accommodation WHERE id = 10"))
				.containsExactly("currency=KRW;");
		}
	}

	private List<String> constraintsUpTo(int version) {
		List<String> constraints = new ArrayList<>(List.of("chk_accommodation_base_price",
			"chk_accommodation_published", "chk_accommodation_stay_times", "chk_accommodation_status",
			"uk_accommodation_address", "uk_accommodation_occupancy_policy"));
		if (version >= 41) {
			constraints.addAll(List.of("chk_accommodation_amenity_count", "uk_accommodation_amenity_code"));
		}
		if (version >= 42) {
			constraints.add("chk_occupancy_policy_counts");
		}
		return constraints.stream().map(name -> "CONSTRAINT_NAME=" + name + ";").toList();
	}

	// 마이그레이션 파일의 문장들, 주석에는 줄 끝 세미콜론이 없음
	private List<String> statements(String file) throws IOException {
		try (InputStream migration = getClass().getResourceAsStream("/db/migration/" + file)) {
			String sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8);
			return Arrays.stream(sql.split(";\\R")).filter(statement -> !statement.isBlank()).toList();
		}
	}

	private List<String> details(Statement statement) throws SQLException {
		List<String> details = new ArrayList<>();
		details.addAll(rows(statement, "SELECT * FROM address ORDER BY id"));
		details.addAll(rows(statement, "SELECT * FROM occupancy_policy ORDER BY id"));
		details.addAll(rows(statement, "SELECT * FROM accommodation_amenity ORDER BY id"));
		details.addAll(rows(statement, "SELECT * FROM accommodation_image WHERE id = 60"));
		return details;
	}

	private void insertMember(Statement statement) throws SQLException {
		statement.executeUpdate("""
			INSERT INTO member (id, nickname, role, status, updated_at) VALUES (1, 'host', 'MEMBER', 'ACTIVE', %s)
			""".formatted(TIME));
	}

	private void insertAddressAndPolicy(Statement statement, long id) throws SQLException {
		statement.executeUpdate("""
			INSERT INTO address (id, country, city, street, postal_code, latitude, longitude, created_at, updated_at)
			VALUES (%1$d, '대한민국', '서울', '양화로', '04000', 37.5, 126.9, %2$s, %2$s)
			""".formatted(id, TIME));
		statement.executeUpdate("""
			INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, created_at, updated_at)
			VALUES (%1$d, 4, 0, 0, %2$s, %2$s)
			""".formatted(id, TIME));
	}

	// 값은 SQL 조각 그대로(NULL 포함)
	private void insertAccommodation(Statement statement, long id, String status, String basePrice, String currency,
		String name, String addressId, String policyId, String checkInTime, String checkOutTime, String createdAt)
		throws SQLException {
		statement.executeUpdate("""
			INSERT INTO accommodation (id, member_id, accommodation_uid, status, base_price, currency, name,
			    description, type, address_id, occupancy_policy_id, check_in_time, check_out_time, time_zone_id,
			    created_at, updated_at)
			VALUES (%d, 1, UUID_TO_BIN(UUID()), %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, 'Asia/Seoul', %s, %s)
			""".formatted(id, status, basePrice, currency, name, "NULL".equals(name) ? "NULL" : "'설명'",
			"NULL".equals(name) ? "NULL" : "'HOUSE'", addressId, policyId, checkInTime, checkOutTime, createdAt,
			UPDATED));
	}

	private void insertImage(Statement statement, long id, String accommodationId, String imageUrl,
		String createdAt) throws SQLException {
		statement.executeUpdate("""
			INSERT INTO accommodation_image (id, accommodation_id, image_url, created_at, updated_at)
			VALUES (%d, %s, %s, %s, %s)
			""".formatted(id, accommodationId, imageUrl, createdAt, UPDATED));
	}

	private String foreignKey(String name, String table, String column, String referencedTable) {
		return "CONSTRAINT_NAME=" + name + ";TABLE_NAME=" + table + ";COLUMN_NAME=" + column
			+ ";REFERENCED_TABLE_NAME=" + referencedTable + ";REFERENCED_COLUMN_NAME=id;";
	}

	private List<String> nullableColumns(Statement statement, String table, String... columns) throws SQLException {
		List<String> nullable = new ArrayList<>();
		for (String column : columns) {
			try (ResultSet result = statement.executeQuery("""
				SELECT IS_NULLABLE FROM information_schema.COLUMNS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '%s' AND COLUMN_NAME = '%s'
				""".formatted(table, column))) {
				assertThat(result.next()).as(table + "." + column).isTrue();
				if (!"NO".equals(result.getString(1))) {
					nullable.add(table + "." + column);
				}
			}
		}
		return nullable;
	}

	private List<String> rows(Statement statement, String sql) throws SQLException {
		List<String> rows = new ArrayList<>();
		try (ResultSet result = statement.executeQuery(sql)) {
			int columns = result.getMetaData().getColumnCount();
			while (result.next()) {
				StringBuilder row = new StringBuilder();
				for (int index = 1; index <= columns; index++) {
					row.append(result.getMetaData().getColumnName(index)).append('=').append(result.getString(index))
						.append(';');
				}
				rows.add(row.toString());
			}
		}
		return rows;
	}

	private Flyway flyway(SharedContainers.Database database, String target) {
		return Flyway.configure()
			.dataSource(database.jdbcUrl(), database.username(), database.password())
			.locations("classpath:db/migration")
			.target(target)
			.load();
	}

	private Connection connect(SharedContainers.Database database) throws SQLException {
		return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
	}
}
