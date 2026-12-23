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
 * 쿠폰 발급 저장 경로의 스키마 마이그레이션(V52) 확인
 * 옛 발급 경로는 새 두 열 없이 INSERT하므로 NULL 허용, 새 경로가 채운 번호만 캠페인 안에서 유일
 * 끝 버전을 V52로 고정해 뒤 마이그레이션이 같은 표를 바꿔도 이 확인은 유지
 */
@Tag("context")
class CouponIssueSavingMigrationIntegrationTest {

	private static final String TIME = "'2026-12-23 01:00:00.123456'";
	private static final String OTHER_TIME = "'2026-12-23 01:00:00.123457'";

	private static final SharedContainers.Database KEEP_DATABASE = SharedContainers.createDatabase(
		"airbobdb_coupon_issue_saving_keep");
	private static final SharedContainers.Database CONSTRAINT_DATABASE = SharedContainers.createDatabase(
		"airbobdb_coupon_issue_saving");

	@Test
	@DisplayName("V52는 기존 보유 쿠폰을 값 그대로 두고 새 두 열을 NULL로 더한다")
	void keepsExistingMemberCoupons() throws SQLException {
		flyway(KEEP_DATABASE, "51").migrate();
		String columns = "id, member_id, coupon_id, used, used_at, reservation_id, created_at, updated_at";
		List<String> before;
		try (Connection connection = connect(KEEP_DATABASE); Statement statement = connection.createStatement()) {
			insertMembersAndCoupons(statement);
			statement.executeUpdate("""
				INSERT INTO member_coupon (member_id, coupon_id, used, used_at, reservation_id, created_at, updated_at)
				VALUES (1, 1, 1, %1$s, 42, %1$s, %1$s), (2, 1, 0, NULL, NULL, %1$s, %1$s)
				""".formatted(TIME));
			before = rows(statement, "SELECT " + columns + " FROM member_coupon ORDER BY id");
		}

		flyway(KEEP_DATABASE, "52").migrate();

		try (Connection connection = connect(KEEP_DATABASE); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT " + columns + " FROM member_coupon ORDER BY id")).isEqualTo(before);
			assertThat(rows(statement, "SELECT issue_number, issued_at FROM member_coupon"))
				.containsExactly("null|null", "null|null");
		}
	}

	@Test
	@DisplayName("V52 뒤에도 번호 없는 보유 쿠폰은 여러 장 들어가고, 같은 캠페인의 같은 번호는 거절한다")
	void rejectsOnlyDuplicatedIssueNumbers() throws SQLException {
		flyway(CONSTRAINT_DATABASE, "52").migrate();

		try (Connection connection = connect(CONSTRAINT_DATABASE); Statement statement = connection.createStatement()) {
			insertMembersAndCoupons(statement);
			String oldInsert = "INSERT INTO member_coupon (member_id, coupon_id, used, created_at, updated_at) VALUES ";
			statement.executeUpdate(oldInsert + "(1, 1, 0, %1$s, %1$s), (2, 1, 0, %1$s, %1$s)".formatted(TIME));

			String newInsert = "INSERT INTO member_coupon "
				+ "(member_id, coupon_id, issue_number, issued_at, used, created_at, updated_at) VALUES ";
			statement.executeUpdate(newInsert + "(3, 1, 1, %1$s, 0, %1$s, %1$s)".formatted(TIME));
			statement.executeUpdate(newInsert + "(3, 2, 1, %1$s, 0, %1$s, %1$s)".formatted(TIME));
			assertThatThrownBy(
				() -> statement.executeUpdate(newInsert + "(4, 1, 1, %1$s, 0, %1$s, %1$s)".formatted(TIME)))
				.isInstanceOf(SQLException.class).hasMessageContaining("uk_member_coupon_issue_number");
		}
	}

