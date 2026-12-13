package kr.kro.airbob.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 결제 주문 ID 유일 키 마이그레이션 확인
 * V37은 결제 한 건의 업무 식별자인 payment.order_id에 유일 키를 걸어 주문 ID 결제 조회가 전체 스캔하지 않게 함
 * 같은 주문 ID의 옛 결제 행은 가장 작은 ID 하나만 남기고 정리한 뒤 키를 검
 * V36.1은 그 정리가 주문 ID 인덱스를 타도록 미리 일반 인덱스를 걸고, V38은 유일 키와 겹치는 그 인덱스를 지움
 * 끝 버전을 V38로 고정해 뒤 마이그레이션이 payment를 바꿔도 이 확인은 유지
 */
@Tag("context")
class PaymentOrderIdUniqueMigrationIntegrationTest {

	private static final String FIRST_ORDER_ID = "20000000-0000-4000-8000-000000000001";
	private static final String SECOND_ORDER_ID = "20000000-0000-4000-8000-000000000002";

	private static final SharedContainers.Database DATABASE = SharedContainers.createDatabase(
		"airbobdb_payment_order_id_unique");
	private static final SharedContainers.Database DUPLICATED = SharedContainers.createDatabase(
		"airbobdb_payment_order_id_duplicated");
	private static final SharedContainers.Database CLEANUP_PLAN = SharedContainers.createDatabase(
		"airbobdb_payment_order_id_cleanup_plan");

	@Test
	@DisplayName("V36.1~V38은 결제 행을 그대로 두고 주문 ID에 유일 키 하나만 남겨, 주문 ID 조회가 그 키를 타고 같은 주문 ID 저장은 거절된다")
	void addsUniqueKeyOnOrderId() throws SQLException {
		flyway(DATABASE, "36").migrate();
		List<String> paymentsBefore;
		try (Connection connection = connect(DATABASE); Statement statement = connection.createStatement()) {
			insertReservations(statement, 3);
			insertPayment(statement, 1, FIRST_ORDER_ID, "payment-key-1");
			insertPayment(statement, 2, SECOND_ORDER_ID, "payment-key-2");
			paymentsBefore = rows(statement, "SELECT * FROM payment ORDER BY id");
		}

		assertThat(flyway(DATABASE, "38").migrate().migrationsExecuted).isEqualTo(3);

		try (Connection connection = connect(DATABASE); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT * FROM payment ORDER BY id")).isEqualTo(paymentsBefore);
			assertThat(rows(statement, """
				SELECT INDEX_NAME, NON_UNIQUE, COLUMN_NAME FROM information_schema.STATISTICS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payment' AND COLUMN_NAME = 'order_id'
				"""))
				.containsExactly("INDEX_NAME=uk_payment_order_id;NON_UNIQUE=0;COLUMN_NAME=order_id;");
			assertThat(rows(statement, "EXPLAIN SELECT id FROM payment WHERE order_id = '" + FIRST_ORDER_ID + "'"))
				.singleElement().satisfies(plan -> assertThat(plan)
					.contains("type=const;")
					.contains("key=uk_payment_order_id;"));
			assertThatThrownBy(() -> insertPayment(statement, 3, FIRST_ORDER_ID, "payment-key-3"))
				.isInstanceOf(SQLIntegrityConstraintViolationException.class)
				.hasMessageContaining("uk_payment_order_id");
		}
	}

	@Test
	@DisplayName("같은 주문 ID를 가진 옛 결제 행은 가장 작은 ID 하나만 남기고 지운 뒤 유일 키를 건다")
	void keepsSmallestPaymentIdOfDuplicatedOrderIds() throws SQLException {
		flyway(DUPLICATED, "36").migrate();
		try (Connection connection = connect(DUPLICATED); Statement statement = connection.createStatement()) {
			insertReservations(statement, 4);
			insertPayment(statement, 2, FIRST_ORDER_ID, "payment-key-2");
			insertPayment(statement, 1, FIRST_ORDER_ID, "payment-key-1");
			insertPayment(statement, 3, FIRST_ORDER_ID, "payment-key-3");
			insertPayment(statement, 4, SECOND_ORDER_ID, "payment-key-4");
		}

		assertThat(flyway(DUPLICATED, "38").migrate().migrationsExecuted).isEqualTo(3);

		try (Connection connection = connect(DUPLICATED); Statement statement = connection.createStatement()) {
			assertThat(rows(statement, "SELECT id, order_id, payment_key FROM payment ORDER BY id")).containsExactly(
				"id=1;order_id=" + FIRST_ORDER_ID + ";payment_key=payment-key-1;",
				"id=4;order_id=" + SECOND_ORDER_ID + ";payment_key=payment-key-4;");
			assertThat(rows(statement, """
				SELECT INDEX_NAME, NON_UNIQUE FROM information_schema.STATISTICS
				WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'payment' AND COLUMN_NAME = 'order_id'
				""")).containsExactly("INDEX_NAME=uk_payment_order_id;NON_UNIQUE=0;");
		}
	}

