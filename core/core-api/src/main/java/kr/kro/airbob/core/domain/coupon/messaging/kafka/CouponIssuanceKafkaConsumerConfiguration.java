package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties.AckMode;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd;
import org.springframework.kafka.support.KafkaHeaders;

import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventDestination;
import kr.kro.airbob.core.support.messaging.kafka.IntegrationEventKafkaListenerContainerFactoryBuilder;

/**
 * 쿠폰 발급 소비자 구성
 * 저장이 끝나야 다음 발급으로 넘어가므로 다른 흐름과 달리 재시도 토픽 없이 그 자리에서 재시도
 */
@Configuration(proxyBeanMethods = false)
public class CouponIssuanceKafkaConsumerConfiguration {

	public static final String CONTAINER_FACTORY = "couponIssuanceKafkaListenerContainerFactory";
	public static final String DLT_CONTAINER_FACTORY = "couponIssuanceDltKafkaListenerContainerFactory";
	/** DLT 레코드에 싣는 격리 원인 */
	static final String QUARANTINE_CAUSE_HEADER = "couponIssueQuarantineCause";

	@Bean(name = CONTAINER_FACTORY)
	public ConcurrentKafkaListenerContainerFactory<Object, Object> couponIssuanceKafkaListenerContainerFactory(
		IntegrationEventKafkaListenerContainerFactoryBuilder factoryBuilder,
		@Qualifier(CouponIssuanceKafkaPublisherConfiguration.KAFKA_TEMPLATE)
		KafkaTemplate<String, String> kafkaTemplate) {
		ConcurrentKafkaListenerContainerFactory<Object, Object> factory = factoryBuilder.build(
			CouponIssueConfirmedV1.TOPIC);
		// 리스너가 정상으로 끝나야 묶음의 오프셋을 커밋
		factory.getContainerProperties().setAckMode(AckMode.BATCH);
		factory.setCommonErrorHandler(new CouponIssueBatchErrorHandler(createDeadLetterRecoverer(kafkaTemplate)));
		return factory;
	}

	@Bean(name = DLT_CONTAINER_FACTORY)
	public ConcurrentKafkaListenerContainerFactory<Object, Object> couponIssuanceDltKafkaListenerContainerFactory(
		IntegrationEventKafkaListenerContainerFactoryBuilder factoryBuilder) {
		return factoryBuilder.build(CouponIssueConfirmedV1.TOPIC);
	}

	private DeadLetterPublishingRecoverer createDeadLetterRecoverer(KafkaTemplate<String, String> kafkaTemplate) {
		DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
			(record, failure) -> new TopicPartition(
				IntegrationEventDestination.toDltTopic(record.topic()), record.partition()));
		// 기본 헤더는 예외 메시지와 스택을 싣고 원본 좌표의 이름도 다른 DLT와 달라 모두 뺌
		recoverer.excludeHeader(HeadersToAdd.values());
		recoverer.setHeadersFunction(CouponIssuanceKafkaConsumerConfiguration::createDeadLetterHeaders);
		return recoverer;
	}

	private static Headers createDeadLetterHeaders(ConsumerRecord<?, ?> record, Exception failure) {
		Headers headers = new RecordHeaders();
		headers.add(KafkaHeaders.ORIGINAL_TOPIC, record.topic().getBytes(StandardCharsets.UTF_8));
		headers.add(KafkaHeaders.ORIGINAL_PARTITION,
			ByteBuffer.allocate(Integer.BYTES).putInt(record.partition()).array());
		headers.add(KafkaHeaders.ORIGINAL_OFFSET, ByteBuffer.allocate(Long.BYTES).putLong(record.offset()).array());
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof UnsavableCouponIssueException unsavable) {
				headers.add(QUARANTINE_CAUSE_HEADER,
					unsavable.getQuarantineCause().name().getBytes(StandardCharsets.UTF_8));
			}
		}
		return headers;
	}
}
