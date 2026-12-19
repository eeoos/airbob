package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 공통 코드 스키마 마이그레이션(V51) 확인
 * 식별자 칸은 글자가 정확히 같은 것만 같다고 보는 정렬 규칙(뒤 공백도 구분), 생성 시각 NOT NULL, 그룹 외래 키 유지
 * 끝 버전을 V51로 고정해 뒤 마이그레이션이 공통 코드 테이블을 바꿔도 이 확인은 유지
 */
@Tag("context")
class CommonCodeConstraintsMigrationIntegrationTest {

	private static final String TIME = "'2026-12-19 01:00:00.123456'";

	private static final SharedContainers.Database KEEP_DATABASE = SharedContainers.createDatabase(
		"airbobdb_common_code_constraints_keep");
	private static final SharedContainers.Database CONSTRAINT_DATABASE = SharedContainers.createDatabase(
		"airbobdb_common_code_constraints");

	@Test
	@DisplayName("V51은 기존 그룹·코드를 값 그대로 두고 식별자 칸의 정렬 규칙만 바꾼다")
	void keepsExistingRows() throws SQLException {
		flyway(KEEP_DATABASE, "50").migrate();
		List<String> groups;
		List<String> codes;
		try (Connection connection = connect(KEEP_DATABASE); Statement statement = connection.createStatement()) {
			statement.executeUpdate("""
				INSERT INTO common_code_group (group_code, group_name, is_active, created_at, updated_at)
				VALUES ('VIEW_TYPE', '전망', 0, %1$s, %1$s)
				""".formatted(TIME));
			statement.executeUpdate("""
				INSERT INTO common_code (group_code, code, name, sort_order, is_active, created_at, updated_at)
				VALUES ('VIEW_TYPE', 'OCEAN', '바다', -1, 1, %1$s, %1$s)
				""".formatted(TIME));
			groups = rows(statement, "SELECT * FROM common_code_group ORDER BY group_code");
			codes = rows(statement, "SELECT * FROM common_code ORDER BY group_code, code");
		}

		flyway(KEEP_DATABASE, "51").migrate();

		try (Connection connection = connect(KEEP_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT * FROM common_code_group ORDER BY group_code")).isEqualTo(groups);
			assertThat(rows(statement, "SELECT * FROM common_code ORDER BY group_code, code")).isEqualTo(codes);
			assertThat(rows(statement, """
				SELECT TABLE_NAME, COLUMN_NAME, COLLATION_NAME FROM information_schema.COLUMNS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('common_code_group', 'common_code')
				  AND COLUMN_NAME IN ('group_code', 'code')
				ORDER BY TABLE_NAME, COLUMN_NAME
				""")).containsExactly(
				"TABLE_NAME=common_code;COLUMN_NAME=code;COLLATION_NAME=utf8mb4_0900_bin;",
				"TABLE_NAME=common_code;COLUMN_NAME=group_code;COLLATION_NAME=utf8mb4_0900_bin;",
				"TABLE_NAME=common_code_group;COLUMN_NAME=group_code;COLLATION_NAME=utf8mb4_0900_bin;");
		}
	}

	@Test
	@DisplayName("V51 뒤에는 생성 시각이 없는 그룹·코드를 거절하고, 대소문자·악센트·전각·뒤 공백이 다른 식별자는 다른 값이며 없는 그룹의 코드는 외래 키가 거절한다")
	void rejectsRowsBreakingTheRulesAfterMigration() throws SQLException {
		flyway(CONSTRAINT_DATABASE, "51").migrate();

		try (Connection connection = connect(CONSTRAINT_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(nullableColumns(statement, "common_code_group", "group_code", "group_name", "is_active",
				"created_at", "updated_at")).isEmpty();
			assertThat(nullableColumns(statement, "common_code", "group_code", "code", "name", "sort_order",
				"is_active", "created_at", "updated_at")).isEmpty();

			assertThatThrownBy(() -> statement.executeUpdate("""
				INSERT INTO common_code_group (group_code, group_name, is_active, created_at, updated_at)
				VALUES ('NULL_GROUP', '이름', 1, NULL, %s)
				""".formatted(TIME))).isInstanceOf(SQLException.class).hasMessageContaining("created_at");
			assertThatThrownBy(() -> statement.executeUpdate("""
				INSERT INTO common_code (group_code, code, name, sort_order, is_active, created_at, updated_at)
				VALUES ('AMENITY_TYPE', 'NULL_CODE', '이름', 0, 1, NULL, %s)
				""".formatted(TIME))).isInstanceOf(SQLException.class).hasMessageContaining("created_at");
			// 생략하면 지금처럼 DB가 채움
			statement.executeUpdate("""
				INSERT INTO common_code (group_code, code, name, sort_order, is_active, updated_at)
				VALUES ('AMENITY_TYPE', 'DEFAULT_TIME', '이름', 0, 1, %s)
				""".formatted(TIME));

			for (String variant : List.of("wifi", "WÌFI", "ＷIFI", "WIFI ")) {
				assertThat(count(statement, "SELECT COUNT(*) FROM common_code WHERE group_code = 'AMENITY_TYPE' "
					+ "AND code = '" + variant + "'")).as(variant).isZero();
			}
			assertThat(count(statement, "SELECT COUNT(*) FROM common_code_group WHERE group_code = 'AMENITY_TYPE '"))
				.isZero();
			assertThatThrownBy(() -> statement.executeUpdate("""
				INSERT INTO common_code (group_code, code, name, sort_order, is_active, created_at, updated_at)
				VALUES ('ÀMENITY_TYPE', 'SAUNA', '사우나', 0, 1, %1$s, %1$s)
				""".formatted(TIME))).isInstanceOf(SQLException.class).hasMessageContaining("fk_common_code_group");
		}
	}

	private long count(Statement statement, String sql) throws SQLException {
		try (ResultSet result = statement.executeQuery(sql)) {
			assertThat(result.next()).isTrue();
			return result.getLong(1);
		}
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
