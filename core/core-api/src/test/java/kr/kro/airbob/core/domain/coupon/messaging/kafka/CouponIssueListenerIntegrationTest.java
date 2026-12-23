package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.mysql.MySQLContainer;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueRepublishService;
import kr.kro.airbob.core.domain.coupon.CouponIssueSavingService;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

/**
 * 발행한 발급이 소비자를 거쳐 저장되거나 격리되기까지의 전체 경로
 * MySQL을 멈췄다 살리므로 모두가 함께 쓰는 SharedContainers.MYSQL 대신 자기 MySQL 사용
 */
@SpringBootTest(properties = {
	"spring.cloud.aws.s3.enabled=false",
	// 로컬 compose의 일반 Redis에 붙지 않도록 닫힌 포트
	"spring.data.redis.port=1",
	// 멈춘 DB에 대한 한 번의 시도를 짧게 끝내 재시도 간격만 관찰
	"spring.datasource.hikari.connection-timeout=1000"
})
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EmbeddedKafka(partitions = 3, topics = {CouponIssueConfirmedV1.TOPIC,
	CouponIssueListenerIntegrationTest.DLT}, bootstrapServersProperty = "spring.kafka.bootstrap-servers", brokerProperties = "auto.create.topics.enable=false")
class CouponIssueListenerIntegrationTest extends ContextTest {

	static final String DLT = "COUPON_ISSUANCE.events.DLT";
	private static final long COUPON = 1L;
	private static final long OTHER_COUPON = 2L;
	private static final long MISSING_MEMBER = 999_999L;
	private static final Duration WAIT = Duration.ofSeconds(30);
	private static final StoppableMySql MYSQL = new StoppableMySql();
	private static final CouponRedisFixture REDIS = new CouponRedisFixture(CouponRedisContainer.shared());

	static {
		MYSQL.start();
	}

	@Autowired
	private CouponIssuePublisher publisher;
	@Autowired
	private CouponIssueRepublishService republishService;
	@Autowired
	private CouponIssuanceStore store;
	@Autowired
	private KafkaListenerEndpointRegistry listeners;
	@Autowired
	private EmbeddedKafkaBroker broker;
	@Autowired
	@Qualifier(CouponIssuanceKafkaPublisherConfiguration.KAFKA_TEMPLATE)
	private KafkaTemplate<String, String> kafkaTemplate;
	@Autowired
	private JdbcTemplate jdbc;
	@MockitoSpyBean
	private CouponIssueSavingService savingService;
	@MockitoSpyBean
	private OperatorAlertOutboxPublisher alertPublisher;
	private Map<TopicPartition, Long> dltOffsetsBefore;

	@DynamicPropertySource
	static void containers(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
		registry.add("spring.datasource.username", MYSQL::getUsername);
		registry.add("spring.datasource.password", MYSQL::getPassword);
		registry.add("coupon.redis.host", () -> CouponRedisContainer.shared().properties().host());
		registry.add("coupon.redis.port", () -> CouponRedisContainer.shared().properties().port());
	}

	@AfterAll
	static void stopContainers() {
		REDIS.close();
		MYSQL.stop();
	}

