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
 * 캠페인의 이벤트 날짜를 더하는 스키마 마이그레이션(V54) 확인
 * 끝 버전을 V54로 고정해 뒤 마이그레이션이 같은 표를 바꿔도 이 확인은 유지
 */
@Tag("context")
class CouponEventDateMigrationIntegrationTest {

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase(
		"airbobdb_coupon_event_date");

	@Test
	@DisplayName("V54는 기존 캠페인을 이벤트 날짜 없이 그대로 두고, 같은 이벤트 날짜만 거절하며 날짜 없는 캠페인은 여러 개 받는다")
	void limitsOneCampaignPerEventDate() throws SQLException {
		flyway("53").migrate();
		String columns = "id, name, issue_start_at, total_quantity, stock_prepared_at, created_at, updated_at";
		List<String> before;
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			insertCoupon(statement, "", "");
			insertCoupon(statement, "", "");
			before = rows(statement, "SELECT " + columns + " FROM coupon ORDER BY id");
		}

		flyway("54").migrate();

		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT " + columns + " FROM coupon ORDER BY id")).hasSize(2).isEqualTo(before);
			assertThat(rows(statement, "SELECT event_date FROM coupon")).containsExactly("null", "null");

			insertCoupon(statement, ", event_date", ", '2027-01-01'");
			insertCoupon(statement, ", event_date", ", '2027-01-02'");
			insertCoupon(statement, ", event_date", ", NULL");
			assertThatThrownBy(() -> insertCoupon(statement, ", event_date", ", '2027-01-01'"))
				.isInstanceOf(SQLException.class).hasMessageContaining("uk_coupon_event_date");
			assertThat(rows(statement, "SELECT event_date FROM coupon ORDER BY id"))
				.containsExactly("null", "null", "2027-01-01", "2027-01-02", "null");
		}
	}

	private void insertCoupon(Statement statement, String eventDateColumn, String eventDate) throws SQLException {
		statement.executeUpdate("""
			INSERT INTO coupon (name, discount_type, discount_value, is_active, total_quantity,
			issue_start_at, issue_end_at, usable_from, usable_until, created_at, updated_at%s)
			VALUES ('event', 'FIXED_AMOUNT', 1000, 1, 100, '2027-01-01 03:00:00.123456', '2027-01-01 14:59:59',
			'2027-01-01 03:00:00', '2027-01-01 14:59:59', '2026-12-25 01:00:00.123456', '2026-12-25 01:00:00.123456'%s)
			""".formatted(eventDateColumn, eventDate));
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

	private Connection connect() throws SQLException {
		return DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
	}

	private Flyway flyway(String target) {
		return Flyway.configure().dataSource(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())
			.locations("classpath:db/migration").target(target).load();
	}
}
