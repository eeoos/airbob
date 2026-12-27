package kr.kro.airbob.core.domain.operatoralert.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.BDDMockito.then;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.retrytopic.RetryTopicHeaders;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import com.sun.net.httpserver.HttpServer;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertEnqueueService;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertKind;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertRequestedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSummaryCode;
import kr.kro.airbob.core.domain.operatoralert.infrastructure.slack.OperatorAlertSlackConfiguration;
import kr.kro.airbob.core.domain.operatoralert.infrastructure.slack.OperatorAlertSlackProperties;
import kr.kro.airbob.core.domain.operatoralert.infrastructure.slack.SlackOperatorAlertGateway;
import kr.kro.airbob.core.domain.operatoralert.monitoring.OperatorAlertMetrics;
import kr.kro.airbob.core.support.messaging.event.EventEnvelope;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.kafka.MessagingKafkaConfiguration;
import kr.kro.airbob.core.support.messaging.kafka.SanitizingRetryKafkaTemplateFactory;
import tools.jackson.databind.json.JsonMapper;

@Tag("context")
@SpringJUnitConfig(OperatorAlertKafkaIntegrationTest.TestConfiguration.class)
@TestPropertySource(properties = {
	"spring.kafka.consumer.auto-offset-reset=earliest",
	"spring.kafka.consumer.enable-auto-commit=false",
	"spring.kafka.consumer.key-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
	"spring.kafka.consumer.value-deserializer=org.apache.kafka.common.serialization.StringDeserializer",
	"spring.kafka.listener.ack-mode=manual",
	"spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
	"spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
	"spring.jackson.property-naming-strategy=SNAKE_CASE",
	// application.yaml을 읽지 않는 컨텍스트라 운영과 같은 Jackson 2 기본값을 직접 지정
	"spring.jackson.use-jackson2-defaults=true",
	"operator-alert.kafka.group=operator-alert-delivery-group",
	"operator-alert.kafka.auto-startup=true",
	// 운영과 같은 총 4회 시도, 간격만 짧게
	"operator-alert.kafka.attempts=4",
	"operator-alert.kafka.backoff-ms=100"
})
@EmbeddedKafka(partitions = 3, topics = {
	OperatorAlertKafkaIntegrationTest.ALERT_TOPIC,
	OperatorAlertKafkaIntegrationTest.ALERT_RETRY_TOPIC,
	OperatorAlertKafkaIntegrationTest.ALERT_DLT_TOPIC
}, bootstrapServersProperty = "spring.kafka.bootstrap-servers", brokerProperties = "auto.create.topics.enable=false")
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@DisplayName("operator alert Kafka isolation")
class OperatorAlertKafkaIntegrationTest {

	static final String ALERT_TOPIC = "OPERATOR_ALERT.events";
	static final String ALERT_RETRY_TOPIC = "OPERATOR_ALERT.events.RETRY";
	static final String ALERT_DLT_TOPIC = "OPERATOR_ALERT.events.DLT";
	private static final int ATTEMPTS = 4;
	private static final Duration RECORD_WAIT = Duration.ofSeconds(60);
	private static final UUID SUBJECT_UID = UUID.fromString("18dc773f-055d-4416-a7f0-995772f0fe91");
	private static final UUID ALERT_UID = UUID.fromString("37938505-8b78-316f-9162-1a5790b0cf88");
	private static final String RAW_SECRET = "raw-provider-key-operator-alert-secret";
	private static final String CUSTOM_SECRET_HEADER = "x-provider-authorization";
	private static final long FUTURE_ATTACKER_BACKOFF_MILLIS = 30_000L;
	private static final Set<String> SAFE_HEADERS = Set.of(
		RetryTopicHeaders.DEFAULT_HEADER_ATTEMPTS,
		RetryTopicHeaders.DEFAULT_HEADER_BACKOFF_TIMESTAMP,
		RetryTopicHeaders.DEFAULT_HEADER_ORIGINAL_TIMESTAMP,
		KafkaHeaders.ORIGINAL_TOPIC,
		KafkaHeaders.ORIGINAL_PARTITION,
		KafkaHeaders.ORIGINAL_OFFSET);

