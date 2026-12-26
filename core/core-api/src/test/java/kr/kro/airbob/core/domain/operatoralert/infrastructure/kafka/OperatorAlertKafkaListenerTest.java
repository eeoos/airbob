package kr.kro.airbob.core.domain.operatoralert.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.support.KafkaHeaders;

import kr.kro.airbob.core.domain.operatoralert.OperatorAlertGateway;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertKind;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertRequestedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSummaryCode;
import kr.kro.airbob.core.domain.operatoralert.monitoring.OperatorAlertMetrics;
import kr.kro.airbob.core.domain.search.messaging.event.AccommodationSearchRefreshRequestedV1;
import kr.kro.airbob.core.support.messaging.event.EventEnvelope;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.event.InvalidIntegrationEventException;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
@DisplayName("operator alert Kafka listener")
class OperatorAlertKafkaListenerTest {

	private static final String DLT_TOPIC = OperatorAlertRequestedV1.TOPIC + ".DLT";

	@Mock
	private OperatorAlertGateway gateway;
	@Mock
	private OperatorAlertMetrics metrics;
	@Mock
	private Acknowledgment acknowledgment;
	private IntegrationEventCodec codec;
	private OperatorAlertKafkaListener listener;
	private OperatorAlertRequestedV1 event;
	private String message;

	@BeforeEach
	void setUp() {
		codec = new IntegrationEventCodec(JsonMapper.builderWithJackson2Defaults().build());
		listener = new OperatorAlertKafkaListener(codec, gateway, metrics);
		event = OperatorAlertRequestedV1.create(
			OperatorAlertKind.ACCOMMODATION_INDEX_QUARANTINED,
			UUID.fromString("344e728f-4e7f-4a65-a923-5bddb38d359a"),
			OperatorAlertSummaryCode.INDEX_REFRESH_FAILED,
			new OperatorAlertSourcePosition(
				AccommodationSearchRefreshRequestedV1.TOPIC, 1, 8L),
			null, null, UUID.fromString("391a1782-a1ef-42dd-a1e0-9d940f45694b"));
		message = codec.encode(EventEnvelope.of(
			UUID.fromString("353482cb-aa4c-4c26-80ff-9fe1b9b35189"),
			java.time.Instant.parse("2026-08-17T00:00:00Z"), event));
	}

	@Test
	void acknowledgesOnlyAfterGatewayDeliveryAndMetricRecording() {
		listener.handle(message, acknowledgment);

		InOrder order = inOrder(gateway, metrics, acknowledgment);
		then(gateway).should(order).deliver(event);
		then(metrics).should(order).delivered();
		then(acknowledgment).should(order).acknowledge();
	}

	@Test
	void propagatesTransportFailureWithoutAcknowledging() {
		willThrow(new IllegalStateException("slack transport unavailable"))
			.given(gateway).deliver(event);

		assertThatThrownBy(() -> listener.handle(message, acknowledgment))
			.isInstanceOf(IllegalStateException.class);
		then(metrics).should().failed();
		then(acknowledgment).shouldHaveNoInteractions();
	}

	@Test
	void rejectsForgedSourceTopicBeforeSlackDelivery() {
		String forged = message.replace(
			"\"source_topic\":\""
				+ AccommodationSearchRefreshRequestedV1.TOPIC + "\"",
			"\"source_topic\":\"EVIL.events\"");

		assertThatThrownBy(() -> listener.handle(forged, acknowledgment))
			.isInstanceOf(InvalidIntegrationEventException.class);

		then(gateway).shouldHaveNoInteractions();
		then(metrics).shouldHaveNoInteractions();
		then(acknowledgment).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("알림 DLT는 Slack을 부르지 않고 DLT 지표를 올린 뒤 ACK하며, 로그에는 알림 UUID와 원본 좌표만 남긴다")
	void logsAlertUidWithOriginalCoordinatesInDltWithoutCallingTheGateway(CapturedOutput output) {
		listener.handleDlt(
			dltRecord(message, OperatorAlertRequestedV1.TOPIC, 2, 99L), acknowledgment);

		InOrder order = inOrder(metrics, acknowledgment);
		then(metrics).should(order).dlt();
		then(acknowledgment).should(order).acknowledge();
		then(gateway).shouldHaveNoInteractions();
		assertThat(output).contains(
			"operator alert retained in DLT. alertUid=" + event.alertUid()
				+ ", topic=" + OperatorAlertRequestedV1.TOPIC + ", partition=2, offset=99");
	}

	@Test
	@DisplayName("알림 DLT 로그는 조작한 원본 topic 대신 DLT 레코드 자신의 좌표를 남기고, 읽을 수 없는 값은 알림 UUID 없이 남긴다")
	void logsReceivedDltCoordinatesForForgedOriginalTopic(CapturedOutput output) {
		listener.handleDlt(
			dltRecord("not-json", "EVIL.events", 2, 99L), acknowledgment);

		then(metrics).should().dlt();
		then(acknowledgment).should().acknowledge();
		assertThat(output)
			.contains("operator alert retained in DLT. alertUid=null, topic=" + DLT_TOPIC
				+ ", partition=0, offset=7")
			.doesNotContain("EVIL.events");
	}

	@Test
	void configuresDedicatedRetryAndDltWithoutTopicAutoCreation() throws Exception {
		var method = OperatorAlertKafkaListener.class
			.getMethod("handle", String.class, Acknowledgment.class);
		RetryableTopic retry = method.getAnnotation(RetryableTopic.class);
		KafkaListener kafka = method.getAnnotation(KafkaListener.class);

		assertThat(retry.autoCreateTopics()).isEqualTo("false");
		assertThat(retry.retryTopicSuffix()).isEqualTo(".RETRY");
		assertThat(retry.dltTopicSuffix()).isEqualTo(".DLT");
		assertThat(retry.dltStrategy()).isEqualTo(DltStrategy.FAIL_ON_ERROR);
		assertThat(retry.exclude()).containsExactly(InvalidIntegrationEventException.class);
		assertThat(retry.kafkaTemplate()).isEqualTo("operatorAlertRetryKafkaTemplate");
		assertThat(kafka.topics())
			.containsExactly(OperatorAlertRequestedV1.TOPIC);
		assertThat(kafka.autoStartup())
			.isEqualTo("${operator-alert.kafka.auto-startup:true}");
	}

	private ConsumerRecord<String, String> dltRecord(
		String value,
		String originalTopic,
		int originalPartition,
		long originalOffset) {
		ConsumerRecord<String, String> record = new ConsumerRecord<>(DLT_TOPIC, 0, 7L, null, value);
		record.headers().add(KafkaHeaders.ORIGINAL_TOPIC, originalTopic.getBytes(StandardCharsets.UTF_8));
		record.headers().add(
			KafkaHeaders.ORIGINAL_PARTITION,
			ByteBuffer.allocate(Integer.BYTES).putInt(originalPartition).array());
		record.headers().add(
			KafkaHeaders.ORIGINAL_OFFSET,
			ByteBuffer.allocate(Long.BYTES).putLong(originalOffset).array());
		return record;
	}
}
