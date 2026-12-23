package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.util.Optional;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.event.InvalidIntegrationEventException;
import kr.kro.airbob.core.support.messaging.kafka.KafkaRetryHeaders;
import lombok.RequiredArgsConstructor;

/**
 * 확정된 발급 레코드의 해석
 */
@Component
@RequiredArgsConstructor
class CouponIssueMessageReader {

	private final IntegrationEventCodec codec;

	/** 본문의 발급, 해석할 수 없으면 빈 값 */
	Optional<CouponIssueId> findIssueIdInMessage(ConsumerRecord<?, ?> record) {
		try {
			return Optional.of(codec.decode((String)record.value(), CouponIssueConfirmedV1.DESCRIPTOR,
				CouponIssueConfirmedV1.class).payload().toIssueId());
		} catch (InvalidIntegrationEventException unreadable) {
			return Optional.empty();
		}
	}

	/** 어느 발급인지, 본문을 해석할 수 없으면 헤더에서 읽고 헤더도 읽을 수 없으면 빈 값 */
	Optional<CouponIssueId> findIssueId(ConsumerRecord<?, ?> record) {
		return findIssueIdInMessage(record).or(() -> readIssueIdHeader(record));
	}

	private Optional<CouponIssueId> readIssueIdHeader(ConsumerRecord<?, ?> record) {
		try {
			return KafkaRetryHeaders.readStringHeader(record.headers(), CouponIssueConfirmedV1.ISSUE_ID_HEADER)
				.map(CouponIssueId::from);
		} catch (IllegalArgumentException unreadable) {
			return Optional.empty();
		}
	}
}
