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
 * 위시리스트 반정규화 열 삭제 마이그레이션 확인
 * V36은 쓰지 않는 accommodation_count·representative_accommodation_id를 ALGORITHM=INSTANT로 삭제
 * 즉시 삭제가 안 되는 스키마면 MySQL 오류로 마이그레이션 실패
 * 끝 버전을 V36으로 고정해 뒤 마이그레이션이 wishlist를 바꿔도 이 확인은 유지
 */
@Tag("context")
class WishlistDenormalizedColumnsRemovalIntegrationTest {

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase(
		"airbobdb_wishlist_denormalized_removal");

	@Test
	@DisplayName("V36은 위시리스트의 반정규화 열 두 개만 즉시 삭제하고 나머지 열과 행은 그대로 둔다")
	void dropsOnlyDenormalizedColumns() throws SQLException {
		flyway("35").migrate();
		List<String> keptRows;
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			statement.executeUpdate("""
				INSERT INTO member (id, nickname, role, status, updated_at)
				VALUES (1, 'guest', 'MEMBER', 'ACTIVE', '2026-10-16 01:00:00.123456')
				""");
			statement.executeUpdate("""
				INSERT INTO wishlist (id, name, created_at, member_id, updated_at, status, created_by, updated_by,
				    accommodation_count, representative_accommodation_id)
				VALUES (300, '활성 목록', '2026-10-16 01:00:00.123456', 1, '2026-10-16 02:00:00.123456', 'ACTIVE', 1, 1,
				        2, 10),
				       (301, '지운 목록', '2026-10-16 01:00:00.123456', 1, '2026-10-16 02:00:00.123456', 'DELETED', NULL,
				        NULL, 0, NULL)
				""");
			keptRows = rows(statement, """
				SELECT id, name, created_at, member_id, updated_at, status, created_by, updated_by
				FROM wishlist ORDER BY id
				""");
		}

		flyway("36").migrate();

		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT * FROM wishlist ORDER BY id")).isEqualTo(keptRows);
		}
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