	@BeforeEach
	void setUp() {
		for (String table : List.of("coupon_issue_quarantine", "coupon_saved_count", "outbox", "member_coupon",
			"coupon", "member")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.batchUpdate("""
			INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
			VALUES (?, '회원', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic', NOW(6))
			""", IntStream.rangeClosed(1, 300).mapToObj(id -> new Object[] {id}).toList());
		REDIS.clear();
		REDIS.markReady();
		for (long couponId : new long[] {COUPON, OTHER_COUPON}) {
			jdbc.update("""
				INSERT INTO coupon (id, name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
				issue_end_at, usable_from, usable_until, stock_prepared_at, created_at, updated_at)
				VALUES (?, '쿠폰', 'FIXED_AMOUNT', 1000, 1, 1000, NOW(6), NOW(6) + INTERVAL 1 DAY, NOW(6),
				NOW(6) + INTERVAL 30 DAY, NOW(6), NOW(6), NOW(6))
				""", couponId);
			REDIS.createCampaign(couponId, 1000, REDIS.time().minus(Duration.ofHours(1)),
				REDIS.time().plus(Duration.ofHours(1)));
		}
		dltOffsetsBefore = readEndOffsets(DLT);
	}

	@AfterEach
	void stopListeners() {
		listeners.getListenerContainers().forEach(MessageListenerContainer::stop);
	}

	@Test
	@DisplayName("발행한 발급을 소비자 셋이 나눠 저장해도 모두 한 장씩 저장되고 저장 수가 맞는다")
	void savesPublishedIssuesWithThreeConsumers() throws Exception {
		startListeners();
		for (long member = 1; member <= 300; member++) {
			publisher.publish(confirm(COUPON, member));
			publisher.publish(confirm(OTHER_COUPON, member));
		}

		Awaitility.await().atMost(WAIT).untilAsserted(() -> {
			assertThat(savedCount(COUPON)).isEqualTo(300);
			assertThat(savedCount(OTHER_COUPON)).isEqualTo(300);
			assertThat(REDIS.waiting("pending")).isEmpty();
		});
		assertThat(savedMembers(COUPON)).hasSize(300);
		assertThat(countNewDltRecords()).isZero();
	}

	@Test
	@DisplayName("확정한 뒤 발행되지 못한 발급은 다시 발행을 거쳐 저장된다")
	void savesIssueThatWasNeverPublished() {
		CouponIssueId issueId = confirm(COUPON, 1);
		REDIS.changePublishDue(issueId.toValue(), REDIS.time().minusSeconds(1));
		startListeners();

		republishService.republishDue();

		Awaitility.await().atMost(WAIT).untilAsserted(() -> {
			assertThat(savedMembers(COUPON)).containsExactly(1L);
			assertThat(REDIS.waiting("pending")).isEmpty();
			assertThat(REDIS.waiting("publish-due")).isEmpty();
		});
	}

	@Test
	@DisplayName("한 묶음 가운데 해석할 수 없는 메시지와 없는 회원의 발급만 격리하고 앞뒤 발급은 저장한다")
	void quarantinesOnlyUnsavableIssuesInOneBatch() throws Exception {
		CouponIssueId first = confirm(COUPON, 1);
		CouponIssueId unreadable = confirm(COUPON, 2);
		CouponIssueId between = confirm(COUPON, 3);
		CouponIssueId missingMember = confirm(COUPON, MISSING_MEMBER);
		CouponIssueId last = confirm(COUPON, 4);
		startListeners();
		pauseSaving();
		// 멈춰 둔 동안 한 파티션에 쌓아 한 묶음으로 전달
		sendToPartitionZero(first, message(first));
		long unreadableOffset = sendToPartitionZero(unreadable, "{\"broken\":");
		sendToPartitionZero(between, message(between));
		long missingMemberOffset = sendToPartitionZero(missingMember, message(missingMember));
		sendToPartitionZero(last, message(last));

		savingContainer().resume();

		Awaitility.await().atMost(WAIT).untilAsserted(() -> {
			assertThat(savedMembers(COUPON)).containsExactlyInAnyOrder(1L, 3L, 4L);
			assertThat(quarantines()).containsExactlyInAnyOrder("2|UNREADABLE_MESSAGE|QUARANTINED",
				MISSING_MEMBER + "|MEMBER_NOT_FOUND|QUARANTINED");
			assertThat(REDIS.waiting("pending")).isEmpty();
		});
		assertThat(alerts()).hasSize(2).allSatisfy(alert -> assertThat(alert)
			.contains("COUPON_ISSUE_QUARANTINED", "\"source_topic\":\"COUPON_ISSUANCE.events\""));
		// 레코드마다 정해진 헤더가 하나씩만 있음, 예외 메시지나 스택을 싣는 프레임워크 기본 헤더가 없음
		assertThat(readNewDltRecords()).extracting(this::readHeaders).containsExactlyInAnyOrder(
			dltHeaders(unreadable, CouponIssueQuarantineCause.UNREADABLE_MESSAGE, unreadableOffset),
			dltHeaders(missingMember, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, missingMemberOffset));
		assertThat(savedCount(COUPON)).isEqualTo(3);
	}

	@Test
	@DisplayName("같은 발급의 읽을 수 없는 사본과 정상 사본이 함께 와도 먼저 온 쪽으로 저장과 격리 가운데 하나만 된다")
	void eitherSavesOrQuarantinesSameIssue() throws Exception {
		CouponIssueId quarantinedFirst = confirm(COUPON, 1);
		CouponIssueId savedFirst = confirm(COUPON, 2);
		startListeners();
		pauseSaving();
		sendToPartitionZero(quarantinedFirst, "{\"broken\":");
		sendToPartitionZero(quarantinedFirst, message(quarantinedFirst));
		sendToPartitionZero(savedFirst, message(savedFirst));
		long lastOffset = sendToPartitionZero(savedFirst, "{\"broken\":");

		savingContainer().resume();

		awaitCommitted(0, lastOffset + 1);
		assertThat(savedMembers(COUPON)).containsExactly(2L);
		assertThat(quarantines()).containsExactly("1|UNREADABLE_MESSAGE|QUARANTINED");
		assertThat(alerts()).hasSize(1);
		assertThat(REDIS.waiting("pending")).isEmpty();
	}

	@Test
	@DisplayName("격리 기록에 실패하면 쉬었다 다시 시도해 한 번만 격리하고, 뒤의 발급은 그 뒤에 저장한다")
	void retriesQuarantineBeforeSavingNextIssues() throws Exception {
		CouponIssueId missingMember = confirm(COUPON, MISSING_MEMBER);
		CouponIssueId next = confirm(COUPON, 1);
		willThrow(new IllegalStateException("outbox failed")).willThrow(new IllegalStateException("outbox failed"))
			.willCallRealMethod().given(alertPublisher).append(any());
		startListeners();
		pauseSaving();
		sendToPartitionZero(missingMember, message(missingMember));
		long lastOffset = sendToPartitionZero(next, message(next));

		long startedAt = System.nanoTime();
		savingContainer().resume();

		awaitCommitted(0, lastOffset + 1);
		// 1초와 2초를 쉰 뒤 성공
		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isGreaterThan(Duration.ofMillis(2_800));
		assertThat(quarantines()).containsExactly(MISSING_MEMBER + "|MEMBER_NOT_FOUND|QUARANTINED");
		assertThat(alerts()).hasSize(1);
		assertThat(savedMembers(COUPON)).containsExactly(1L);
		assertThat(REDIS.waiting("pending")).isEmpty();
	}

	@Test
	@DisplayName("헤더까지 읽을 수 없는 메시지는 격리 기록 없이 알림만 남기고 뒤 발급은 저장한다")
	void onlyAlertsForUnidentifiedMessage() throws Exception {
		CouponIssueId next = confirm(COUPON, 1);
		kafkaTemplate.send(new ProducerRecord<>(CouponIssueConfirmedV1.TOPIC, 0, "1", "broken"))
			.get(10, TimeUnit.SECONDS);
		sendToPartitionZero(next, message(next));

		startListeners();

		Awaitility.await().atMost(WAIT).untilAsserted(() -> {
			assertThat(savedMembers(COUPON)).containsExactly(1L);
			assertThat(alerts()).hasSize(1);
		});
		assertThat(quarantines()).isEmpty();
	}

	@Test
	@DisplayName("MySQL이 멈춘 동안에는 5초를 넘지 않는 간격으로 계속 다시 시도하고, 살아나면 저장할 수 없는 한 건만 격리하고 모두 저장한다")
	void retriesUntilDatabaseRecovers() throws Exception {
		List<CouponIssueId> normal = List.of(confirm(COUPON, 1), confirm(COUPON, 2), confirm(COUPON, 3));
		CouponIssueId missingMember = confirm(COUPON, MISSING_MEMBER);
		CouponIssueId afterMissing = confirm(COUPON, 4);
		Map<String, List<Attempt>> attempts = recordSaveAttempts();
		startListeners();
		pauseSaving();
		MYSQL.halt();
		Map<TopicPartition, Long> endOffsetsBefore = readEndOffsets(CouponIssueConfirmedV1.TOPIC);
		try {
			// 멈춰 둔 동안 쌓아 파티션마다 한 묶음으로 전달
			sendToPartition(1, normal.get(0), message(normal.get(0)));
			sendToPartition(1, normal.get(1), message(normal.get(1)));
			// 묶음을 재시도하다 만나는 저장할 수 없는 발급
			sendToPartitionZero(normal.get(2), message(normal.get(2)));
			sendToPartitionZero(missingMember, message(missingMember));
			sendToPartitionZero(afterMissing, message(afterMissing));
			savingContainer().resume();
			Awaitility.await().atMost(Duration.ofSeconds(50))
				.until(() -> attempts.size() >= 2 && attempts.values().stream().allMatch(list -> list.size() >= 6));
			assertThat(countNewDltRecords()).isZero();
			// 저장하지 못한 발급을 지나쳐 커밋하면 소비자가 다시 뜰 때 건너뜀
			assertThat(readCommittedOffsets()).allSatisfy((partition, committed) -> assertThat(committed)
				.isLessThanOrEqualTo(endOffsetsBefore.get(partition)));
		} finally {
			MYSQL.resume();
		}

		// MySQL이 막 살아나는 동안에는 확인용 조회도 실패
		Awaitility.await().atMost(WAIT).ignoreExceptions().untilAsserted(() -> {
			assertThat(savedMembers(COUPON)).containsExactlyInAnyOrder(1L, 2L, 3L, 4L);
			assertThat(quarantines()).containsExactly(MISSING_MEMBER + "|MEMBER_NOT_FOUND|QUARANTINED");
			assertThat(REDIS.waiting("pending")).isEmpty();
		});
		assertThat(countNewDltRecords()).isEqualTo(1);
		assertThat(attempts.values()).allSatisfy(list -> assertBackOff(list.subList(0, 6)));
		assertThat(attempts.values()).extracting(list -> list.getFirst().issues()).containsExactlyInAnyOrder(2, 3);
	}

	private void assertBackOff(List<Attempt> attempts) {
		long[] expectedSeconds = {1, 2, 4, 5, 5};
		for (int index = 0; index < expectedSeconds.length; index++) {
			Duration interval = Duration.ofNanos(
				attempts.get(index + 1).startedNanos() - attempts.get(index).endedNanos());
			assertThat(interval).isBetween(Duration.ofSeconds(expectedSeconds[index]).minusMillis(200),
				Duration.ofSeconds(expectedSeconds[index]).plusMillis(700));
		}
	}

	private Map<String, List<Attempt>> recordSaveAttempts() {
		Map<String, List<Attempt>> attempts = new ConcurrentHashMap<>();
		willAnswer(invocation -> {
			long startedNanos = System.nanoTime();
			try {
				return invocation.callRealMethod();
			} finally {
				attempts.computeIfAbsent(Thread.currentThread().getName(), ignored -> new CopyOnWriteArrayList<>())
					.add(new Attempt(invocation.<List<?>>getArgument(0).size(), startedNanos, System.nanoTime()));
			}
		}).given(savingService).save(anyList());
		return attempts;
	}

	/** 저장 소비자 셋이 파티션을 하나씩 나눠 맡을 때까지 기다림, 그 전에는 한 소비자가 여러 파티션을 함께 받기도 함 */
	private void startListeners() {
		savingContainer().start();
		Awaitility.await().atMost(WAIT).untilAsserted(() -> assertThat(savingContainer().getContainers()).hasSize(3)
			.allSatisfy(consumer -> assertThat(consumer.getAssignedPartitions()).hasSize(1)));
	}

	private void pauseSaving() {
		savingContainer().pause();
		Awaitility.await().atMost(WAIT).until(savingContainer()::isContainerPaused);
	}

	private ConcurrentMessageListenerContainer<?, ?> savingContainer() {
		return (ConcurrentMessageListenerContainer<?, ?>)listeners.getListenerContainer(
			CouponIssueListener.SAVING_LISTENER_ID);
	}

	private CouponIssueId confirm(long couponId, long memberId) {
		return store.issue(couponId, memberId).issueId().orElseThrow();
	}

	private String message(CouponIssueId issueId) {
		return """
			{"event_id":"710470d6-8bb8-4fd4-8249-5f2f52a1afcc","event_type":"COUPON_ISSUE_CONFIRMED",\
			"event_version":"1","occurred_at":"%5$s","payload":{"coupon_id":%1$d,"member_id":%2$d,\
			"issue_number":%3$d,"issued_at":"%4$s"}}""".formatted(issueId.couponId(), issueId.memberId(),
			issueId.issueNumber(), issueId.issuedAt(), Instant.EPOCH);
	}

	private long sendToPartitionZero(CouponIssueId issueId, String message) throws Exception {
		return sendToPartition(0, issueId, message);
	}

	/** @return 보낸 레코드의 오프셋 */
	private long sendToPartition(int partition, CouponIssueId issueId, String message) throws Exception {
		ProducerRecord<String, String> record = new ProducerRecord<>(
			CouponIssueConfirmedV1.TOPIC, partition, String.valueOf(issueId.memberId()), message);
		record.headers().add(CouponIssueConfirmedV1.ISSUE_ID_HEADER,
			issueId.toValue().getBytes(StandardCharsets.UTF_8));
		return kafkaTemplate.send(record).get(10, TimeUnit.SECONDS).getRecordMetadata().offset();
	}

	private void awaitCommitted(int partition, long offset) {
		Awaitility.await().atMost(WAIT).untilAsserted(() -> assertThat(readCommittedOffsets())
			.containsEntry(new TopicPartition(CouponIssueConfirmedV1.TOPIC, partition), offset));
	}

	private long countNewDltRecords() {
		return readEndOffsets(DLT).entrySet().stream()
			.mapToLong(end -> end.getValue() - dltOffsetsBefore.get(end.getKey())).sum();
	}

	private Map<TopicPartition, Long> readEndOffsets(String topic) {
		try (Consumer<String, String> consumer = createConsumer("coupon-assertion", topic)) {
			return consumer.endOffsets(consumer.assignment());
		}
	}

	/** 저장 소비자 그룹이 커밋한 위치, 커밋한 적 없는 파티션은 없음 */
	private Map<TopicPartition, Long> readCommittedOffsets() {
		try (Consumer<String, String> consumer = createConsumer(savingContainer().getGroupId(),
			CouponIssueConfirmedV1.TOPIC)) {
			Map<TopicPartition, Long> committed = new HashMap<>();
			consumer.committed(consumer.assignment()).forEach((partition, offset) -> {
				if (offset != null) {
					committed.put(partition, offset.offset());
				}
			});
			return committed;
		}
	}

	/** 이번 테스트에서 DLT에 쌓인 레코드 */
	private List<ConsumerRecord<String, String>> readNewDltRecords() {
		try (Consumer<String, String> consumer = createConsumer("coupon-assertion", DLT)) {
			dltOffsetsBefore.forEach(consumer::seek);
			List<ConsumerRecord<String, String>> records = new ArrayList<>();
			KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(10), (int)countNewDltRecords())
				.forEach(records::add);
			return records;
		}
	}

