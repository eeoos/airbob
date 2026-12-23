package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineService;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class CouponIssueQuarantineRecovererTest {

	private static final CouponIssueId ISSUE_ID = new CouponIssueId(7, 42, 3, Instant.parse("2026-12-23T01:00:00Z"));

	@Mock
	private ConsumerRecordRecoverer deadLetterRecoverer;
	@Mock
	private CouponIssueQuarantineService quarantineService;
	private ConsumerRecord<String, String> record;
	private BatchListenerFailedException failure;
	private CouponIssueQuarantineRecoverer recoverer;

	@BeforeEach
	void setUp() {
		record = new ConsumerRecord<>(CouponIssueConfirmedV1.TOPIC, 2, 15, "42", "broken");
		record.headers().add(CouponIssueConfirmedV1.ISSUE_ID_HEADER,
			ISSUE_ID.toValue().getBytes(StandardCharsets.UTF_8));
		failure = new BatchListenerFailedException("Coupon issue cannot be saved",
			new UnsavableCouponIssueException(CouponIssueQuarantineCause.UNREADABLE_MESSAGE), record);
		recoverer = new CouponIssueQuarantineRecoverer(deadLetterRecoverer,
			new CouponIssueMessageReader(new IntegrationEventCodec(JsonMapper.builder().build())), quarantineService);
	}

	@Test
	@DisplayName("원본을 DLT에 남긴 뒤 헤더에서 읽은 발급을 원인, 원본 위치와 함께 격리한다")
	void quarantinesAfterKeepingOriginal() {
		recoverer.accept(record, failure);

		InOrder order = inOrder(deadLetterRecoverer, quarantineService);
		then(deadLetterRecoverer).should(order).accept(record, failure);
		then(quarantineService).should(order).quarantine(ISSUE_ID, CouponIssueQuarantineCause.UNREADABLE_MESSAGE,
			new OperatorAlertSourcePosition(CouponIssueConfirmedV1.TOPIC, 2, 15L));
	}

	@Test
	@DisplayName("원본을 DLT에 남기지 못하면 격리하지 않고 실패로 알려 같은 레코드를 다시 받는다")
	void doesNotQuarantineWithoutOriginal() {
		willThrow(new KafkaException("DLT is not available")).given(deadLetterRecoverer).accept(any(), any());

		assertThatThrownBy(() -> recoverer.accept(record, failure)).isInstanceOf(KafkaException.class);

		then(quarantineService).shouldHaveNoInteractions();
	}
}
