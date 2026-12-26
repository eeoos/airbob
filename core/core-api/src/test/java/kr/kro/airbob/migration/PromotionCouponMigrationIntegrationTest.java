package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 쿠폰을 이벤트의 회차로 바꾸는 마이그레이션(V57) 확인
 * 끝 버전을 V57로 고정해 뒤 마이그레이션이 같은 표를 바꿔도 이 확인은 유지
 */
@Tag("context")
class PromotionCouponMigrationIntegrationTest {

	@Test
	@DisplayName("V57은 빈 쿠폰 표를 이벤트와 날짜가 필수인 회차 표로 바꾸고 이벤트 기본값 표를 지운다")
	void connectsEmptyCouponTableToPromotion() throws SQLException {
		SharedContainers.Database database = SharedContainers.createDatabase("airbobdb_promotion_coupon");
		flyway(database, "56").migrate();

		flyway(database, "57").migrate();

		try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SHOW TABLES LIKE 'daily_coupon_policy'")).isEmpty();
			insertPromotions(statement);
			insertCoupon(statement, "1", "'2027-01-01'");
			insertCoupon(statement, "1", "'2027-01-02'");
			insertCoupon(statement, "2", "'2027-01-01'");

			for (String[] rejected : new String[][] {{"1", "'2027-01-01'"}, {"3", "'2027-01-01'"},
				{"NULL", "'2027-01-03'"}, {"1", "NULL"}}) {
				assertThatThrownBy(() -> insertCoupon(statement, rejected[0], rejected[1]))
					.isInstanceOf(SQLIntegrityConstraintViolationException.class);
			}
			assertThatThrownBy(() -> statement.executeUpdate("DELETE FROM promotion WHERE id = 1"))
				.isInstanceOf(SQLIntegrityConstraintViolationException.class);
			assertThat(rows(statement, "SELECT promotion_id, event_date FROM coupon ORDER BY id"))
				.containsExactly("1|2027-01-01", "1|2027-01-02", "2|2027-01-01");
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {"NULL", "'2027-01-01'"})
	@DisplayName("이벤트가 없는 옛 쿠폰이 남아 있으면 V57은 실패하고 쿠폰과 이벤트 기본값이 그대로이며, 쿠폰을 정리한 뒤 다시 적용된다")
	void keepsTablesWhenCouponWithoutPromotionRemains(String eventDate) throws SQLException {
		SharedContainers.Database database = SharedContainers.createDatabase(
			"NULL".equals(eventDate) ? "airbobdb_promotion_old_coupon" : "airbobdb_promotion_old_event");
		flyway(database, "56").migrate();
		String couponDefinition;
		List<String> coupons;
		List<String> policies;
		try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
			insertOldCoupon(statement, eventDate);
			couponDefinition = rows(statement, "SHOW CREATE TABLE coupon").getFirst();
			coupons = rows(statement, "SELECT * FROM coupon");
			policies = rows(statement, "SELECT * FROM daily_coupon_policy");
		}

		assertThatThrownBy(() -> flyway(database, "57").migrate()).isInstanceOf(FlywayException.class);

		try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SHOW CREATE TABLE coupon")).containsExactly(couponDefinition);
			assertThat(rows(statement, "SELECT * FROM coupon")).hasSize(1).isEqualTo(coupons);
			assertThat(rows(statement, "SELECT * FROM daily_coupon_policy")).hasSize(1).isEqualTo(policies);
			statement.executeUpdate("DELETE FROM coupon");
		}

		flyway(database, "57").repair();
		assertThat(flyway(database, "57").migrate().migrationsExecuted).isOne();
	}

	private void insertPromotions(Statement statement) throws SQLException {
		for (int id = 1; id <= 2; id++) {
			statement.executeUpdate(
				"""
					INSERT INTO promotion (id, name, coupon_name, start_date, end_date, is_active, display_order,
					discount_type, discount_value, total_quantity, issue_start_time, issue_end_time, usable_days, created_at,
					updated_at)
					VALUES (%d, '이벤트', '쿠폰', '2026-12-25', '9999-12-31', 0, 1, 'PERCENTAGE', 10, 100, '12:00:00',
					'23:59:59', 1, '2026-12-25 01:00:00', '2026-12-25 01:00:00')
					"""
					.formatted(id));
		}
	}

	private void insertCoupon(Statement statement, String promotionId, String eventDate) throws SQLException {
		statement.executeUpdate(
			"""
				INSERT INTO coupon (promotion_id, event_date, name, discount_type, discount_value, is_active, total_quantity,
				issue_start_at, issue_end_at, usable_from, usable_until, created_at, updated_at)
				VALUES (%s, %s, '회차', 'FIXED_AMOUNT', 1000, 1, 100, '2027-01-01 03:00:00', '2027-01-01 14:59:59',
				'2027-01-01 03:00:00', '2027-01-01 14:59:59', '2026-12-25 01:00:00', '2026-12-25 01:00:00')
				"""
				.formatted(promotionId, eventDate));
	}

	private void insertOldCoupon(Statement statement, String eventDate) throws SQLException {
		statement.executeUpdate(
			"""
				INSERT INTO coupon (event_date, name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
				issue_end_at, usable_from, usable_until, created_at, updated_at)
				VALUES (%s, '옛 쿠폰', 'FIXED_AMOUNT', 1000, 1, 100, '2027-01-01 03:00:00', '2027-01-01 14:59:59',
				'2027-01-01 03:00:00', '2027-01-01 14:59:59', '2026-12-25 01:00:00', '2026-12-25 01:00:00')
				"""
				.formatted(eventDate));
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
