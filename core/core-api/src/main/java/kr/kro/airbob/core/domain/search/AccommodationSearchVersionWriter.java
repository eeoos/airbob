package kr.kro.airbob.core.domain.search;

import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import kr.kro.airbob.core.domain.search.repository.AccommodationSearchVersionRepository;
import lombok.RequiredArgsConstructor;

/**
 * 숙소 검색 번호를 지금 트랜잭션의 커밋 직전에 올리는 구현 컴포넌트
 * 한 트랜잭션에서 여러 번 요청해도 숙소마다 한 번, 여러 숙소면 UID 순서로 올림
 * 요청이 그 트랜잭션에서 그 숙소의 첫 요청이면 true
 * 커밋 직전에 올려 번호 행 잠금이 마지막 잠금이 되므로, 숙소 행을 잠근 트랜잭션과 숙소 행을 기다리는 트랜잭션이 교착하지 않음
 * 되돌려진 트랜잭션은 번호를 올리지 않음
 */
@Component
@RequiredArgsConstructor
public class AccommodationSearchVersionWriter {

	private static final Object PENDING_UIDS = new Object();

	private final AccommodationSearchVersionRepository repository;

	public boolean increaseBeforeCommit(UUID accommodationUid) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Increasing a search version requires an active transaction");
		}
		return pendingUids().add(accommodationUid);
	}

	@SuppressWarnings("unchecked")
	private Set<UUID> pendingUids() {
		Set<UUID> pending = (Set<UUID>)TransactionSynchronizationManager.getResource(PENDING_UIDS);
		if (pending != null) {
			return pending;
		}
		Set<UUID> created = new TreeSet<>();
		TransactionSynchronizationManager.bindResource(PENDING_UIDS, created);
		TransactionSynchronizationManager.registerSynchronization(new PendingIncrease(created));
		return created;
	}

	/** 트랜잭션 하나의 올릴 숙소 UID, 새 트랜잭션이 끼어들면 그 동안 풀어 둠 */
	private final class PendingIncrease implements TransactionSynchronization {

		private final Set<UUID> accommodationUids;

		private PendingIncrease(Set<UUID> accommodationUids) {
			this.accommodationUids = accommodationUids;
		}

		@Override
		public void suspend() {
			TransactionSynchronizationManager.unbindResource(PENDING_UIDS);
		}

		@Override
		public void resume() {
			TransactionSynchronizationManager.bindResource(PENDING_UIDS, accommodationUids);
		}

		@Override
		public void beforeCommit(boolean readOnly) {
			accommodationUids.forEach(accommodationUid -> repository.increase(accommodationUid.toString()));
		}

		@Override
		public void afterCompletion(int status) {
			TransactionSynchronizationManager.unbindResourceIfPossible(PENDING_UIDS);
		}
	}
}
