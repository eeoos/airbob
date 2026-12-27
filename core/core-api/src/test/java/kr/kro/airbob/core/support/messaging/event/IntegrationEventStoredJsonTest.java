package kr.kro.airbob.core.support.messaging.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;

import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCacheInvalidationReason;
import kr.kro.airbob.core.domain.accommodation.cache.messaging.event.AccommodationDetailCacheInvalidationRequestedV1;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertKind;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertRequestedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSummaryCode;
import kr.kro.airbob.core.domain.payment.messaging.event.PaymentOperationExecutionRequestedV1;
import kr.kro.airbob.core.domain.search.messaging.event.AccommodationSearchRefreshRequestedV1;
import tools.jackson.databind.json.JsonMapper;

@Tag("context")
@JsonTest
@DisplayName("저장된 통합 이벤트 JSON 호환 테스트")
class IntegrationEventStoredJsonTest {

	// 배포 전에 outbox와 Kafka에 쓴 이벤트를 배포 뒤 코드가 읽어야 하므로 운영 매퍼가 쓰던 JSON 모양 고정
	// 2026-12-09 Jackson 2 운영 매퍼로 만든 값
	private static final UUID EVENT_ID = UUID.fromString("710470d6-8bb8-4fd4-8249-5f2f52a1afcc");
	private static final Instant OCCURRED_AT = Instant.parse("2026-08-17T08:00:00.123456Z");
	private static final String ENVELOPE_PREFIX = "{\"event_id\":\"710470d6-8bb8-4fd4-8249-5f2f52a1afcc\",\"event_type\":\"";
	private static final String ENVELOPE_MIDDLE = "\",\"event_version\":\"1\",\"occurred_at\":\"2026-08-17T08:00:00.123456Z\","
		+ "\"payload\":";

	@Autowired
	private JsonMapper objectMapper;

	@ParameterizedTest(name = "{0}")
	@MethodSource("storedEvents")
	@DisplayName("운영 매퍼로 저장된 이벤트 JSON을 읽고 같은 모양으로 쓴다")
	void readsAndWritesStoredEventJson(
		String eventType,
		String payloadJson,
		EventDescriptor descriptor,
		Class<? extends IntegrationEvent> payloadType,
		IntegrationEvent expected) {
		IntegrationEventCodec codec = new IntegrationEventCodec(objectMapper);
		String storedJson = ENVELOPE_PREFIX + eventType + ENVELOPE_MIDDLE + payloadJson + "}";

		EventEnvelope<? extends IntegrationEvent> decoded = codec.decode(storedJson, descriptor, payloadType);

		assertThat(decoded.eventId()).isEqualTo(EVENT_ID);
		assertThat(decoded.occurredAt()).isEqualTo(OCCURRED_AT);
		assertThat(decoded.payload()).isEqualTo(expected);
		assertThat(codec.encode(EventEnvelope.of(EVENT_ID, OCCURRED_AT, expected))).isEqualTo(storedJson);
	}

