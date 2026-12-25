package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 매일 여는 이벤트의 기본값 표를 만드는 마이그레이션(V55) 확인
 * 끝 버전을 V55로 고정해 뒤 마이그레이션이 같은 표를 바꿔도 이 확인은 유지
 */
@Tag("context")
class DailyCouponPolicyMigrationIntegrationTest {

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase(
		"airbobdb_daily_coupon_policy");

	@Test
	@DisplayName("V55는 이벤트가 꺼진 처음 기본값 한 행을 바꾼 사람 없이 넣는다")
	void insertsDisabledDefaults() throws SQLException {
		Flyway.configure().dataSource(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())
			.locations("classpath:db/migration").target("55").load().migrate();

		try (
			Connection connection = DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(),
				DATABASE.password());
			Statement statement = connection.createStatement();
			ResultSet result = statement.executeQuery("""
				SELECT CONCAT_WS('|', id, enabled, name, discount_type, discount_value, max_discount_amount,
				min_payment_price, total_quantity, issue_start_time, issue_end_time), created_by, updated_by
				FROM daily_coupon_policy
				""")) {
			assertThat(result.next()).isTrue();
			assertThat(result.getString(1))
				.isEqualTo("1|0|고객 감사 선착순 쿠폰|PERCENTAGE|10|20000|50000|100|12:00:00|23:59:59");
			assertThat(result.getObject("created_by")).isNull();
			assertThat(result.getObject("updated_by")).isNull();
			assertThat(result.next()).isFalse();
		}
	}
}
