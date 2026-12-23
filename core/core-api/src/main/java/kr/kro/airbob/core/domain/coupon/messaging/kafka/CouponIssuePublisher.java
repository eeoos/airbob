package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.support.messaging.event.EventEnvelope;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;

/**
 * 확정된 발급의 직접 발행
 * 같은 발급은 몇 번을 발행해도 같은 내용이고, 중복은 소비자가 건너뜀
 */
@Component
public class CouponIssuePublisher {

	private final KafkaTemplate<String, String> kafkaTemplate;
	private final IntegrationEventCodec codec;

	public CouponIssuePublisher(
		@Qualifier(CouponIssuanceKafkaPublisherConfiguration.KAFKA_TEMPLATE)
		KafkaTemplate<String, String> kafkaTemplate,
		IntegrationEventCodec codec) {
		this.kafkaTemplate = kafkaTemplate;
		this.codec = codec;
	}

	/**
	 * 브로커의 ack로 끝나는 결과, 발행하지 못한 모든 경우는 던지지 않고 실패로 끝난 결과
	 */
	public CompletableFuture<Void> publish(CouponIssueId issueId) {
		try {
			return kafkaTemplate.send(createRecord(issueId)).thenAccept(ignored -> {});
		} catch (KafkaException | org.apache.kafka.common.KafkaException failure) {
			// 브로커 정보를 얻지 못하거나 브로커 이름을 찾지 못하는 등 보내기 전에 실패
			return CompletableFuture.failedFuture(failure);
		}
	}

	private ProducerRecord<String, String> createRecord(CouponIssueId issueId) {
		CouponIssueConfirmedV1 event = CouponIssueConfirmedV1.from(issueId);
		byte[] issueIdValue = issueId.toValue().getBytes(StandardCharsets.UTF_8);
		String message = codec.encode(
			EventEnvelope.of(UUID.nameUUIDFromBytes(issueIdValue), issueId.issuedAt(), event));
		ProducerRecord<String, String> record = new ProducerRecord<>(
			CouponIssueConfirmedV1.TOPIC, event.partitionKey(), message);
		record.headers().add(CouponIssueConfirmedV1.ISSUE_ID_HEADER, issueIdValue);
		return record;
	}
}
