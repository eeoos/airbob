package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.quota.ClientQuotaAlteration;
import org.apache.kafka.common.quota.ClientQuotaEntity;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import tools.jackson.databind.json.JsonMapper;

/**
 * 쿠폰 전용 producer가 실제 브로커에 남기는 레코드와 브로커가 없을 때의 실패 시간
 * 브로커를 멈추는 테스트가 있어 테스트마다 자기 브로커를 띄움
 */
@Tag("context")
class CouponIssuePublisherIntegrationTest {

	private static final CouponIssueId ISSUE_ID = new CouponIssueId(7, 42, 3,
		Instant.parse("2026-12-23T01:00:00.123456Z"));

	private final IntegrationEventCodec codec = new IntegrationEventCodec(
		JsonMapper.builderWithJackson2Defaults().build());
	private EmbeddedKafkaBroker broker;
	private ProducerFactory<String, String> producerFactory;

	@AfterEach
	void tearDown() throws Exception {
		if (producerFactory instanceof DefaultKafkaProducerFactory<String, String> factory) {
			factory.destroy();
		}
		if (broker != null) {
			broker.destroy();
		}
	}

	@Test
	@DisplayName("회원 ID를 키로, 발급 내용을 본문으로, 발급 식별자를 헤더로 발행한다")
	void publishesIssueWithMemberKeyAndIssueIdHeader() throws Exception {
		CouponIssuePublisher publisher = publisher(startBroker());

		publisher.publish(ISSUE_ID).get(20, TimeUnit.SECONDS);

		ConsumerRecord<String, String> record = singleRecord();
		assertThat(record.key()).isEqualTo("42");
		CouponIssueConfirmedV1 event = codec.decode(
			record.value(), CouponIssueConfirmedV1.DESCRIPTOR, CouponIssueConfirmedV1.class).payload();
		assertThat(event.toIssueId()).isEqualTo(ISSUE_ID);
		assertThat(record.headers().toArray()).singleElement().satisfies(header -> {
			assertThat(header.key()).isEqualTo(CouponIssueConfirmedV1.ISSUE_ID_HEADER);
			assertThat(new String(header.value(), StandardCharsets.UTF_8)).isEqualTo(ISSUE_ID.toValue());
		});
	}

	@Test
	@Timeout(90)
	@DisplayName("브로커에 붙어 있어도 보내지 못한 발행은 약 10초 만에 실패로 끝난다")
	void failsInAboutTenSecondsWhenNotDelivered() throws Exception {
		String bootstrapServers = startBroker();
		CouponIssuePublisher publisher = publisher(bootstrapServers);
		limitProducersToOneBytePerSecond(bootstrapServers);

		// 제한이 적용된 뒤 첫 발행까지는 ack를 받고, 그다음 발행은 제한이 풀릴 때까지 producer 안에서 기다림
		long startedAt;
		CompletableFuture<Void> publication;
		do {
			startedAt = System.nanoTime();
			publication = publisher.publish(ISSUE_ID);
		} while (isDoneWithinOneSecond(publication));

		assertFailedWithin(publication, Duration.ofSeconds(15));
		assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
			.isBetween(Duration.ofSeconds(9), Duration.ofSeconds(13));
	}

	@Test
	@DisplayName("발행하던 브로커가 사라져도 호출한 스레드를 1초 넘게 묶지 않고 약 10초 안에 실패로 끝난다")
	void failsWithinTenSecondsAfterBrokerDisappears() throws Exception {
		CouponIssuePublisher publisher = publisher(startBroker());
		publisher.publish(ISSUE_ID).get(20, TimeUnit.SECONDS);
		broker.destroy();
		broker = null;

		long startedAt = System.nanoTime();
		CompletableFuture<Void> publication = publisher.publish(ISSUE_ID);

		// 클라이언트가 토픽 정보를 이미 버렸으면 0.5초, 아직 가지고 있으면 10초 만에 실패
		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(1));
		assertFailedWithin(publication, Duration.ofSeconds(13));
	}

	@Test
	@DisplayName("브로커 이름을 찾지 못해도 예외를 던지지 않고 실패로 끝난 결과를 돌려준다")
	void returnsFailureWhenBrokerNameIsUnknown() {
		CouponIssuePublisher publisher = publisher("no-such-broker.invalid:9092");

		assertThat(publisher.publish(ISSUE_ID)).isCompletedExceptionally();
	}

	@Test
	@DisplayName("한 번도 붙지 못한 브로커로 발행하면 요청 스레드를 약 0.5초만 묶고 실패로 끝난다")
	void failsInHalfSecondWhenNeverConnected() {
		CouponIssuePublisher publisher = publisher("localhost:1");

		long startedAt = System.nanoTime();
		CompletableFuture<Void> publication = publisher.publish(ISSUE_ID);

		assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
			.isBetween(Duration.ofMillis(400), Duration.ofSeconds(2));
		assertThat(publication).isCompletedExceptionally();
	}

	private String startBroker() {
		broker = new EmbeddedKafkaKraftBroker(1, 3, CouponIssueConfirmedV1.TOPIC);
		broker.afterPropertiesSet();
		return broker.getBrokersAsString();
	}

	private void limitProducersToOneBytePerSecond(String bootstrapServers) throws Exception {
		ClientQuotaEntity everyClient = new ClientQuotaEntity(
			Collections.singletonMap(ClientQuotaEntity.CLIENT_ID, null));
		ClientQuotaAlteration limit = new ClientQuotaAlteration(everyClient,
			List.of(new ClientQuotaAlteration.Op("producer_byte_rate", 1.0)));
		try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers))) {
			admin.alterClientQuotas(List.of(limit)).all().get(20, TimeUnit.SECONDS);
		}
	}

	/** failsWithin만으로는 시간 안에 끝나지 않은 발행도 통과 */
	private void assertFailedWithin(CompletableFuture<Void> publication, Duration limit) {
		assertThat(publication).failsWithin(limit).withThrowableOfType(ExecutionException.class);
	}

	private boolean isDoneWithinOneSecond(CompletableFuture<Void> publication) throws Exception {
		try {
			publication.get(1, TimeUnit.SECONDS);
			return true;
		} catch (TimeoutException waiting) {
			return false;
		}
	}

	private CouponIssuePublisher publisher(String bootstrapServers) {
		KafkaProperties properties = new KafkaProperties();
		properties.setBootstrapServers(List.of(bootstrapServers));
		CouponIssuanceKafkaPublisherConfiguration configuration = new CouponIssuanceKafkaPublisherConfiguration();
		producerFactory = configuration.couponIssuanceProducerFactory(properties);
		return new CouponIssuePublisher(configuration.couponIssuanceKafkaTemplate(producerFactory), codec);
	}

	private ConsumerRecord<String, String> singleRecord() {
		Map<String, Object> properties = KafkaTestUtils.consumerProps(broker, "coupon-issue-assertion", false);
		try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(
			properties, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
			broker.consumeFromAnEmbeddedTopic(consumer, CouponIssueConfirmedV1.TOPIC);
			return KafkaTestUtils.getSingleRecord(consumer, CouponIssueConfirmedV1.TOPIC, Duration.ofSeconds(20));
		}
	}
}
