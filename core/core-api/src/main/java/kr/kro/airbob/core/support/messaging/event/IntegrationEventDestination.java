package kr.kro.airbob.core.support.messaging.event;

public enum IntegrationEventDestination {

	PAYMENT_OPERATION(Topic.PAYMENT_OPERATION, true),
	ACCOMMODATION_INDEX(Topic.ACCOMMODATION_INDEX, true),
	ACCOMMODATION_CACHE(Topic.ACCOMMODATION_CACHE, true),
	OPERATOR_ALERT(Topic.OPERATOR_ALERT, false),
	COUPON_ISSUANCE(Topic.COUPON_ISSUANCE, true);

	private final String topic;
	private final boolean operatorAlertDltSource;

	IntegrationEventDestination(String topic, boolean operatorAlertDltSource) {
		this.topic = topic;
		this.operatorAlertDltSource = operatorAlertDltSource;
	}

	public String topic() {
		return topic;
	}

	public static String toDltTopic(String topic) {
		return topic + Topic.DLT_SUFFIX;
	}

	/**
	 * 운영자 알림의 출처로 적을 수 있는 토픽 여부
	 * DLT에서 알림을 남기는 목적지의 원본 토픽과, 원본 좌표를 알 수 없을 때 쓰는 그 DLT 토픽
	 */
	public static boolean isOperatorAlertDltSource(String topic) {
		for (IntegrationEventDestination destination : values()) {
			if (destination.topic.equals(topic) || toDltTopic(destination.topic).equals(topic)) {
				return destination.operatorAlertDltSource;
			}
		}
		return false;
	}

	public static final class Topic {

		public static final String PAYMENT_OPERATION = "PAYMENT_OPERATION.events";
		public static final String ACCOMMODATION_INDEX = "ACCOMMODATION_INDEX.events";
		public static final String ACCOMMODATION_CACHE = "ACCOMMODATION_CACHE.events";
		public static final String OPERATOR_ALERT = "OPERATOR_ALERT.events";
		public static final String COUPON_ISSUANCE = "COUPON_ISSUANCE.events";
		public static final String DLT_SUFFIX = ".DLT";

		private Topic() {}
	}
}
