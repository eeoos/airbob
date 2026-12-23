package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerUtils;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.util.backoff.FixedBackOff;

import lombok.extern.slf4j.Slf4j;

/**
 * 발급 묶음의 실패 처리
 * 저장할 수 없는 발급은 그 레코드만 격리하고, 그 밖의 실패는 1초, 2초, 4초, 이후 5초를 쉰 뒤 묶음의 처음부터 다시 읽음
 */
@Slf4j
class CouponIssueBatchErrorHandler extends DefaultErrorHandler {

	private static final long INITIAL_INTERVAL_MS = 1_000;
	private static final long MAX_INTERVAL_MS = 5_000;

	/** 소비자 스레드마다 이어지는 재시도 간격 */
	private final ThreadLocal<BackOffExecution> retryIntervals = ThreadLocal.withInitial(
		() -> createEndlessBackOff().start());

	CouponIssueBatchErrorHandler(ConsumerRecordRecoverer quarantineRecoverer) {
		// 리스너가 지정한 레코드는 다시 해도 저장할 수 없으므로 재시도 없이 격리
		super(quarantineRecoverer, new FixedBackOff(0, 0));
	}

	/**
	 * 프레임워크의 묶음 재시도는 메모리에 든 묶음으로 리스너만 다시 불러, 쉬는 동안 poll이 실패하면 묶음을 건너뛰고
	 * 다른 소비자에게 넘어간 파티션도 계속 처리하므로 쓰지 않음
	 * 읽던 위치를 되돌리면 다음 poll이 지금 맡은 파티션의 저장되지 않은 발급만 다시 줌
	 * @throws RuntimeException 다시 읽을 레코드가 남아 있어 묶음 전체의 오프셋을 커밋하지 않아야 할 때
	 */
	@Override
	public void handleBatch(Exception thrownException, ConsumerRecords<?, ?> data, Consumer<?, ?> consumer,
		MessageListenerContainer container, Runnable invokeListener) {
		if (isRecordFailure(thrownException)) {
			quarantineRecord(thrownException, data, consumer, container, invokeListener);
			return;
		}
		data.partitions().forEach(partition -> consumer.seek(
			partition, data.records(partition).getFirst().offset()));
		waitBeforeRetry(thrownException, data, container);
		throw new KafkaException("Coupon issue batch will be read again", KafkaException.Level.DEBUG, thrownException);
	}

	/** 실패하던 소비자가 다시 성공했을 때 호출됨 */
	@Override
	public void clearThreadState() {
		super.clearThreadState();
		retryIntervals.remove();
	}

	static BackOff createEndlessBackOff() {
		ExponentialBackOff backOff = new ExponentialBackOff(INITIAL_INTERVAL_MS, 2);
		backOff.setMaxInterval(MAX_INTERVAL_MS);
		return backOff;
	}

	/** 앞의 발급까지 커밋하고 그 레코드만 격리, 격리하지 못하면 쉰 뒤 그 레코드부터 다시 읽음 */
	private void quarantineRecord(Exception thrownException, ConsumerRecords<?, ?> data, Consumer<?, ?> consumer,
		MessageListenerContainer container, Runnable invokeListener) {
		try {
			super.handleBatch(thrownException, data, consumer, container, invokeListener);
		} catch (KafkaException quarantined) {
			// 격리를 마친 뒤 나머지 레코드를 다시 읽으려고 프레임워크가 던짐
			retryIntervals.remove();
			throw quarantined;
		} catch (RuntimeException notQuarantined) {
			waitBeforeRetry(notQuarantined, data, container);
			throw notQuarantined;
		}
		retryIntervals.remove();
	}

	private void waitBeforeRetry(Exception failure, ConsumerRecords<?, ?> data, MessageListenerContainer container) {
		long intervalMs = retryIntervals.get().nextBackOff();
		// 저장이 멈춘 동안 로그가 비어 보이지 않게 함
		log.warn("Coupon issue batch was not processed. records={}, retryInMs={}, failure={}", data.count(),
			intervalMs, findRootCause(failure).getClass().getName());
		try {
			ListenerUtils.stoppableSleep(container, intervalMs);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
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

	private static Throwable findRootCause(Throwable failure) {
		Throwable root = failure;
		while (root.getCause() != null) {
			root = root.getCause();
		}
		return root;
	}
}