	private List<String> readHeaders(ConsumerRecord<String, String> record) {
		List<String> headers = new ArrayList<>();
		record.headers().forEach(header -> headers.add(header.key() + "=" + switch (header.key()) {
			case KafkaHeaders.ORIGINAL_PARTITION -> ByteBuffer.wrap(header.value()).getInt();
			case KafkaHeaders.ORIGINAL_OFFSET -> ByteBuffer.wrap(header.value()).getLong();
			default -> new String(header.value(), StandardCharsets.UTF_8);
		}));
		return headers.stream().sorted().toList();
	}

	/** 0번 파티션에서 온 DLT 레코드가 가져야 할 헤더 전부 */
	private List<String> dltHeaders(CouponIssueId issueId, CouponIssueQuarantineCause cause, long offset) {
		return Stream.of(CouponIssueConfirmedV1.ISSUE_ID_HEADER + "=" + issueId.toValue(),
			KafkaHeaders.ORIGINAL_TOPIC + "=" + CouponIssueConfirmedV1.TOPIC, KafkaHeaders.ORIGINAL_PARTITION + "=0",
			KafkaHeaders.ORIGINAL_OFFSET + "=" + offset,
			CouponIssuanceKafkaConsumerConfiguration.QUARANTINE_CAUSE_HEADER + "=" + cause).sorted().toList();
	}

