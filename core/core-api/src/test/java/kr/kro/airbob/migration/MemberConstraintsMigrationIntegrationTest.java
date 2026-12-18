package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 회원 스키마 제약 마이그레이션(V44) 확인
 * 필수 칸 NOT NULL, 닉네임 20자, 이메일은 글자 모양 차이(대소문자, 전각·반각, 원문자·위첨자)는 무시하고 악센트는 구분하는 정렬 규칙
 * 끝 버전을 V44로 고정해 뒤 마이그레이션이 회원 테이블을 바꿔도 이 확인은 유지
 */
@Tag("context")
class MemberConstraintsMigrationIntegrationTest {

	private static final String TIME = "'2026-12-18 01:00:00.123456'";

	private static final SharedContainers.Database KEEP_DATABASE = SharedContainers.createDatabase(
		"airbobdb_member_constraints_keep");
	private static final SharedContainers.Database CONSTRAINT_DATABASE = SharedContainers.createDatabase(
		"airbobdb_member_constraints");

	@Test
	@DisplayName("V44는 규칙을 지키는 기존 회원과 이력을 값 그대로 두고, 이메일 정렬 규칙만 바꾼다")
	void keepsExistingRows() throws SQLException {
		flyway(KEEP_DATABASE, "43").migrate();
		List<String> members;
		List<String> histories;
		try (Connection connection = connect(KEEP_DATABASE); Statement statement = connection.createStatement()) {
			insertMember(statement, 1, "'Traveler@Example.com'", "'여행자'");
			insertMember(statement, 2, "'josé@example.com'", "'" + "😀".repeat(20) + "'");
			statement.executeUpdate("""
				INSERT INTO member_history (member_id, email, nickname, role, status, history_created_at, change_type,
				    valid_from)
				VALUES (1, 'Traveler@Example.com', '여행자', 'MEMBER', 'ACTIVE', %1$s, 'CREATE', %1$s)
				""".formatted(TIME));
			members = rows(statement, "SELECT * FROM member ORDER BY id");
			histories = rows(statement, "SELECT * FROM member_history ORDER BY id");
		}

		flyway(KEEP_DATABASE, "44").migrate();

		try (Connection connection = connect(KEEP_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT * FROM member ORDER BY id")).isEqualTo(members);
			assertThat(rows(statement, "SELECT * FROM member_history ORDER BY id")).isEqualTo(histories);
			assertThat(rows(statement, """
				SELECT COLUMN_NAME, COLLATION_NAME, CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'member' AND COLUMN_NAME IN ('email', 'nickname')
				ORDER BY COLUMN_NAME
				""")).containsExactly(
				"COLUMN_NAME=email;COLLATION_NAME=utf8mb4_0900_as_ci;CHARACTER_MAXIMUM_LENGTH=255;",
				"COLUMN_NAME=nickname;COLLATION_NAME=utf8mb4_0900_ai_ci;CHARACTER_MAXIMUM_LENGTH=20;");
		}
	}

	@Test
	@DisplayName("V44 뒤에는 필수 값이 없는 회원·이력, 20자를 넘는 닉네임, 대소문자·전각처럼 글자 모양만 다른 이메일을 DB가 거절하고 악센트·ß만 다른 이메일은 받는다")
	void rejectsRowsBreakingTheRulesAfterMigration() throws SQLException {
		flyway(CONSTRAINT_DATABASE, "44").migrate();

		try (Connection connection = connect(CONSTRAINT_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(nullableColumns(statement, "member", "email", "password", "nickname", "role", "created_at",
				"status")).isEmpty();
			assertThat(nullableColumns(statement, "member_history", "role", "status")).isEmpty();

			insertMember(statement, 1, "'Traveler@Example.com'", "'여행자'");
			insertMember(statement, 2, "'josé@example.com'", "'" + "😀".repeat(20) + "'");
			// 악센트·ß만 다른 주소는 다른 회원
			insertMember(statement, 3, "'jose@example.com'", "'여행자'");
			insertMember(statement, 4, "'straße@example.com'", "'여행자'");
			insertMember(statement, 5, "'strasse@example.com'", "'여행자'");

			for (String email : List.of("'traveler@example.com'", "'TRAVELER@EXAMPLE.COM'", "'JOSÉ@example.com'",
				"'Traveler@Example.\uFF43om'")) {
				assertThatThrownBy(() -> insertMember(statement, 10, email, "'여행자'")).as(email)
					.isInstanceOf(SQLException.class).hasMessageContaining("uk_member_email");
			}
			assertThatThrownBy(() -> insertMember(statement, 10, "'long@example.com'", "'" + "가".repeat(21) + "'"))
				.isInstanceOf(SQLException.class).hasMessageContaining("nickname");
			for (String column : List.of("email", "password", "nickname", "role", "created_at")) {
				assertThatThrownBy(() -> statement.executeUpdate(memberInsert(10, "'null@example.com'", "'여행자'",
					column))).as(column).isInstanceOf(SQLException.class).hasMessageContaining(column);
			}
			assertThatThrownBy(() -> statement.executeUpdate("""
				INSERT INTO member_history (member_id, role, status, history_created_at, change_type, valid_from)
				VALUES (1, NULL, 'ACTIVE', %1$s, 'CREATE', %1$s)
				""".formatted(TIME))).isInstanceOf(SQLException.class).hasMessageContaining("role");
		}
	}

	private void insertMember(Statement statement, long id, String email, String nickname) throws SQLException {
		statement.executeUpdate(memberInsert(id, email, nickname, null));
	}

	// 값은 SQL 조각 그대로, nullColumn으로 고른 칸 하나만 NULL
	private String memberInsert(long id, String email, String nickname, String nullColumn) {
		Map<String, String> values = new LinkedHashMap<>();
		values.put("id", String.valueOf(id));
		values.put("email", email);
		values.put("password", "'hash'");
		values.put("nickname", nickname);
		values.put("role", "'MEMBER'");
		values.put("status", "'ACTIVE'");
		values.put("created_at", TIME);
		values.put("updated_at", TIME);
		if (nullColumn != null) {
			values.put(nullColumn, "NULL");
		}
		return "INSERT INTO member (" + String.join(", ", values.keySet()) + ") VALUES ("
			+ String.join(", ", values.values()) + ")";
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
