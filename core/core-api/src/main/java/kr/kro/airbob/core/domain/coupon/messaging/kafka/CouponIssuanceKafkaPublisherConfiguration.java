package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.util.HashMap;
import java.util.Map;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

/**
 * 쿠폰 발급 전용 producer
 * 발급 요청 스레드가 ack를 기다리므로 제한 시간이 짧고, 공유 producer의 값을 줄이면 다른 흐름이 바뀌어 따로 둠
 */
@Configuration(proxyBeanMethods = false)
public class CouponIssuanceKafkaPublisherConfiguration {

	public static final String PRODUCER_FACTORY = "couponIssuanceProducerFactory";
	public static final String KAFKA_TEMPLATE = "couponIssuanceKafkaTemplate";

	/** 한 레코드가 재시도까지 합쳐 성공이나 실패로 끝나는 시간 */
	private static final int DELIVERY_TIMEOUT_MS = 10_000;
	private static final int REQUEST_TIMEOUT_MS = 5_000;
	/**
	 * 토픽 정보가 없을 때 호출 스레드가 묶이는 시간
	 * 앱이 뜬 뒤 한 번도 붙지 못했거나, 연결된 브로커가 모두 사라져 클라이언트가 토픽 정보를 버린 때
	 */
	private static final int MAX_BLOCK_MS = 500;

	@Bean(name = PRODUCER_FACTORY)
	public ProducerFactory<String, String> couponIssuanceProducerFactory(KafkaProperties kafkaProperties) {
		Map<String, Object> properties = new HashMap<>(kafkaProperties.buildProducerProperties());
		properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		properties.put(ProducerConfig.ACKS_CONFIG, "all");
		properties.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, DELIVERY_TIMEOUT_MS);
		properties.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, REQUEST_TIMEOUT_MS);
		properties.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, MAX_BLOCK_MS);
		return new DefaultKafkaProducerFactory<>(properties);
	}

	@Bean(name = KAFKA_TEMPLATE)
	public KafkaTemplate<String, String> couponIssuanceKafkaTemplate(
		@Qualifier(PRODUCER_FACTORY)
		ProducerFactory<String, String> producerFactory) {
		return new KafkaTemplate<>(producerFactory);
	}
}
