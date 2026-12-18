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
 * 값 규칙 CHECK 제약 삭제 마이그레이션 확인
 * V45~V50은 V35·V39~V43에서 넣은 CHECK 10개를 테이블마다 한 버전씩 ALGORITHM=INSTANT로 삭제
 * 즉시 삭제가 안 되는 스키마면 MySQL 오류로 마이그레이션 실패
 * 끝 버전을 V50으로 고정해 뒤 마이그레이션이 이 테이블들을 바꿔도 이 확인은 유지
 */
@Tag("context")
class CheckConstraintsRemovalMigrationIntegrationTest {

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase(
		"airbobdb_check_constraints_removal");

	private static final List<String> DROPPED_CHECKS = List.of(
		"accommodation.chk_accommodation_base_price:CHECK",
		"accommodation.chk_accommodation_published:CHECK",
		"accommodation.chk_accommodation_stay_times:CHECK",
		"accommodation.chk_accommodation_status:CHECK",
		"accommodation_amenity.chk_accommodation_amenity_count:CHECK",
		"accommodation_search_version.chk_accommodation_search_version:CHECK",
		"occupancy_policy.chk_occupancy_policy_counts:CHECK",
		"review.chk_review_rating:CHECK",
		"review.chk_review_status:CHECK",
		"wishlist.chk_wishlist_status:CHECK");

	@Test
	@DisplayName("V45~V50은 V35·V39~V43의 CHECK 10개만 지우고 팀 시절 CHECK와 기본 키·유일 키·외래 키는 그대로 둔다")
	void dropsOnlyTrackCheckConstraints() throws SQLException {
		flyway("44").migrate();
		List<String> before = constraints();
		assertThat(before).containsAll(DROPPED_CHECKS);

		flyway("50").migrate();

		List<String> kept = new ArrayList<>(before);
		kept.removeAll(DROPPED_CHECKS);
		assertThat(constraints()).containsExactlyElementsOf(kept);
	}

	private List<String> constraints() throws SQLException {
		List<String> constraints = new ArrayList<>();
		try (Connection connection = connect();
			Statement statement = connection.createStatement();
			ResultSet result = statement.executeQuery("""
				SELECT CONCAT(TABLE_NAME, '.', CONSTRAINT_NAME, ':', CONSTRAINT_TYPE)
				FROM information_schema.TABLE_CONSTRAINTS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME <> 'flyway_schema_history'
				ORDER BY 1
				""")) {
			while (result.next()) {
				constraints.add(result.getString(1));
			}
		}
		return constraints;
	}

	private Flyway flyway(String target) {
		return Flyway.configure()
			.dataSource(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())
			.locations("classpath:db/migration")
			.target(target)
			.load();
	}

	private Connection connect() throws SQLException {
		return DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
	}
}
