package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 정산·통계 기능 삭제 마이그레이션 확인
 * V33까지는 정산·통계 테이블 세 개가 있고, V34를 적용하면 모두 사라지며 그 테이블이 참조하던 member는 남음
 * 끝 버전을 V34로 고정해 재작성 때 같은 이름의 테이블을 다시 만들어도 이 확인은 유지
 */
@Tag("context")
class SettlementStatisticsSchemaRemovalIntegrationTest {

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase(
		"airbobdb_settlement_removal");
	private static final List<String> REMOVED_TABLES = List.of("daily_revenue_stats", "settlement",
		"settlement_history");

	@Test
	@DisplayName("V34 적용 후 정산·통계 테이블이 사라지고 member 테이블은 남는다")
	void dropsSettlementAndStatisticsTablesButKeepsMember() throws SQLException {
		flyway().target("33").load().migrate();
		try (Connection connection = connect()) {
			for (String table : REMOVED_TABLES) {
				assertThat(hasTable(connection, table)).as(table).isTrue();
			}
		}

		flyway().target("34").load().migrate();

		try (Connection connection = connect()) {
			for (String table : REMOVED_TABLES) {
				assertThat(hasTable(connection, table)).as(table).isFalse();
			}
			assertThat(hasTable(connection, "member")).isTrue();
		}
	}

	private FluentConfiguration flyway() {
		return Flyway.configure()
			.dataSource(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())
			.locations("classpath:db/migration");
	}

	private Connection connect() throws SQLException {
		return DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
	}

	private boolean hasTable(Connection connection, String tableName) throws SQLException {
		try (ResultSet tables = connection.getMetaData()
			.getTables(connection.getCatalog(), null, tableName, new String[] {"TABLE"})) {
			return tables.next();
		}
	}
}
