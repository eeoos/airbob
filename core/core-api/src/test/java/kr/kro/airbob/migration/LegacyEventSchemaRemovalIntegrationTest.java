package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.testsupport.SharedContainers;

@Tag("context")
class LegacyEventSchemaRemovalIntegrationTest {

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase("airbobdb_event_removal");

	@Test
	@DisplayName("Flyway 적용 후 레거시 프로모션 이벤트 테이블이 존재하지 않는다")
	void removesLegacyPromotionEventTables() throws SQLException {
		Flyway.configure()
			.dataSource(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())
			.locations("classpath:db/migration")
			.load()
			.migrate();

		try (Connection connection = DriverManager.getConnection(
			DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())) {
			assertThat(tableExists(connection, "event_participant")).isFalse();
			assertThat(tableExists(connection, "event")).isFalse();
		}
	}

	private boolean tableExists(Connection connection, String tableName) throws SQLException {
		try (ResultSet tables = connection.getMetaData()
			.getTables(connection.getCatalog(), null, tableName, new String[] {"TABLE"})) {
			return tables.next();
		}
	}
}