	@Test
	@DisplayName("격리 기록은 없는 회원과 캠페인도 담고, 확정 시각까지 같은 발급은 한 행만 허용한다")
	void keepsOneQuarantineRowPerIssue() throws SQLException {
		flyway(CONSTRAINT_DATABASE, "52").migrate();

		try (Connection connection = connect(CONSTRAINT_DATABASE); Statement statement = connection.createStatement()) {
			String insert = "INSERT INTO coupon_issue_quarantine "
				+ "(coupon_id, member_id, issue_number, issued_at, cause, status, quarantined_at) VALUES ";
			statement.executeUpdate(
				insert + "(999, 999, 1, %s, 'MEMBER_NOT_FOUND', 'QUARANTINED', %s)".formatted(TIME, TIME));
			statement.executeUpdate(
				insert + "(999, 999, 1, %s, 'MEMBER_NOT_FOUND', 'QUARANTINED', %s)".formatted(OTHER_TIME, TIME));
			assertThatThrownBy(() -> statement.executeUpdate(
				insert + "(999, 999, 2, %s, 'NUMBER_CONFLICT', 'QUARANTINED', %s)".formatted(TIME, TIME)))
				.isInstanceOf(SQLException.class).hasMessageContaining("uk_coupon_issue_quarantine_issue");
		}
	}

	@Test
	@DisplayName("저장 수는 캠페인마다 한 행이고, 연결 장애는 한 행만 남는다")
	void keepsOneRowPerCampaignAndOneOutage() throws SQLException {
		flyway(CONSTRAINT_DATABASE, "52").migrate();

		try (Connection connection = connect(CONSTRAINT_DATABASE); Statement statement = connection.createStatement()) {
			insertMembersAndCoupons(statement);
			statement.executeUpdate("INSERT INTO coupon_saved_count (coupon_id, saved_count) VALUES (1, 3)");
			assertThatThrownBy(
				() -> statement.executeUpdate("INSERT INTO coupon_saved_count (coupon_id, saved_count) VALUES (1, 1)"))
				.isInstanceOf(SQLException.class).hasMessageContaining("Duplicate entry");
			assertThatThrownBy(() -> statement
				.executeUpdate("INSERT INTO coupon_saved_count (coupon_id, saved_count) VALUES (999, 1)"))
				.isInstanceOf(SQLException.class).hasMessageContaining("fk_coupon_saved_count_coupon");

			statement.executeUpdate("INSERT INTO coupon_issue_outage (id, started_at) VALUES (1, %s)".formatted(TIME));
			assertThatThrownBy(() -> statement
				.executeUpdate("INSERT INTO coupon_issue_outage (id, started_at) VALUES (1, %s)".formatted(OTHER_TIME)))
				.isInstanceOf(SQLException.class).hasMessageContaining("Duplicate entry");
		}
	}

	private void insertMembersAndCoupons(Statement statement) throws SQLException {
		for (int id = 1; id <= 4; id++) {
			statement.executeUpdate("""
				INSERT IGNORE INTO member (id, email, password, nickname, role, status, created_at, updated_at)
				VALUES (%1$d, 'saving-%1$d@test.com', 'password', 'member%1$d', 'MEMBER', 'ACTIVE', %2$s, %2$s)
				""".formatted(id, TIME));
		}
		for (int id = 1; id <= 2; id++) {
			statement.executeUpdate("""
				INSERT IGNORE INTO coupon (id, name, discount_type, discount_value, is_active, total_quantity,
				issue_start_at, issue_end_at, usable_from, usable_until, created_at, updated_at)
				VALUES (%1$d, 'saving', 'FIXED_AMOUNT', 1000, 1, 100, %2$s, '2026-12-24 01:00:00', %2$s,
				'2027-01-24 01:00:00', %2$s, %2$s)
				""".formatted(id, TIME));
		}
	}

	private List<String> rows(Statement statement, String sql) throws SQLException {
		List<String> rows = new ArrayList<>();
		try (ResultSet result = statement.executeQuery(sql)) {
			int columns = result.getMetaData().getColumnCount();
			while (result.next()) {
				List<String> values = new ArrayList<>();
				for (int index = 1; index <= columns; index++) {
					values.add(String.valueOf(result.getString(index)));
				}
				rows.add(String.join("|", values));
			}
		}
		return rows;
	}

	private Connection connect(SharedContainers.Database database) throws SQLException {
		return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
	}

	private Flyway flyway(SharedContainers.Database database, String target) {
		return Flyway.configure().dataSource(database.jdbcUrl(), database.username(), database.password())
			.locations("classpath:db/migration").target(target).load();
	}
}