	static Stream<Arguments> storedEvents() {
		UUID operationUid = UUID.fromString("7e19fa7d-a8dc-4096-8c75-e84f43e5b639");
		return Stream.of(
			Arguments.of(
				"ACCOMMODATION_SEARCH_REFRESH_REQUESTED",
				"{\"accommodation_uid\":\"0e7a5c0b-3f6d-4c1e-9a2b-5d8f7e6c4b3a\"}",
				AccommodationSearchRefreshRequestedV1.DESCRIPTOR,
				AccommodationSearchRefreshRequestedV1.class,
				new AccommodationSearchRefreshRequestedV1(UUID.fromString("0e7a5c0b-3f6d-4c1e-9a2b-5d8f7e6c4b3a"))),
			Arguments.of(
				"ACCOMMODATION_DETAIL_CACHE_INVALIDATION_REQUESTED",
				"{\"accommodation_id\":42,\"reason\":\"IMAGE\"}",
				AccommodationDetailCacheInvalidationRequestedV1.DESCRIPTOR,
				AccommodationDetailCacheInvalidationRequestedV1.class,
				new AccommodationDetailCacheInvalidationRequestedV1(42L,
					AccommodationDetailCacheInvalidationReason.IMAGE)),
			Arguments.of(
				"PAYMENT_OPERATION_EXECUTION_REQUESTED",
				"{\"operation_uid\":\"7e19fa7d-a8dc-4096-8c75-e84f43e5b639\","
					+ "\"reservation_uid\":\"ac3921de-5f64-4d73-829d-a49c32321950\",\"dispatch_generation\":3}",
				PaymentOperationExecutionRequestedV1.DESCRIPTOR,
				PaymentOperationExecutionRequestedV1.class,
				new PaymentOperationExecutionRequestedV1(
					operationUid, UUID.fromString("ac3921de-5f64-4d73-829d-a49c32321950"), 3L)),
			Arguments.of(
				"OPERATOR_ALERT_REQUESTED",
				"{\"alert_uid\":\"5b0c8f2e-9d4a-4b7e-8c1f-2a3d4e5f6a7b\",\"kind\":\"PAYMENT_MANUAL_REVIEW\","
					+ "\"subject_uid\":\"7e19fa7d-a8dc-4096-8c75-e84f43e5b639\","
					+ "\"source_topic\":\"PAYMENT_OPERATION.events\",\"source_partition\":2,\"source_offset\":15,"
					+ "\"summary_code\":\"PROVIDER_RESULT_UNKNOWN\"}",
				OperatorAlertRequestedV1.DESCRIPTOR,
				OperatorAlertRequestedV1.class,
				new OperatorAlertRequestedV1(
					UUID.fromString("5b0c8f2e-9d4a-4b7e-8c1f-2a3d4e5f6a7b"),
					OperatorAlertKind.PAYMENT_MANUAL_REVIEW,
					operationUid,
					"PAYMENT_OPERATION.events",
					2,
					15L,
					OperatorAlertSummaryCode.PROVIDER_RESULT_UNKNOWN,
					null,
					null)),
			// 2026-12-26에 이벤트 ID와 날짜를 더한 알림, 다른 알림에는 두 칸이 없음
			Arguments.of(
				"OPERATOR_ALERT_REQUESTED",
				"{\"alert_uid\":\"5b0c8f2e-9d4a-4b7e-8c1f-2a3d4e5f6a7b\",\"kind\":\"DAILY_COUPON_NOT_PREPARED\","
					+ "\"subject_uid\":\"7e19fa7d-a8dc-4096-8c75-e84f43e5b639\","
					+ "\"source_topic\":null,\"source_partition\":null,\"source_offset\":null,"
					+ "\"summary_code\":\"DAILY_COUPON_NOT_PREPARED\",\"promotion_id\":7,\"event_date\":\"2026-12-28\"}",
				OperatorAlertRequestedV1.DESCRIPTOR,
				OperatorAlertRequestedV1.class,
				new OperatorAlertRequestedV1(
					UUID.fromString("5b0c8f2e-9d4a-4b7e-8c1f-2a3d4e5f6a7b"),
					OperatorAlertKind.DAILY_COUPON_NOT_PREPARED,
					operationUid,
					null,
					null,
					null,
					OperatorAlertSummaryCode.DAILY_COUPON_NOT_PREPARED,
					7L,
					LocalDate.of(2026, 12, 28))),
			// 2026-12-23에 더한 메시지, 토픽에 남은 메시지를 다음 배포가 읽음
			Arguments.of(
				"COUPON_ISSUE_CONFIRMED",
				"{\"coupon_id\":7,\"member_id\":42,\"issue_number\":3,\"issued_at\":\"2026-12-23T01:00:00.123456Z\"}",
				CouponIssueConfirmedV1.DESCRIPTOR,
				CouponIssueConfirmedV1.class,
				new CouponIssueConfirmedV1(7L, 42L, 3, Instant.parse("2026-12-23T01:00:00.123456Z"))));
	}
}
