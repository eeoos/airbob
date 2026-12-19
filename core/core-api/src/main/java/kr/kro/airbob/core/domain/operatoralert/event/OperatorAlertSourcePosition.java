package kr.kro.airbob.core.domain.operatoralert.event;

import java.util.Objects;

import kr.kro.airbob.core.support.messaging.event.EventDescriptor;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventDestination;

public record OperatorAlertSourcePosition(
	String topic,
	Integer partition,
	Long offset) {

	public OperatorAlertSourcePosition {
		boolean empty = topic == null && partition == null && offset == null;
		boolean complete = topic != null && partition != null && offset != null;
		if (!empty && !complete) {
			throw new IllegalArgumentException("source position must be complete or empty");
		}
		if (complete && (!IntegrationEventDestination.isOperatorAlertDltSource(topic)
			|| partition < 0
			|| offset < 0)) {
			throw new IllegalArgumentException("source position is invalid");
		}
	}

	/**
	 * 신뢰 목적지의 원본 좌표나, 원본을 알 수 없을 때의 그 DLT 좌표
	 * 다른 토픽은 거절
	 */
	public static OperatorAlertSourcePosition from(
		EventDescriptor trustedSource,
		String topic,
		int partition,
		long offset) {
		Objects.requireNonNull(trustedSource, "trustedSource must not be null");
		String trustedTopic = trustedSource.destination();
		if (!trustedTopic.equals(topic)
			&& !IntegrationEventDestination.toDltTopic(trustedTopic).equals(topic)) {
			throw new IllegalArgumentException(
				"source topic does not match trusted descriptor");
		}
		return new OperatorAlertSourcePosition(topic, partition, offset);
	}

	public static OperatorAlertSourcePosition none() {
		return new OperatorAlertSourcePosition(null, null, null);
	}

	public boolean present() {
		return topic != null;
	}
}
