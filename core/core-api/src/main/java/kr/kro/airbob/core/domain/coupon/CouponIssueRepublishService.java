package kr.kro.airbob.core.domain.coupon;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssuePublisher;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 확정됐지만 아직 저장되지 않은 발급의 다시 발행
 * 앱이 여러 대여도 잠그지 않으며, 중복은 소비자가 건너뜀
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponIssueRepublishService {

	private static final int PAGE_SIZE = 1_000;

	private final CouponIssuanceStore store;
	private final CouponIssuePublisher publisher;

	/**
	 * 발행 시각이 지난 발급을 모두 발행하고, 브로커가 받은 것만 다음 발행을 미룸
	 * 하나라도 실패하면 멈추고 남은 발급은 다음 실행에서 다시 시도
	 */
	public void republishDue() {
		List<CouponIssueId> due;
		do {
			due = store.readPublishDue(PAGE_SIZE);
			List<CouponIssueId> acknowledged = publish(due);
			if (!acknowledged.isEmpty()) {
				store.postponePublish(acknowledged);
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