	private Consumer<String, String> createConsumer(String group, String topic) {
		Map<String, Object> properties = new HashMap<>(KafkaTestUtils.consumerProps(broker, group, false));
		properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<String, String>(properties)
			.createConsumer();
		consumer.assign(IntStream.range(0, 3).mapToObj(partition -> new TopicPartition(topic, partition)).toList());
		return consumer;
	}

	private int savedCount(long couponId) {
		return jdbc.queryForObject("SELECT COALESCE(SUM(saved_count), 0) FROM coupon_saved_count WHERE coupon_id = ?",
			Integer.class, couponId);
	}

	private List<Long> savedMembers(long couponId) {
		return jdbc.queryForList("SELECT member_id FROM member_coupon WHERE coupon_id = ?", Long.class, couponId);
	}

	private List<String> quarantines() {
		return jdbc.queryForList("SELECT CONCAT_WS('|', member_id, cause, status) FROM coupon_issue_quarantine",
			String.class);
	}

	private List<String> alerts() {
		return new ArrayList<>(jdbc.queryForList("SELECT payload FROM outbox", String.class));
	}

	private record Attempt(int issues, long startedNanos, long endedNanos) {
	}

	/**
	 * 같은 호스트 포트와 데이터로 멈췄다 다시 띄울 수 있는 MySQL
	 * Docker가 다시 띄울 때 임의 포트를 새로 매기므로 빈 포트를 골라 고정
	 */
	private static final class StoppableMySql extends MySQLContainer {

		private StoppableMySql() {
			super("mysql:8.4.11");
			withDatabaseName("airbobdb_coupon_listener");
			withCommand("--log-bin-trust-function-creators=1");
			setPortBindings(List.of(findFreePort() + ":3306"));
		}

		private void halt() {
			getDockerClient().stopContainerCmd(getContainerId()).withTimeout(20).exec();
		}

		private void resume() {
			getDockerClient().startContainerCmd(getContainerId()).exec();
		}

		private static int findFreePort() {
			try (ServerSocket socket = new ServerSocket(0)) {
				return socket.getLocalPort();
			} catch (IOException exception) {
				throw new IllegalStateException("Failed to find a free port", exception);
			}
		}
	}
}
