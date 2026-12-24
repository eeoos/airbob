package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.MicrometerConsumerListener;
import org.springframework.kafka.listener.ContainerProperties.AckMode;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd;
import org.springframework.kafka.support.KafkaHeaders;

import io.micrometer.core.instrument.MeterRegistry;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineService;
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
	/** DLT 레코드에 싣는 격리 원인 */
	static final String QUARANTINE_CAUSE_HEADER = "couponIssueQuarantineCause";
	/**
	 * 강제 종료된 앱의 소비자를 브로커가 그룹에서 빼기까지의 시간
	 * 기본값 45초면 다시 뜬 앱이 그동안 저장을 이어받지 못해, 저장이 30초 넘게 밀려 발급이 한 번 더 멈춤
	 */
	private static final int SESSION_TIMEOUT_MS = 10_000;

	@Bean(name = CONTAINER_FACTORY)
	public ConcurrentKafkaListenerContainerFactory<Object, Object> couponIssuanceKafkaListenerContainerFactory(
		IntegrationEventKafkaListenerContainerFactoryBuilder factoryBuilder,
		@Qualifier(CouponIssuanceKafkaPublisherConfiguration.KAFKA_TEMPLATE)
		KafkaTemplate<String, String> kafkaTemplate,
		CouponIssueMessageReader messageReader,
		CouponIssueQuarantineService quarantineService,
		MeterRegistry meterRegistry) {
		ConcurrentKafkaListenerContainerFactory<Object, Object> factory = factoryBuilder.build(
			CouponIssueConfirmedV1.TOPIC);
		factory.getConsumerFactory()
			.updateConfigs(Map.of(ConsumerConfig.SESSION_TIMEOUT_MS_CONFIG, SESSION_TIMEOUT_MS));
		// 밀린 메시지 수를 포함한 Kafka 소비자 지표
		factory.getConsumerFactory().addListener(new MicrometerConsumerListener<>(meterRegistry));
		// 리스너가 정상으로 끝나야 묶음의 오프셋을 커밋
		factory.getContainerProperties().setAckMode(AckMode.BATCH);
		factory.setCommonErrorHandler(new CouponIssueBatchErrorHandler(new CouponIssueQuarantineRecoverer(
			createDeadLetterRecoverer(kafkaTemplate), messageReader, quarantineService)));
		return factory;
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
		headers.add(QUARANTINE_CAUSE_HEADER,
			UnsavableCouponIssueException.findQuarantineCause(failure).name().getBytes(StandardCharsets.UTF_8));
		return headers;
	}
}
