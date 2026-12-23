package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.listener.RetryListener;
import org.springframework.util.backoff.ExponentialBackOff;

import lombok.extern.slf4j.Slf4j;

/**
 * 발급 묶음의 실패 처리
 * 저장할 수 없는 발급은 그 레코드만 DLT로 보내고, 그 밖의 실패는 묶음 전체를 1초, 2초, 4초, 이후 5초 간격으로 끝없이 재시도
 */
@Slf4j
class CouponIssueBatchErrorHandler extends DefaultErrorHandler {

	private static final long INITIAL_INTERVAL_MS = 1_000;
	private static final long MAX_INTERVAL_MS = 5_000;

	CouponIssueBatchErrorHandler(ConsumerRecordRecoverer deadLetterRecoverer) {
		super(deadLetterRecoverer, createEndlessBackOff());
		// 기본 목록의 예외(ClassCastException 등)는 재시도 없이 묶음 전체를 DLT로 보내므로 목록을 비움
		setClassifications(Map.of(UnsavableCouponIssueException.class, false), true);
		setRetryListeners(new RetryLogger());
	}

	/**
	 * 재시도 중에 저장할 수 없는 발급이 드러나면 재시도를 끝내고 그 레코드만 DLT로 보냄
	 * 기본 동작은 재시도 고리 안의 실패를 모두 일시 장애로 보아, DB가 살아난 뒤에도 그 묶음만 끝없이 재시도
	 */
	@Override
	public void handleBatch(Exception thrownException, ConsumerRecords<?, ?> data, Consumer<?, ?> consumer,
		MessageListenerContainer container, Runnable invokeListener) {
		AtomicReference<RuntimeException> unsavable = new AtomicReference<>();
		super.handleBatch(thrownException, data, consumer, container, () -> {
			try {
				invokeListener.run();
			} catch (RuntimeException failure) {
				if (!isRecordFailure(failure)) {
					throw failure;
				}
				unsavable.set(failure);
			}
		});
		if (unsavable.get() != null) {
			super.handleBatch(unsavable.get(), data, consumer, container, invokeListener);
		}
	}

	private static boolean isRecordFailure(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof BatchListenerFailedException) {
				return true;
			}
		}
		return false;
	}

	private static ExponentialBackOff createEndlessBackOff() {
		ExponentialBackOff backOff = new ExponentialBackOff(INITIAL_INTERVAL_MS, 2);
		backOff.setMaxInterval(MAX_INTERVAL_MS);
		return backOff;
	}

	/** 기본 처리기는 재시도를 debug로만 남겨, 저장이 멈춘 동안 로그가 비어 보임 */
	private static final class RetryLogger implements RetryListener {

		@Override
		public void failedDelivery(ConsumerRecord<?, ?> record, Exception failure, int deliveryAttempt) {
			// 저장할 수 없는 레코드, 격리 기록과 알림이 남음
		}

		@Override
		public void failedDelivery(ConsumerRecords<?, ?> records, Exception failure, int deliveryAttempt) {
			if (isRecordFailure(failure)) {
				return;
			}
			log.warn("Coupon issue batch was not saved. records={}, attempt={}, failure={}", records.count(),
				deliveryAttempt, rootCause(failure).getClass().getName());
		}

		private static Throwable rootCause(Throwable failure) {
			Throwable root = failure;
			while (root.getCause() != null) {
				root = root.getCause();
			}
			return root;
		}
	}
}
