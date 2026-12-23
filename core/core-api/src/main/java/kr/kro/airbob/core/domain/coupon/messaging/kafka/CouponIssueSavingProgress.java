package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import lombok.extern.slf4j.Slf4j;

/**
 * 발행된 발급을 저장 소비자가 어디까지 처리했는지 확인
 * 소비자는 저장하거나 격리한 뒤에만 오프셋을 커밋
 */
@Slf4j
@Component
public class CouponIssueSavingProgress {

	private static final Duration TIMEOUT = Duration.ofSeconds(3);
	private static final Duration POLL_INTERVAL = Duration.ofMillis(100);

	private final ConsumerFactory<?, ?> consumerFactory;
	private final String savingGroup;

	public CouponIssueSavingProgress(
		ConsumerFactory<?, ?> consumerFactory,
		@Value(CouponIssueListener.SAVING_GROUP)
		String savingGroup) {
		this.consumerFactory = consumerFactory;
		this.savingGroup = savingGroup;
	}

	/**
	 * 부른 시점까지 발행된 발급이 모두 처리되기를 3초까지 기다림
	 * 다른 캠페인이 계속 발행하면 소비 지연은 0이 되지 않으므로 부른 시점의 끝 위치까지만 확인
	 * @return 모두 처리됐는지, 확인하지 못해도 false
	 */
	public boolean awaitSaved() {
		long deadline = System.nanoTime() + TIMEOUT.toNanos();
		// 구독하지 않으므로 저장 소비자의 그룹에 끼어들지 않고 커밋 위치만 읽음
		try (Consumer<?, ?> consumer = consumerFactory.createConsumer(savingGroup, null)) {
			Set<TopicPartition> partitions = readPartitions(consumer, deadline);
			if (partitions.isEmpty()) {
				return false;
			}
			Map<TopicPartition, Long> ends = consumer.endOffsets(partitions, remaining(deadline));
			Map<TopicPartition, Long> beginnings = consumer.beginningOffsets(partitions, remaining(deadline));
			while (!isSaved(consumer.committed(partitions, remaining(deadline)), beginnings, ends)) {
				if (remaining(deadline).compareTo(POLL_INTERVAL) <= 0) {
					return false;
				}
				Thread.sleep(POLL_INTERVAL);
			}
			return true;
		} catch (KafkaException failure) {
			log.warn("Coupon issue saving progress is unknown. failure={}", failure.getClass().getName());
			return false;
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private static Set<TopicPartition> readPartitions(Consumer<?, ?> consumer, long deadline) {
		return consumer.partitionsFor(CouponIssueConfirmedV1.TOPIC, remaining(deadline)).stream()
			.map(partition -> new TopicPartition(partition.topic(), partition.partition()))
			.collect(Collectors.toSet());
	}

	// 커밋한 적이 없거나 커밋 위치의 메시지가 지워졌으면 남아 있는 첫 메시지부터 읽음
	private static boolean isSaved(Map<TopicPartition, OffsetAndMetadata> committed,
		Map<TopicPartition, Long> beginnings, Map<TopicPartition, Long> ends) {
		return ends.entrySet().stream().allMatch(end -> {
			OffsetAndMetadata offset = committed.get(end.getKey());
			long nextOffset = Math.max(offset == null ? 0 : offset.offset(), beginnings.get(end.getKey()));
			return nextOffset >= end.getValue();
		});
	}

	private static Duration remaining(long deadline) {
		return Duration.ofNanos(Math.max(deadline - System.nanoTime(), 0));
	}
}