	@Test
	@DisplayName("V36.1 뒤 V37의 옛 결제 정리는 결제 행마다 테이블을 다시 훑지 않고 주문 ID 인덱스로 같은 주문의 행을 찾는다")
	void cleanupOfV37LooksUpOrderIdIndex() throws SQLException, IOException {
		flyway(CLEANUP_PLAN, "36.1").migrate();
		try (Connection connection = connect(CLEANUP_PLAN); Statement statement = connection.createStatement()) {
			insertReservations(statement, 3);
			insertPayment(statement, 1, FIRST_ORDER_ID, "payment-key-1");
			insertPayment(statement, 2, FIRST_ORDER_ID, "payment-key-2");
			insertPayment(statement, 3, SECOND_ORDER_ID, "payment-key-3");

			assertThat(rows(statement, "EXPLAIN " + v37Cleanup()))
				.hasSize(2)
				.noneMatch(plan -> plan.contains("Range checked for each record"))
				.anyMatch(plan -> plan.contains("type=ref;") && plan.contains("key=idx_payment_order_id;"));
		}
	}

	// V37 파일의 옛 결제 정리 DELETE 문장
	private String v37Cleanup() throws IOException {
		try (InputStream migration = getClass().getResourceAsStream(
			"/db/migration/V37__add_payment_order_id_unique_key.sql")) {
			String sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8);
			int start = sql.indexOf("DELETE duplicated");
			return sql.substring(start, sql.indexOf(';', start));
		}
	}

	private void insertReservations(Statement statement, int count) throws SQLException {
		statement.executeUpdate("""
			INSERT INTO member (id, nickname, role, status, updated_at)
			VALUES (1, 'host', 'MEMBER', 'ACTIVE', '2026-10-16 01:00:00.123456'),
			       (2, 'guest', 'MEMBER', 'ACTIVE', '2026-10-16 01:00:00.123456')
			""");
		statement.executeUpdate("""
			INSERT INTO accommodation (id, member_id, accommodation_uid, status, check_in_time, check_out_time,
			    time_zone_id, updated_at)
			VALUES (10, 1, UUID_TO_BIN(UUID()), 'PUBLISHED', '15:00:00', '11:00:00', 'Asia/Seoul',
			        '2026-10-16 01:00:00.123456')
			""");
		for (int id = 1; id <= count; id++) {
			statement.executeUpdate("""
				INSERT INTO reservation (id, reservation_uid, reservation_code, accommodation_id, guest_id,
				    check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id, guest_count, total_price,
				    discount_amount, status, expires_at, created_at, updated_at, currency)
				VALUES (%d, UUID_TO_BIN(UUID()), 'ORDER-%d', 10, 2, '2026-10-20', '2026-10-21',
				        '2026-10-20 06:00:00', '2026-10-21 02:00:00', 'Asia/Seoul', 2, 100000, 0, 'CONFIRMED',
				        '2026-10-17 01:15:00', '2026-10-17 01:00:00.123456', '2026-10-17 01:00:00.123456', 'KRW')
				""".formatted(id, id));
		}
	}

	private void insertPayment(Statement statement, int reservationId, String orderId, String paymentKey)
		throws SQLException {
		statement.executeUpdate("""
			INSERT INTO payment (id, payment_uid, payment_key, order_id, amount, method, approved_at, created_at,
			    reservation_id, status, balance_amount, updated_at)
			VALUES (%d, UUID_TO_BIN(UUID()), '%s', '%s', 100000, 'CARD', '2026-10-17 01:05:00.123456',
			        '2026-10-17 01:05:00.123456', %d, 'DONE', 100000, '2026-10-17 01:05:00.123456')
			""".formatted(reservationId, paymentKey, orderId, reservationId));
	}

	private List<String> rows(Statement statement, String sql) throws SQLException {
		List<String> rows = new ArrayList<>();
		try (ResultSet result = statement.executeQuery(sql)) {
			int columns = result.getMetaData().getColumnCount();
			while (result.next()) {
				StringBuilder row = new StringBuilder();
				for (int index = 1; index <= columns; index++) {
					row.append(result.getMetaData().getColumnLabel(index)).append('=').append(result.getString(index))
						.append(';');
				}
				rows.add(row.toString());
			}
		}
		return rows;
	}

	private Flyway flyway(SharedContainers.Database database, String target) {
		return Flyway.configure()
			.dataSource(database.jdbcUrl(), database.username(), database.password())
			.locations("classpath:db/migration")
			.target(target)
			.load();
	}

	private Connection connect(SharedContainers.Database database) throws SQLException {
		return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
	}
}
