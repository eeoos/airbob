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
 * 위시리스트 스키마 제약 마이그레이션 확인
 * V35는 코드가 지키는 규칙(회원·목록·숙소·생성 시각 필수, 목록 상태 ACTIVE·DELETED)을 어기는 옛 행을 지우고 제약을 검
 * 끝 버전을 V35로 고정해 뒤 마이그레이션이 두 테이블을 바꿔도 이 확인은 유지
 */
@Tag("context")
class WishlistConstraintsMigrationIntegrationTest {

	private static final SharedContainers.Database CLEANUP_DATABASE = SharedContainers.createDatabase(
		"airbobdb_wishlist_constraints_cleanup");
	private static final SharedContainers.Database CONSTRAINT_DATABASE = SharedContainers.createDatabase(
		"airbobdb_wishlist_constraints");

	@Test
	@DisplayName("V35는 규칙을 어기는 옛 목록(대소문자만 다른 상태 포함)과 그 연결, 규칙을 어기는 연결을 지우고 나머지 행은 그대로 둔다")
	void deletesOnlyRowsBreakingTheRules() throws SQLException {
		flyway(CLEANUP_DATABASE, "34").migrate();
		List<String> keptWishlists;
		List<String> keptLinks;
		try (Connection connection = connect(CLEANUP_DATABASE); Statement statement = connection.createStatement()) {
			insertMemberAndAccommodations(statement);
			statement.executeUpdate("""
				INSERT INTO wishlist (id, name, member_id, status, created_at, updated_at)
				VALUES (300, '활성 목록', 1, 'ACTIVE', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (301, '지운 목록', 1, 'DELETED', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (302, '회원 없음', NULL, 'ACTIVE', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (303, '생성 시각 없음', 1, 'ACTIVE', NULL, '2026-10-16 01:00:00.123456'),
				       (304, '모르는 상태', 1, 'ARCHIVED', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (305, '소문자 상태', 1, 'active', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456')
				""");
			statement.executeUpdate("""
				INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, memo, created_at, updated_at)
				VALUES (400, 300, 10, '남길 메모', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (401, 302, 10, NULL, '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (402, 303, 10, NULL, '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (403, 304, 10, NULL, '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (404, NULL, 10, NULL, '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (405, 300, NULL, NULL, '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
				       (406, 300, 11, NULL, NULL, '2026-10-16 01:00:00.123456'),
				       (407, 305, 10, NULL, '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456')
				""");
			keptWishlists = rows(statement, "SELECT * FROM wishlist WHERE id IN (300, 301) ORDER BY id");
			keptLinks = rows(statement, "SELECT * FROM wishlist_accommodation WHERE id = 400");
		}

		flyway(CLEANUP_DATABASE, "35").migrate();

		try (Connection connection = connect(CLEANUP_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT * FROM wishlist ORDER BY id")).isEqualTo(keptWishlists);
			assertThat(rows(statement, "SELECT * FROM wishlist_accommodation ORDER BY id")).isEqualTo(keptLinks);
		}
	}

	@Test
	@DisplayName("V35 뒤에는 회원·목록·숙소·생성 시각이 없는 행과 대소문자까지 같은 ACTIVE·DELETED 밖의 목록 상태를 DB가 거절하고 외래 키 셋은 그대로다")
	void rejectsRowsBreakingTheRulesAfterMigration() throws SQLException {
		flyway(CONSTRAINT_DATABASE, "35").migrate();

		try (Connection connection = connect(CONSTRAINT_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(nullableColumns(statement, "wishlist", "member_id", "created_at")).isEmpty();
			assertThat(nullableColumns(statement, "wishlist_accommodation", "wishlist_id", "accommodation_id",
				"created_at")).isEmpty();
			assertThat(rows(statement, """
				SELECT CONSTRAINT_NAME, TABLE_NAME, COLUMN_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME
				FROM information_schema.KEY_COLUMN_USAGE
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('wishlist', 'wishlist_accommodation')
				  AND REFERENCED_TABLE_NAME IS NOT NULL
				ORDER BY CONSTRAINT_NAME
				""")).containsExactly(
				foreignKey("FK_wishlist_accommodation_accommodation_id", "wishlist_accommodation", "accommodation_id",
					"accommodation"),
				foreignKey("FK_wishlist_accommodation_wishlist_id", "wishlist_accommodation", "wishlist_id",
					"wishlist"),
				foreignKey("FK_wishlist_member_id", "wishlist", "member_id", "member"));
			insertMemberAndAccommodations(statement);
			for (String status : List.of("ARCHIVED", "active")) {
				assertThatThrownBy(() -> statement.executeUpdate("""
					INSERT INTO wishlist (name, member_id, status, created_at, updated_at)
					VALUES ('모르는 상태', 1, '%s', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456')
					""".formatted(status))).as(status).isInstanceOf(SQLException.class)
					.hasMessageContaining("chk_wishlist_status");
			}
		}
	}

	private void insertMemberAndAccommodations(Statement statement) throws SQLException {
		statement.executeUpdate("""
			INSERT INTO member (id, nickname, role, status, updated_at)
			VALUES (1, 'guest', 'MEMBER', 'ACTIVE', '2026-10-16 01:00:00.123456')
			""");
		statement.executeUpdate("""
			INSERT INTO accommodation (id, member_id, name, accommodation_uid, status,
			    check_in_time, check_out_time, time_zone_id, created_at, updated_at)
			VALUES (10, 1, 'first', UUID_TO_BIN(UUID()), 'PUBLISHED',
			        '15:00:00', '11:00:00', 'Asia/Seoul', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456'),
			       (11, 1, 'second', UUID_TO_BIN(UUID()), 'PUBLISHED',
			        '15:00:00', '11:00:00', 'Asia/Seoul', '2026-10-16 01:00:00.123456', '2026-10-16 01:00:00.123456')
			""");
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
