package kr.kro.airbob.core.domain.coupon;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssuePublisher;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.support.error.CoreException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 확정됐지만 아직 저장되지 않은 발급과 격리를 푼 발급의 다시 발행
 * 앱이 여러 대여도 잠그지 않으며, 중복은 소비자가 건너뜀
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponIssueRepublishService {

	private static final int PAGE_SIZE = 1_000;
	private static final Duration RETRYING_PUBLISH_INTERVAL = Duration.ofMinutes(5);

	private final CouponIssuanceStore store;
	private final CouponIssuePublisher publisher;
	private final CouponIssueQuarantineProcessor quarantineProcessor;
	private final Clock clock;

	/**
	 * 발행 시각이 지난 발급을 모두 발행하고, 브로커가 받은 것만 다음 발행을 미룸
	 * 하나라도 실패하면 멈추고 남은 발급은 다음 실행에서 다시 시도
	 */
	public void republishDue() {
		republish(() -> store.readPublishDue(PAGE_SIZE), store::postponePublish);
	}

	/**
	 * 격리를 풀고 바로 한 번 발행, 발행하지 못해도 격리는 풀린 상태이고 다음 republishRetrying이 다시 발행
	 * @throws CoreException 없는 식별자면 COUPON_ISSUE_QUARANTINE_NOT_FOUND, 지금 격리된 발급이 아니면 COUPON_ISSUE_NOT_QUARANTINED
	 */
	public void retry(Long quarantineId) {
		quarantineProcessor.startRetrying(quarantineId, clock.instant());
		try {
			republishRetrying();
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException | DataAccessException
			| TransactionException failure) {
			log.warn("A coupon issue released from quarantine was not published yet. quarantineId={}, failure={}",
				quarantineId, failure.getClass().getName());
		}
	}

	/** 격리를 풀었지만 아직 저장되지 않은 발급의 발행, 발행 간격과 실패 처리는 republishDue와 같음 */
	public void republishRetrying() {
		Instant startedAt = clock.instant();
		republish(() -> quarantineProcessor.preparePublish(startedAt, PAGE_SIZE),
			acknowledged -> quarantineProcessor.postponePublish(acknowledged, startedAt,
				clock.instant().plus(RETRYING_PUBLISH_INTERVAL)));
	}

	private void republish(Supplier<List<CouponIssueId>> readDue, Consumer<List<CouponIssueId>> postpone) {
		List<CouponIssueId> due;
		do {
			due = readDue.get();
			List<CouponIssueId> acknowledged = publish(due);
			if (!acknowledged.isEmpty()) {
				postpone.accept(acknowledged);
			}
			if (acknowledged.size() < due.size()) {
				log.warn("Some coupon issues were not republished. due={}, acknowledged={}",
					due.size(), acknowledged.size());
				return;
			}
		} while (due.size() == PAGE_SIZE);
	}

	private List<CouponIssueId> publish(List<CouponIssueId> issueIds) {
		Map<CouponIssueId, CompletableFuture<Void>> publications = new LinkedHashMap<>();
		for (CouponIssueId issueId : issueIds) {
			CompletableFuture<Void> publication = publisher.publish(issueId);
			if (publication.isCompletedExceptionally()) {
				// 브로커에 붙지 못하면 건마다 0.5초씩 묶이므로 나머지는 시도하지 않음
				break;
			}
			publications.put(issueId, publication);
		}
		CompletableFuture.allOf(publications.values().toArray(CompletableFuture[]::new))
			.exceptionally(failure -> null)
			.join();
		return publications.entrySet().stream()
			.filter(publication -> !publication.getValue().isCompletedExceptionally())
			.map(Map.Entry::getKey)
			.toList();
	}
}
