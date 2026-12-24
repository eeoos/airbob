package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 쿠폰 발급 전환 마이그레이션(V53) 확인
 * 끝 버전을 V53으로 고정해 뒤 마이그레이션이 같은 표를 바꿔도 이 확인은 유지
 */
@Tag("context")
class CouponIssuanceSwitchMigrationIntegrationTest {

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase(
		"airbobdb_coupon_issuance_switch");
	private static final int ENDED = 1;
	private static final int ISSUING = 2;
	private static final int NOT_ISSUED = 3;
	private static final int WITHOUT_TOTAL = 4;

	@BeforeAll
	static void migrate() throws SQLException {
		flyway(DATABASE, "52").migrate();
		try (Connection connection = connect(DATABASE); Statement statement = connection.createStatement()) {
			statement.executeUpdate("""
				INSERT INTO member (id, nickname, status, role, email, password, created_at, updated_at)
				VALUES (1, '회원', 'ACTIVE', 'MEMBER', '1@test.invalid', 'synthetic-password-hash', NOW(6), NOW(6)),
				  (2, '회원', 'ACTIVE', 'MEMBER', '2@test.invalid', 'synthetic-password-hash', NOW(6), NOW(6)),
				  (3, '회원', 'ACTIVE', 'MEMBER', '3@test.invalid', 'synthetic-password-hash', NOW(6), NOW(6))
				""");
			statement.executeUpdate("""
				INSERT INTO coupon (id, name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
				  issue_end_at, usable_from, usable_until, stock_prepared_at, created_at, updated_at)
				VALUES (1, '끝난 캠페인', 'FIXED_AMOUNT', 1000, 1, 3, '2026-01-01', '2026-01-02', '2026-01-01',
				    '2027-01-01', '2025-12-31', NOW(6), NOW(6)),
				  (2, '발급 중 캠페인', 'FIXED_AMOUNT', 1000, 1, 5, '2026-01-01', '2099-01-01', '2026-01-01',
				    '2099-01-01', '2025-12-31', NOW(6), NOW(6)),
				  (3, '시작 전 캠페인', 'FIXED_AMOUNT', 1000, 1, 5, '2098-01-01', '2099-01-01', '2098-01-01',
				    '2099-01-01', '2025-12-31', NOW(6), NOW(6)),
				  (4, '총수량이 없는 캠페인', 'FIXED_AMOUNT', 1000, 1, NULL, '2026-01-01', '2099-01-01', '2026-01-01',
				    '2099-01-01', '2025-12-31', NOW(6), NOW(6))
				""");
			// 저장된 순서(id)와 받은 순서(created_at)가 다르고, 두 행은 받은 시각이 같음
			statement.executeUpdate(
				"""
					INSERT INTO member_coupon (id, member_id, coupon_id, used, used_at, reservation_id, created_at, updated_at)
					VALUES (10, 1, 1, 1, '2026-01-03', 42, '2026-01-01 09:00:00.000002', '2026-01-03'),
					  (11, 2, 1, 0, NULL, NULL, '2026-01-01 09:00:00.000001', '2026-01-01'),
					  (12, 3, 1, 0, NULL, NULL, '2026-01-01 09:00:00.000002', '2026-01-01'),
					  (13, 2, 2, 0, NULL, NULL, '2026-01-01 10:00:00', '2026-01-01'),
					  (14, 1, 2, 0, NULL, NULL, '2026-01-01 11:00:00', '2026-01-01'),
					  (15, 1, 4, 0, NULL, NULL, '2026-01-01 12:00:00', '2026-01-01')
					""");
			statement.executeUpdate(
				"INSERT INTO coupon_issue_unit (coupon_id, unit_no) VALUES (2, 3), (2, 4), (2, 5), (3, 1)");
		}
		flyway(DATABASE, "53").migrate();
	}

	@Test
	@DisplayName("보유 쿠폰은 캠페인마다 받은 순서로 1부터 번호를 받고, 받은 시각이 같으면 ID 순서이며, 확정 시각은 받은 시각이다")
	void numbersMemberCouponsInIssuedOrder() throws SQLException {
		assertThat(
			rows("SELECT coupon_id, issue_number, id, issued_at FROM member_coupon ORDER BY coupon_id, issue_number"))
			.containsExactly("1|1|11|2026-01-01 09:00:00.000001", "1|2|10|2026-01-01 09:00:00.000002",
				"1|3|12|2026-01-01 09:00:00.000002", "2|1|13|2026-01-01 10:00:00",
				"2|2|14|2026-01-01 11:00:00", "4|1|15|2026-01-01 12:00:00");
	}

	@Test
	@DisplayName("사용 여부, 사용 시각, 연결된 예약, 받은 시각은 그대로다")
	void keepsUsage() throws SQLException {
		assertThat(
			rows("SELECT used, used_at, reservation_id, created_at, updated_at FROM member_coupon WHERE id = 10"))
			.containsExactly(
				"1|2026-01-03 00:00:00|42|2026-01-01 09:00:00.000002|2026-01-03 00:00:00");
	}