	private final EmbeddedKafkaBroker broker;
	private final KafkaTemplate<String, String> template;
	private final SlackStub slack;
	private final MeterRegistry meterRegistry;
	private final OperatorAlertEnqueueService alertEnqueueService;
	private final IntegrationEventCodec codec;
	private Consumer<String, String> retryConsumer;
	private Consumer<String, String> dltConsumer;

	@Autowired
	OperatorAlertKafkaIntegrationTest(
		EmbeddedKafkaBroker broker,
		@Qualifier(MessagingKafkaConfiguration.KAFKA_TEMPLATE)
		KafkaTemplate<String, String> template,
		SlackStub slack,
		MeterRegistry meterRegistry,
		OperatorAlertEnqueueService alertEnqueueService,
		IntegrationEventCodec codec) {
		this.broker = broker;
		this.template = template;
		this.slack = slack;
		this.meterRegistry = meterRegistry;
		this.alertEnqueueService = alertEnqueueService;
		this.codec = codec;
	}

	@BeforeEach
	void setUp() {
		retryConsumer = consumer("operator-alert-retry-assertion");
		dltConsumer = consumer("operator-alert-dlt-assertion");
		broker.consumeFromAnEmbeddedTopic(retryConsumer, ALERT_RETRY_TOPIC);
		broker.consumeFromAnEmbeddedTopic(dltConsumer, ALERT_DLT_TOPIC);
	}

	@AfterEach
	void tearDown() {
		retryConsumer.close();
		dltConsumer.close();
	}

	@Test
	@DisplayName("계약에 맞지 않는 값은 재시도 없이 바로 DLT에 가고 Slack·실패 지표·새 알림 없이 DLT 지표만 오른다")
	void sendsPoisonStraightToDltWithoutRetryOrSecrets(CapturedOutput output) throws Exception {
		String poisonValue = "not-json paymentKey=" + RAW_SECRET;
		ProducerRecord<String, String> poison = new ProducerRecord<>(
			ALERT_TOPIC, 2, "secret-key-" + RAW_SECRET, poisonValue);
		poison.headers().add(
			CUSTOM_SECRET_HEADER, RAW_SECRET.getBytes(StandardCharsets.UTF_8));
		poison.headers().add(
			KafkaHeaders.EXCEPTION_MESSAGE, RAW_SECRET.getBytes(StandardCharsets.UTF_8));
		addSpoofedRetryHeaders(poison, System.currentTimeMillis() + FUTURE_ATTACKER_BACKOFF_MILLIS);

		long originalOffset = template.send(poison).get(10, TimeUnit.SECONDS)
			.getRecordMetadata().offset();

		ConsumerRecord<String, String> dlt = KafkaTestUtils.getSingleRecord(
			dltConsumer, ALERT_DLT_TOPIC, RECORD_WAIT);
		assertSafePoison(dlt);
		assertThat(readStringHeader(dlt, KafkaHeaders.ORIGINAL_TOPIC)).isEqualTo(ALERT_TOPIC);
		assertThat(readIntHeader(dlt, KafkaHeaders.ORIGINAL_PARTITION)).isEqualTo(2);
		assertThat(readLongHeader(dlt, KafkaHeaders.ORIGINAL_OFFSET)).isEqualTo(originalOffset);
		// DLT보다 먼저 나갔을 재시도 레코드가 없음
		assertThat(KafkaTestUtils.getRecords(retryConsumer, Duration.ofSeconds(2)).count()).isZero();
		await().atMost(RECORD_WAIT).untilAsserted(() -> assertThat(count(OperatorAlertMetrics.DLT_COUNT)).isOne());
		assertThat(count(OperatorAlertMetrics.FAILURE_COUNT)).isZero();
		assertThat(count(OperatorAlertMetrics.DELIVERED_COUNT)).isZero();
		assertThat(slack.requests()).isEmpty();
		then(alertEnqueueService).shouldHaveNoInteractions();
		assertThat(output)
			.contains("operator alert retained in DLT. alertUid=null, topic=" + ALERT_TOPIC
				+ ", partition=2, offset=" + originalOffset)
			.doesNotContain(RAW_SECRET, poisonValue);
	}

