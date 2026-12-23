package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.spy;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.RecordsToDelete;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.condition.EmbeddedKafkaCondition;
import org.springframework.kafka.test.context.EmbeddedKafka;

import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;

@Tag("context")
@EmbeddedKafka(partitions = 1, brokerProperties = "auto.create.topics.enable=false")
class CouponIssueSavingProgressIntegrationTest {

	private static final TopicPartition FIRST = new TopicPartition(CouponIssueConfirmedV1.TOPIC, 0);

	private final String group = "saving-group-" + UUID.randomUUID();
	private final EmbeddedKafkaBroker broker = EmbeddedKafkaCondition.getBroker();
	private Admin admin;
	private DefaultKafkaProducerFactory<String, String> producers;

	@BeforeEach
	void createTopic() throws Exception {
		admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString()));
		producers = new DefaultKafkaProducerFactory<>(Map.of(
			ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString(),
			ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
			ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
	}

	@AfterEach
	void deleteTopic() throws Exception {
		if (admin.listTopics().names().get().contains(CouponIssueConfirmedV1.TOPIC)) {
			admin.deleteTopics(List.of(CouponIssueConfirmedV1.TOPIC)).all().get();
		}
		producers.destroy();
		admin.close();
	}

	@Test
	@DisplayName("발행된 메시지가 없으면 커밋한 적이 없어도 모두 처리한 것이다")
	void acceptsTopicWithoutMessages() throws Exception {
		createPartitions();

		assertThat(progress(broker.getBrokersAsString()).awaitSaved()).isTrue();
	}

	@Test
	@DisplayName("한 파티션이라도 처리하지 못한 메시지가 남으면 3초까지 기다린 뒤 아니라고 답한다")
	void waitsUpToThreeSecondsForEveryPartition() throws Exception {
		createPartitions();
		send(0);
		send(1);
		commit(group, FIRST, 1);
		long startedAt = System.nanoTime();

		assertThat(progress(broker.getBrokersAsString()).awaitSaved()).isFalse();

		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isBetween(Duration.ofMillis(2_900),
			Duration.ofSeconds(6));
	}

	@Test
	@DisplayName("부른 시점까지의 메시지만 기다려, 그 뒤 발행이 이어져도 끝난다")
	void waitsOnlyForMessagesPublishedBeforeTheCall() throws Exception {
		createPartitions();
		send(0);
		CountDownLatch endsRead = new CountDownLatch(1);
		DefaultKafkaConsumerFactory<String, String> consumers = consumers(broker.getBrokersAsString());
		consumers.addPostProcessor(consumer -> {
			Consumer<String, String> observed = spy(consumer);
			willAnswer(invocation -> {
				Object ends = invocation.callRealMethod();
				endsRead.countDown();
				return ends;
			}).given(observed).endOffsets(anyCollection(), any());
			return observed;
		});
		CompletableFuture<Boolean> saved = CompletableFuture.supplyAsync(
			() -> new CouponIssueSavingProgress(consumers, group).awaitSaved());
		assertThat(endsRead.await(10, TimeUnit.SECONDS)).isTrue();
		send(0);
		commit(group, FIRST, 1);

		assertThat(saved.get(10, TimeUnit.SECONDS)).isTrue();
	}

	@Test
	@DisplayName("보관 기간이 지나 지워진 메시지는 기다리지 않는다")
	void ignoresDeletedMessages() throws Exception {
		createPartitions();
		send(0);
		admin.deleteRecords(Map.of(FIRST, RecordsToDelete.beforeOffset(1))).all().get();

		assertThat(progress(broker.getBrokersAsString()).awaitSaved()).isTrue();
	}

	@Test
	@DisplayName("토픽이 없거나 브로커가 응답하지 않으면 확인하지 못한 것으로 보고 아니라고 답한다")
	void rejectsWhenProgressIsUnknown() {
		assertThat(progress(broker.getBrokersAsString()).awaitSaved()).as("without the topic").isFalse();

		long startedAt = System.nanoTime();
		assertThat(progress("localhost:1").awaitSaved()).as("without a broker").isFalse();
		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(6));
	}

	private void createPartitions() throws Exception {
		admin.createTopics(List.of(new NewTopic(CouponIssueConfirmedV1.TOPIC, 3, (short)1))).all().get();
		// 새 브로커는 첫 커밋 때 오프셋 토픽을 만듦, 확인 제한 3초에 이 시간이 들지 않게 다른 그룹으로 먼저 커밋
		commit("warm-up", FIRST, 0);
	}

	private void send(int partition) throws Exception {
		try (var producer = producers.createProducer()) {
			producer.send(new ProducerRecord<>(CouponIssueConfirmedV1.TOPIC, partition, "1", "value")).get();
		}
	}

	private void commit(String groupId, TopicPartition partition, long offset) {
		try (Consumer<String, String> consumer = consumers(broker.getBrokersAsString()).createConsumer(groupId, null)) {
			consumer.assign(List.of(partition));
			consumer.commitSync(Map.of(partition, new OffsetAndMetadata(offset)));
		}
	}

	private CouponIssueSavingProgress progress(String bootstrapServers) {
		return new CouponIssueSavingProgress(consumers(bootstrapServers), group);
	}

	private static DefaultKafkaConsumerFactory<String, String> consumers(String bootstrapServers) {
		Map<String, Object> properties = new HashMap<>();
		properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
		properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
		properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
		return new DefaultKafkaConsumerFactory<>(properties);
	}
}
