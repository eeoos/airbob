package kr.kro.airbob.core.domain.operatoralert.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.operatoralert.OperatorAlertEnqueueService;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertPublication;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertRequest;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertKind;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertRequestedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSummaryCode;
import kr.kro.airbob.core.support.messaging.event.EventEnvelope;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.testsupport.SharedContainers;
import tools.jackson.databind.json.JsonMapper;

@Tag("context")
@SpringJUnitConfig(MysqlOperatorAlertOutboxAppenderIntegrationTest.TestConfiguration.class)
@DisplayName("operator alert atomic outbox append")
class MysqlOperatorAlertOutboxAppenderIntegrationTest {

	private static final UUID SUBJECT_UID = UUID.fromString("4929fed6-2ff1-4867-b099-59311ef194a1");
	private static final UUID OCCURRENCE_UID = UUID.fromString("55eacfc3-cce9-470b-88f1-4df081320322");

	private static final String DATABASE_NAME = "airbob_operator_alert";
	private static final SharedContainers.Database DATABASE = migratedDatabase();
	private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);

	private final JdbcTemplate jdbcTemplate;
	private final OperatorAlertEnqueueService enqueueService;
	private final OperatorAlertOutboxPublisher publisher;
	private final PlatformTransactionManager transactionManager;
	private final IntegrationEventCodec codec;
	private final Clock clock;

	@Autowired
	MysqlOperatorAlertOutboxAppenderIntegrationTest(
		JdbcTemplate jdbcTemplate,
		OperatorAlertEnqueueService enqueueService,
		OperatorAlertOutboxPublisher publisher,
		PlatformTransactionManager transactionManager,
		IntegrationEventCodec codec,
		Clock clock) {
		this.jdbcTemplate = jdbcTemplate;
		this.enqueueService = enqueueService;
		this.publisher = publisher;
		this.transactionManager = transactionManager;
		this.codec = codec;
		this.clock = clock;
	}

	@BeforeEach
	void setUp() {
		jdbcTemplate.update("DELETE FROM outbox");
	}

	@Test
	@DisplayName("같은 알림을 다시 넣으면 outbox 행을 바꾸지 않아 binlog에 그 테이블의 행 변경이 남지 않는다")
	void leavesNoOutboxRowChangeInTheBinlogOnDuplicateAppend() {
		BinlogPosition beforeFirst = binlogPosition();
		assertThat(enqueueService.enqueue(request()).appended()).isTrue();
		assertThat(outboxRowEventsSince(beforeFirst)).isNotEmpty();

		BinlogPosition beforeDuplicate = binlogPosition();
		assertThat(enqueueService.enqueue(request()).appended()).isFalse();

		assertThat(outboxRowEventsSince(beforeDuplicate)).isEmpty();
		assertThat(jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM outbox", Integer.class)).isEqualTo(1);
	}

	@Test
	@DisplayName("종류와 대상이 같아도 원본 offset이 다른 DLT 알림은 각각 남긴다")
	void appendsBothAlertsThatDifferOnlyBySourceOffset() {
		OperatorAlertSourcePosition first = new OperatorAlertSourcePosition("ACCOMMODATION_INDEX.events", 1, 11L);
		OperatorAlertSourcePosition next = new OperatorAlertSourcePosition("ACCOMMODATION_INDEX.events", 1, 12L);

		assertThat(enqueueService.enqueue(
			OperatorAlertRequest.accommodationIndexQuarantined(SUBJECT_UID, first)).appended()).isTrue();
		assertThat(enqueueService.enqueue(
			OperatorAlertRequest.accommodationIndexQuarantined(SUBJECT_UID, next)).appended()).isTrue();

		assertThat(jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM outbox", Integer.class)).isEqualTo(2);
	}

	@Test
	void concurrentSameOccurrenceCallsBothCompleteAndConvergeToOneRow() throws Exception {
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			List<Future<OperatorAlertPublication>> calls = List.of(
				executor.submit(() -> enqueueTogether(ready, start)),
				executor.submit(() -> enqueueTogether(ready, start)));
			assertThat(ready.await(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
			start.countDown();

			List<OperatorAlertPublication> results = calls.stream().map(this::get).toList();

			assertThat(results).extracting(OperatorAlertPublication::alertUid)
				.containsOnly(results.getFirst().alertUid());
			assertThat(results).extracting(OperatorAlertPublication::appended)
				.containsExactlyInAnyOrder(true, false);
		}
		assertThat(jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM outbox", Integer.class)).isEqualTo(1);
	}

	@Test
	void surroundingTransactionRollbackRemovesTheAlertRow() {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);

		transaction.executeWithoutResult(status -> {
			publisher.append(request());
			status.setRollbackOnly();
		});

		assertThat(jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM outbox", Integer.class)).isZero();
	}

	@Test
	void envelopeAndDatetimeSixStoreTheSameMicrosecondTimestamp() {
		enqueueService.enqueue(request());

		Timestamp databaseTimestamp = jdbcTemplate.queryForObject(
			"SELECT occurred_at FROM outbox", Timestamp.class);
		String payload = jdbcTemplate.queryForObject(
			"SELECT payload FROM outbox", String.class);
		EventEnvelope<OperatorAlertRequestedV1> envelope = codec.decode(
			payload, OperatorAlertRequestedV1.DESCRIPTOR, OperatorAlertRequestedV1.class);
		Instant expected = Instant.parse("2026-08-17T00:00:00.123456Z");

		assertThat(databaseTimestamp.toInstant()).isEqualTo(expected);
		assertThat(envelope.occurredAt()).isEqualTo(expected);
	}

	@Test
	void eventIdCollisionWithDifferentDedupeIdentityIsNotSilentlyIgnored() {
		UUID fixedEventId = UUID.fromString("de4b6371-a2ee-4fe5-9f54-ad0190cd74af");
		MysqlOperatorAlertOutboxAppender fixedIdAppender = new MysqlOperatorAlertOutboxAppender(
			jdbcTemplate, codec, clock, () -> fixedEventId);
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		OperatorAlertRequestedV1 first = event(OCCURRENCE_UID);
		OperatorAlertRequestedV1 differentDedupe = event(UUID.randomUUID());

		transaction.executeWithoutResult(status -> assertThat(fixedIdAppender.appendIfAbsent(first)).isTrue());

		assertThatThrownBy(
			() -> transaction.executeWithoutResult(status -> fixedIdAppender.appendIfAbsent(differentDedupe)))
			.isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
		assertThat(jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM outbox", Integer.class)).isEqualTo(1);
	}

	private OperatorAlertPublication enqueueTogether(
		CountDownLatch ready,
		CountDownLatch start) throws InterruptedException {
		ready.countDown();
		if (!start.await(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS)) {
			throw new AssertionError("concurrent enqueue did not start");
		}
		return enqueueService.enqueue(request());
	}

	private OperatorAlertPublication get(Future<OperatorAlertPublication> call) {
		try {
			return call.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS);
		} catch (Exception exception) {
			throw new AssertionError("concurrent enqueue failed", exception);
		}
	}

	private static SharedContainers.Database migratedDatabase() {
		SharedContainers.Database database = SharedContainers.createDatabase(DATABASE_NAME,
			"connectionTimeZone=UTC", "forceConnectionTimeZoneToSession=true");
		Flyway.configure()
			.dataSource(database.jdbcUrl(), database.username(), database.password())
			.locations("classpath:db/migration")
			.load()
			.migrate();
		return database;
	}

	private BinlogPosition binlogPosition() {
		try (Connection connection = rootConnection();
			Statement statement = connection.createStatement();
			ResultSet status = statement.executeQuery("SHOW BINARY LOG STATUS")) {
			assertThat(status.next()).as("binary log enabled").isTrue();
			return new BinlogPosition(status.getString("File"), status.getLong("Position"));
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to read the binary log position", exception);
		}
	}

	/**
	 * from 이후 binlog에서 이 데이터베이스 outbox 테이블의 행 변경(ROW 형식의 Table_map 이벤트)
	 */
	private List<String> outboxRowEventsSince(BinlogPosition from) {
		List<String> events = new ArrayList<>();
		try (Connection connection = rootConnection();
			Statement statement = connection.createStatement();
			ResultSet rows = statement.executeQuery(
				"SHOW BINLOG EVENTS IN '" + from.file() + "' FROM " + from.position())) {
			while (rows.next()) {
				String info = rows.getString("Info");
				if ("Table_map".equals(rows.getString("Event_type"))
					&& info.contains("(" + DATABASE_NAME + ".outbox)")) {
					events.add(info);
				}
			}
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to read binary log events", exception);
		}
		return events;
	}

	private Connection rootConnection() throws SQLException {
		// 앱 계정(airbob)에는 binlog를 볼 REPLICATION CLIENT 권한이 없어 root로 조회
		return DriverManager.getConnection(
			SharedContainers.MYSQL.getJdbcUrl(), "root", SharedContainers.MYSQL.getPassword());
	}

	private record BinlogPosition(String file, long position) {
	}

	private OperatorAlertRequest request() {
		return new OperatorAlertRequest(
			OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED,
			SUBJECT_UID,
			OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED,
			new OperatorAlertSourcePosition("PAYMENT_OPERATION.events", 0, 11L),
			OCCURRENCE_UID);
	}

	private OperatorAlertRequestedV1 event(UUID occurrenceUid) {
		return OperatorAlertRequestedV1.create(
			OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED,
			SUBJECT_UID,
			OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED,
			OperatorAlertSourcePosition.none(),
			null, null, occurrenceUid);
	}

	@Configuration(proxyBeanMethods = false)
	@EnableTransactionManagement(proxyTargetClass = true)
	static class TestConfiguration {
		@Bean
		DataSource dataSource() {
			return new DriverManagerDataSource(
				DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
		}

		@Bean
		JdbcTemplate jdbcTemplate(DataSource dataSource) {
			return new JdbcTemplate(dataSource);
		}

		@Bean
		PlatformTransactionManager transactionManager(DataSource dataSource) {
			return new DataSourceTransactionManager(dataSource);
		}

		@Bean
		Clock clock() {
			return Clock.fixed(
				Instant.parse("2026-08-17T00:00:00.123456789Z"), ZoneOffset.UTC);
		}

		@Bean
		IntegrationEventCodec codec() {
			return new IntegrationEventCodec(JsonMapper.builderWithJackson2Defaults().build());
		}

		@Bean
		MysqlOperatorAlertOutboxAppender appender(
			JdbcTemplate jdbcTemplate,
			IntegrationEventCodec codec,
			Clock clock) {
			return new MysqlOperatorAlertOutboxAppender(jdbcTemplate, codec, clock);
		}

		@Bean
		OperatorAlertOutboxPublisher publisher(MysqlOperatorAlertOutboxAppender appender) {
			return new OperatorAlertOutboxPublisher(appender);
		}

		@Bean
		OperatorAlertEnqueueService enqueueService(OperatorAlertOutboxPublisher publisher) {
			return new OperatorAlertEnqueueService(publisher);
		}
	}
}
