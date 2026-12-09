package kr.kro.airbob.core.support.messaging.event;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
public class IntegrationEventCodec {

	private final ObjectMapper objectMapper;

	public IntegrationEventCodec(JsonMapper jsonMapper) {
		this.objectMapper = jsonMapper.rebuild()
			.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
			.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
			.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			.enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
			// MVC 요청 호환용 단일 값 목록 허용(application.yaml)은 엄격한 이벤트 계약에 물려받지 않음
			.disable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
			.build();
	}

	public String encode(EventEnvelope<? extends IntegrationEvent> envelope) {
		try {
			return objectMapper.writeValueAsString(envelope);
		} catch (Exception exception) {
			throw new IntegrationEventEncodingException();
		}
	}

	public <T extends IntegrationEvent> EventEnvelope<T> decode(
		String rawMessage,
		EventDescriptor expectedDescriptor,
		Class<T> payloadType) {
		try {
			Objects.requireNonNull(expectedDescriptor);
			Objects.requireNonNull(payloadType);
			RawEventEnvelope rawEnvelope = objectMapper.readerFor(RawEventEnvelope.class)
				.readValue(rawMessage);
			validateEnvelope(rawEnvelope, expectedDescriptor);

			UUID eventId = UUID.fromString(rawEnvelope.eventId());
			Instant occurredAt = parseCanonicalInstant(rawEnvelope.occurredAt());
			T payload = objectMapper.readerFor(payloadType)
				.readValue(rawEnvelope.payload());
			validatePayload(payload, expectedDescriptor);

			return new EventEnvelope<>(
				eventId,
				rawEnvelope.eventType(),
				rawEnvelope.eventVersion(),
				occurredAt,
				payload);
		} catch (Exception exception) {
			throw new InvalidIntegrationEventException();
		}
	}

	private void validateEnvelope(RawEventEnvelope envelope, EventDescriptor expectedDescriptor) {
		Objects.requireNonNull(envelope);
		if (!expectedDescriptor.eventType().equals(envelope.eventType())
			|| !expectedDescriptor.eventVersion().equals(envelope.eventVersion())
			|| envelope.eventId() == null
			|| envelope.occurredAt() == null
			|| envelope.payload() == null
			|| !envelope.payload().isObject()) {
			throw new IllegalArgumentException("unexpected integration event contract");
		}
	}

	private Instant parseCanonicalInstant(String value) {
		if (!value.endsWith("Z")) {
			throw new IllegalArgumentException("occurredAt must use UTC Z notation");
		}
		return Instant.parse(value);
	}

	private void validatePayload(IntegrationEvent payload, EventDescriptor expectedDescriptor) {
		Objects.requireNonNull(payload);
		if (!expectedDescriptor.equals(payload.descriptor())) {
			throw new IllegalArgumentException("payload descriptor does not match envelope");
		}
		requireText(payload.aggregateId());
		requireText(payload.partitionKey());
	}

	private void requireText(String value) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("event routing key must not be blank");
		}
	}

	private record RawEventEnvelope(
		String eventId,
		String eventType,
		String eventVersion,
		String occurredAt,
		JsonNode payload) {
	}
}
