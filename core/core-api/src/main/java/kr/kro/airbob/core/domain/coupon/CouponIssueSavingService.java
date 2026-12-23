package kr.kro.airbob.core.domain.coupon;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 확정된 발급 묶음을 MySQL에 저장하고 쿠폰 전용 Redis에 저장됨으로 표시
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponIssueSavingService {

	private final CouponIssueSaver saver;
	private final CouponIssueQuarantineProcessor quarantineProcessor;
	private final CouponIssuanceStore store;

	/**
	 * 묶음 저장, 같은 발급이 여러 번 와도 결과가 같음
	 * 일시 장애는 예외로 던지고, 같은 묶음을 다시 부르면 이미 저장한 발급은 건너뜀
	 * @return 저장할 수 없는 첫 발급, 그보다 앞의 발급은 모두 처리한 상태
	 */
	public Optional<UnsavableCouponIssue> save(List<CouponIssueId> issueIds) {
		if (issueIds.isEmpty()) {
			return Optional.empty();
		}
		CouponIssueSaveResult result = saveToDatabase(issueIds);
		markSaved(result.saved());
		// 저장 대기에 남으면 저장이 밀린 것으로 보여 모든 캠페인의 발급이 멈추므로, 지우지 못하면 예외로 알려 다시 부르게 함
		result.closed().forEach(quarantineProcessor::stopWaiting);
		return result.unsavable().stream().findFirst();
	}

	private CouponIssueSaveResult saveToDatabase(List<CouponIssueId> issueIds) {
		try {
			return saver.save(issueIds);
		} catch (DataIntegrityViolationException violation) {
			return saveOneByOne(issueIds);
		}
	}

	private CouponIssueSaveResult saveOneByOne(List<CouponIssueId> issueIds) {
		List<CouponIssueId> saved = new ArrayList<>();
		List<CouponIssueId> closed = new ArrayList<>();
		for (CouponIssueId issueId : issueIds) {
			CouponIssueSaveResult result = saveOne(issueId);
			saved.addAll(result.saved());
			closed.addAll(result.closed());
			if (!result.unsavable().isEmpty()) {
				return new CouponIssueSaveResult(saved, closed, result.unsavable());
			}
		}
		return new CouponIssueSaveResult(saved, closed, List.of());
	}

	private CouponIssueSaveResult saveOne(CouponIssueId issueId) {
		try {
			return saver.save(List.of(issueId));
		} catch (DataIntegrityViolationException violation) {
			CouponIssueQuarantineCause cause = saver.findUnsavableCause(issueId).orElseThrow(() -> violation);
			return new CouponIssueSaveResult(
				List.of(), List.of(), List.of(new UnsavableCouponIssue(issueId, cause)));
		}
	}

	/**
	 * 실패해도 저장은 끝난 상태, 남은 저장 대기는 다시 발행되고 그때 이미 저장된 발급으로 다시 표시
	 */
	private void markSaved(List<CouponIssueId> saved) {
		if (saved.isEmpty()) {
			return;
		}
		try {
			store.markSaved(saved);
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException failure) {
			log.warn("Saved coupon issues were not marked in the coupon Redis. saved={}, failure={}", saved.size(),
				failure.getClass().getName());
		}
	}
}