	@Test
	@DisplayName("저장 수는 보유 쿠폰 수와 같고, 발급한 적 없는 캠페인에는 행이 없다")
	void countsSavedIssues() throws SQLException {
		assertThat(rows("SELECT coupon_id, saved_count FROM coupon_saved_count ORDER BY coupon_id"))
			.containsExactly("1|3", "2|2", "4|1");
	}

	@Test
	@DisplayName("총수량이 없는 캠페인만 재고 준비 전으로 돌아가고, 발급 중이거나 시작 전인 캠페인은 준비된 채 남는다")
	void unpreparesCampaignWithoutTotalQuantity() throws SQLException {
		assertThat(rows("SELECT id FROM coupon WHERE stock_prepared_at IS NULL"))
			.containsExactly(String.valueOf(WITHOUT_TOTAL));
		assertThat(rows("SELECT id FROM coupon WHERE stock_prepared_at IS NOT NULL ORDER BY id"))
			.containsExactly(String.valueOf(ENDED), String.valueOf(ISSUING), String.valueOf(NOT_ISSUED));
	}

	@Test
	@DisplayName("번호나 확정 시각이 없는 보유 쿠폰은 넣을 수 없다")
	void requiresNumberAndIssuedAt() throws SQLException {
		try (Connection connection = connect(DATABASE); Statement statement = connection.createStatement()) {
			for (String values : List.of("NULL, NOW(6)", "1, NULL")) {
				assertThatThrownBy(() -> statement.executeUpdate(
					"""
						INSERT INTO member_coupon (member_id, coupon_id, used, created_at, updated_at, issue_number, issued_at)
						VALUES (1, 3, 0, NOW(6), NOW(6), %s)
						"""
						.formatted(values)))
					.isInstanceOf(SQLException.class).hasMessageContaining("cannot be null");
			}
		}
	}

	@Test
	@DisplayName("재고 행 표와 겹치는 인덱스를 지우고, 외래 키는 발급 번호 유일 키를 쓴다")
	void dropsStockUnitsAndRedundantIndex() throws SQLException {
		assertThat(rows("SHOW TABLES LIKE 'coupon_issue_unit'")).isEmpty();
		assertThat(rows("""
			SELECT DISTINCT index_name FROM information_schema.statistics
			WHERE table_schema = DATABASE() AND table_name = 'member_coupon' AND column_name = 'coupon_id'
			ORDER BY index_name
			""")).containsExactly("uk_member_coupon", "uk_member_coupon_issue_number");
		assertThat(rows("""
			SELECT constraint_name FROM information_schema.referential_constraints
			WHERE constraint_schema = DATABASE() AND table_name = 'member_coupon' ORDER BY constraint_name
			""")).containsExactly("fk_member_coupon_coupon", "fk_member_coupon_member");
	}

	@Test
	@DisplayName("마지막 문장에서 멈춘 뒤 다시 실행해도 끝까지 적용된다")
	void appliesAgainAfterStoppingAtLastStatement() throws Exception {
		SharedContainers.Database database = SharedContainers.createDatabase("airbobdb_coupon_issuance_switch_retry");
		flyway(database, "52").migrate();
		try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
			List<String> statements = migrationStatements();
			for (String sql : statements.subList(0, statements.size() - 1)) {
				statement.execute(sql);
			}
		}

		flyway(database, "53").migrate();

		assertThat(rows(database, "SHOW TABLES LIKE 'coupon_issue_unit'")).isEmpty();
		assertThat(rows(database, "SHOW INDEX FROM member_coupon WHERE Key_name = 'idx_member_coupon_coupon_id'"))
			.isEmpty();
	}

	private static List<String> migrationStatements() throws IOException {
		String script = new ClassPathResource("db/migration/V53__switch_coupon_issuance.sql")
			.getContentAsString(StandardCharsets.UTF_8).replaceAll("(?m)^--.*$", "");
		return Arrays.stream(script.split(";")).filter(sql -> !sql.isBlank()).toList();
	}

	private static List<String> rows(String sql) throws SQLException {
		return rows(DATABASE, sql);
	}

	private static List<String> rows(SharedContainers.Database database, String sql) throws SQLException {
		try (Connection connection = connect(database);
			Statement statement = connection.createStatement();
			ResultSet result = statement.executeQuery(sql)) {
			List<String> rows = new ArrayList<>();
			while (result.next()) {
				List<String> values = new ArrayList<>();
				for (int column = 1; column <= result.getMetaData().getColumnCount(); column++) {
					values.add(result.getString(column));
				}
				rows.add(String.join("|", values));
			}
			return rows;
		}
	}

	private static Connection connect(SharedContainers.Database database) throws SQLException {
		return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
	}

	private static Flyway flyway(SharedContainers.Database database, String target) {
		return Flyway.configure().dataSource(database.jdbcUrl(), database.username(), database.password())
			.locations("classpath:db/migration").target(target).load();
	}
}