	@ParameterizedTest
	@ValueSource(ints = {404, 429, 503})
	@DisplayName("Slack이 같은 오류로 계속 답하면 4번 시도한 뒤 DLT에 남고 전달 지표는 오르지 않으며 새 알림도 만들지 않는다")
	void endsInDltAfterAllAttemptsOnPersistentSlackError(int status) throws Exception {
		slack.respondAlways(status);
		String message = message();

		long originalOffset = template.send(new ProducerRecord<>(ALERT_TOPIC, 1, "untrusted-key", message))
			.get(10, TimeUnit.SECONDS).getRecordMetadata().offset();

		ConsumerRecord<String, String> dlt = KafkaTestUtils.getSingleRecord(
			dltConsumer, ALERT_DLT_TOPIC, RECORD_WAIT);
		assertThat(dlt.value()).isEqualTo(message);
		assertThat(readIntHeader(dlt, KafkaHeaders.ORIGINAL_PARTITION)).isEqualTo(1);
		assertThat(readLongHeader(dlt, KafkaHeaders.ORIGINAL_OFFSET)).isEqualTo(originalOffset);
		ConsumerRecords<String, String> retries = KafkaTestUtils.getRecords(
			retryConsumer, RECORD_WAIT, ATTEMPTS - 1);
		List<Integer> retryAttempts = new ArrayList<>();
		retries.forEach(retry -> retryAttempts.add(
			readIntHeader(retry, RetryTopicHeaders.DEFAULT_HEADER_ATTEMPTS)));
		assertThat(retryAttempts).containsExactly(2, 3, 4);
		await().atMost(RECORD_WAIT).untilAsserted(() -> assertThat(count(OperatorAlertMetrics.DLT_COUNT)).isOne());
		assertThat(count(OperatorAlertMetrics.FAILURE_COUNT)).isEqualTo(ATTEMPTS);
		assertThat(count(OperatorAlertMetrics.DELIVERED_COUNT)).isZero();
		assertThat(slack.requests()).hasSize(ATTEMPTS);
		then(alertEnqueueService).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("첫 전송이 읽기 시간 초과면 재시도에서 전체 본문을 전달하고 DLT에 가지 않는다")
	void deliversWholeBodyOnRetryAfterReadTimeoutWithoutDlt() throws Exception {
		slack.delayFirstResponse(Duration.ofSeconds(2));
		String message = message();
		ProducerRecord<String, String> record = new ProducerRecord<>(ALERT_TOPIC, 0, "untrusted-key", message);
		long attackerBackoff = System.currentTimeMillis() + FUTURE_ATTACKER_BACKOFF_MILLIS;
		addSpoofedRetryHeaders(record, attackerBackoff);
		record.headers().add(CUSTOM_SECRET_HEADER, RAW_SECRET.getBytes(StandardCharsets.UTF_8));

		template.send(record).get(10, TimeUnit.SECONDS);

		ConsumerRecord<String, String> retry = KafkaTestUtils.getSingleRecord(
			retryConsumer, ALERT_RETRY_TOPIC, RECORD_WAIT);
		assertThat(retry.key()).isEqualTo(SUBJECT_UID.toString());
		assertThat(retry.value()).isEqualTo(message);
		assertThat(headerNames(retry)).isSubsetOf(SAFE_HEADERS).doesNotHaveDuplicates();
		assertThat(readIntHeader(retry, RetryTopicHeaders.DEFAULT_HEADER_ATTEMPTS)).isEqualTo(2);
		long originalTimestamp = readTimestampHeader(
			retry, RetryTopicHeaders.DEFAULT_HEADER_ORIGINAL_TIMESTAMP);
		long backoffTimestamp = readTimestampHeader(
			retry, RetryTopicHeaders.DEFAULT_HEADER_BACKOFF_TIMESTAMP);
		assertThat(backoffTimestamp).isGreaterThanOrEqualTo(originalTimestamp + 100L);
		assertThat(backoffTimestamp).isLessThan(attackerBackoff);
		await().atMost(RECORD_WAIT).untilAsserted(
			() -> assertThat(count(OperatorAlertMetrics.DELIVERED_COUNT)).isOne());
		assertThat(count(OperatorAlertMetrics.FAILURE_COUNT)).isOne();
		assertThat(slack.requests()).hasSize(2);
		JsonMapper reader = JsonMapper.builder().build();
		assertThat(reader.readTree(slack.requests().get(1))).isEqualTo(reader.readTree(
			reader.writeValueAsString(Map.of("text", """
				[Airbob operator alert]
				kind=PAYMENT_OPERATION_QUARANTINED
				summary_code=MESSAGE_PROCESSING_FAILED
				alert_uid=%s
				subject_uid=%s
				source_topic=PAYMENT_OPERATION.events
				source_partition=0
				source_offset=12""".formatted(ALERT_UID, SUBJECT_UID)))));
		assertThat(KafkaTestUtils.getRecords(dltConsumer, Duration.ofSeconds(3)).count()).isZero();
		assertThat(count(OperatorAlertMetrics.DLT_COUNT)).isZero();
	}

	private String message() {
		return codec.encode(EventEnvelope.of(
			UUID.fromString("343f7f20-3f4b-43df-b896-e95939e40d06"),
			Instant.parse("2026-08-17T00:00:00Z"),
			new OperatorAlertRequestedV1(
				ALERT_UID,
				OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED,
				SUBJECT_UID,
				"PAYMENT_OPERATION.events",
				0,
				12L,
				OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED,
				null,
				null)));
	}

	private double count(String meterName) {
		return meterRegistry.get(meterName).counter().count();
	}

	private void assertSafePoison(ConsumerRecord<String, String> record) {
		assertThat(record.value())
			.isEqualTo(SanitizingRetryKafkaTemplateFactory.SANITIZED_POISON)
			.doesNotContain(RAW_SECRET);
		assertThat(record.key()).isNull();
		assertThat(headerNames(record)).isSubsetOf(SAFE_HEADERS).doesNotHaveDuplicates();
		assertThat(headerValues(record)).noneMatch(value -> value.contains(RAW_SECRET));
		assertThat(record.headers().lastHeader(CUSTOM_SECRET_HEADER)).isNull();
		assertThat(record.headers().lastHeader(KafkaHeaders.EXCEPTION_MESSAGE)).isNull();
	}

	private void addSpoofedRetryHeaders(
		ProducerRecord<String, String> record,
		long attackerBackoff) {
		record.headers().add(
			RetryTopicHeaders.DEFAULT_HEADER_ATTEMPTS, intBytes(999));
		record.headers().add(
			RetryTopicHeaders.DEFAULT_HEADER_BACKOFF_TIMESTAMP,
			BigInteger.valueOf(attackerBackoff).toByteArray());
		record.headers().add(
			RetryTopicHeaders.DEFAULT_HEADER_ORIGINAL_TIMESTAMP,
			BigInteger.ONE.toByteArray());
		record.headers().add(
			KafkaHeaders.ORIGINAL_TOPIC,
			"SPOOFED.events".getBytes(StandardCharsets.UTF_8));
		record.headers().add(KafkaHeaders.ORIGINAL_PARTITION, intBytes(77));
		record.headers().add(KafkaHeaders.ORIGINAL_OFFSET, longBytes(999L));
	}

	private List<String> headerNames(ConsumerRecord<String, String> record) {
		List<String> names = new ArrayList<>();
		record.headers().forEach(header -> names.add(header.key()));
		return names;
	}

	private List<String> headerValues(ConsumerRecord<String, String> record) {
		List<String> values = new ArrayList<>();
		record.headers().forEach(header -> values.add(
			new String(header.value(), StandardCharsets.UTF_8)));
		return values;
	}

	private String readStringHeader(ConsumerRecord<String, String> record, String name) {
		return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
	}

	private int readIntHeader(ConsumerRecord<String, String> record, String name) {
		return ByteBuffer.wrap(record.headers().lastHeader(name).value()).getInt();
	}

	private long readLongHeader(ConsumerRecord<String, String> record, String name) {
		return ByteBuffer.wrap(record.headers().lastHeader(name).value()).getLong();
	}

	private long readTimestampHeader(ConsumerRecord<String, String> record, String name) {
		return new BigInteger(record.headers().lastHeader(name).value()).longValueExact();
	}

	private byte[] intBytes(int value) {
		return ByteBuffer.allocate(Integer.BYTES).putInt(value).array();
	}

	private byte[] longBytes(long value) {
		return ByteBuffer.allocate(Long.BYTES).putLong(value).array();
	}

	private Consumer<String, String> consumer(String groupId) {
		Map<String, Object> properties = KafkaTestUtils.consumerProps(groupId, "false", broker);
		properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
		return new DefaultKafkaConsumerFactory<>(
			properties, new StringDeserializer(), new StringDeserializer()).createConsumer();
	}

	/**
	 * Slack 수신 웹훅 대역(실제 HTTP)
	 * 받은 본문을 순서대로 기록, 기본은 200 응답
	 */
	static final class SlackStub implements AutoCloseable {

		private static final String PATH = "/services/test";

		private final HttpServer server;
		private final ExecutorService executor = Executors.newCachedThreadPool();
		private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
		private volatile int status = 200;
		private volatile Duration firstResponseDelay = Duration.ZERO;

		SlackStub() throws IOException {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext(PATH, exchange -> {
				requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				if (requests.size() == 1 && !firstResponseDelay.isZero()) {
					sleep(firstResponseDelay);
				}
				exchange.sendResponseHeaders(status, -1);
				exchange.close();
			});
			server.setExecutor(executor);
			server.start();
		}

		String url() {
			return "http://127.0.0.1:" + server.getAddress().getPort() + PATH;
		}

		void respondAlways(int status) {
			this.status = status;
		}

		void delayFirstResponse(Duration delay) {
			this.firstResponseDelay = delay;
		}

		List<String> requests() {
			return List.copyOf(requests);
		}

		private static void sleep(Duration delay) {
			try {
				Thread.sleep(delay);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			}
		}

		@Override
		public void close() {
			server.stop(0);
			executor.shutdownNow();
		}
	}

	@Configuration(proxyBeanMethods = false)
	@EnableKafka
	@Import({
		JacksonAutoConfiguration.class,
		KafkaAutoConfiguration.class,
		MessagingKafkaConfiguration.class,
		IntegrationEventCodec.class,
		OperatorAlertKafkaConsumerConfiguration.class,
		OperatorAlertKafkaPublisherConfiguration.class,
		OperatorAlertKafkaListener.class,
		OperatorAlertSlackConfiguration.class,
		SlackOperatorAlertGateway.class,
		OperatorAlertMetrics.class
	})
	static class TestConfiguration {

		@Bean
		SlackStub slackStub() throws IOException {
			return new SlackStub();
		}

		@Bean
		OperatorAlertSlackProperties operatorAlertSlackProperties(SlackStub slackStub) {
			return new OperatorAlertSlackProperties(
				true, slackStub.url(), Duration.ofMillis(500), Duration.ofMillis(500));
		}

		@Bean
		MeterRegistry meterRegistry() {
			return new SimpleMeterRegistry();
		}

		/**
		 * 알림 전송 리스너가 새 알림을 만들지 않는지 확인하는 대역
		 */
		@Bean
		OperatorAlertEnqueueService operatorAlertEnqueueService() {
			return org.mockito.Mockito.mock(OperatorAlertEnqueueService.class);
		}
	}
}
