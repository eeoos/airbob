package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
	@DisplayName("발행하던 브로커가 사라지면 약 10초 만에 실패로 끝난다")
	void failsInAboutTenSecondsAfterBrokerDisappears() throws Exception {
		CouponIssuePublisher publisher = publisher(startBroker());
		publisher.publish(ISSUE_ID).get(20, TimeUnit.SECONDS);
		broker.destroy();
		broker = null;

		long startedAt = System.nanoTime();
		CompletableFuture<Void> publication = publisher.publish(ISSUE_ID);
		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(1));

		assertThat(publication).failsWithin(Duration.ofSeconds(15));
		assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
			.isBetween(Duration.ofSeconds(9), Duration.ofSeconds(13));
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
