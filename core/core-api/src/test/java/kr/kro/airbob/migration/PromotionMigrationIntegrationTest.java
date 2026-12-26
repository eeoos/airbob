package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;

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
 * 이벤트 표를 만드는 마이그레이션(V56) 확인
 * 끝 버전을 V56으로 고정해 뒤 마이그레이션이 같은 표를 바꿔도 이 확인은 유지
 */
@Tag("context")
class PromotionMigrationIntegrationTest {

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase("airbobdb_promotion");

	@Test
	@DisplayName("V56은 쓰던 이벤트 기본값과 캠페인을 그대로 두고, 설명·이미지·금액 조건 없이도 넣을 수 있는 빈 이벤트 표를 만든다")
	void addsEmptyPromotionTable() throws SQLException {
		flyway("55").migrate();
		List<String> policies;
		List<String> coupons;
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			statement.executeUpdate(
				"""
					INSERT INTO coupon (name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
					issue_end_at, usable_from, usable_until, event_date, created_at, updated_at)
					VALUES ('event', 'FIXED_AMOUNT', 1000, 1, 100, '2027-01-01 03:00:00', '2027-01-01 14:59:59',
					'2027-01-01 03:00:00', '2027-01-01 14:59:59', '2027-01-01', '2026-12-25 01:00:00', '2026-12-25 01:00:00')
					""");
			policies = rows(statement, "SELECT * FROM daily_coupon_policy");
			coupons = rows(statement, "SELECT * FROM coupon");
		}

		flyway("56").migrate();

		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT * FROM daily_coupon_policy")).hasSize(1).isEqualTo(policies);
			assertThat(rows(statement, "SELECT * FROM coupon")).hasSize(1).isEqualTo(coupons);
			assertThat(rows(statement, "SELECT * FROM promotion")).isEmpty();

			statement.executeUpdate("""
				INSERT INTO promotion (name, coupon_name, start_date, end_date, is_active, display_order, discount_type,
				discount_value, total_quantity, issue_start_time, issue_end_time, usable_days, created_at, updated_at)
				VALUES ('이벤트', '쿠폰', '2026-12-25', '9999-12-31', 0, 1, 'PERCENTAGE', 10, 100, '12:00:00', '23:59:59',
				1, '2026-12-25 01:00:00', '2026-12-25 01:00:00')
				""");
			assertThat(rows(statement, """
				SELECT start_date, end_date, issue_start_time, issue_end_time, description, image_url,
				max_discount_amount, min_payment_price FROM promotion
				""")).containsExactly("2026-12-25|9999-12-31|12:00:00|23:59:59|null|null|null|null");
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

	private Connection connect() throws SQLException {
		return DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
	}

	private Flyway flyway(String target) {
		return Flyway.configure().dataSource(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())
			.locations("classpath:db/migration").target(target).load();
	}
}
