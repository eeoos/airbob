package kr.kro.airbob.core.domain.coupon;

import java.util.List;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.coupon.CouponRebuildRejection.Reason;
import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssueSavingProgress;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceTerms;
import kr.kro.airbob.core.domain.coupon.redis.CouponRebuildStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 전용 Redis가 잃은 발급 기록의 재건
 * 관리자가 부를 때만 실행, 설정 실수로 빈 Redis에 붙은 경우와 구별할 수 없어 앱이 스스로 하지 않음
 */
@Service
@RequiredArgsConstructor
public class CouponIssuanceRebuildService {

	private final CouponRebuildLock rebuildLock;
	private final CouponRebuildStore store;
	private final CouponIssuanceRebuilder rebuilder;
	private final CouponIssueSavingProgress savingProgress;

	/**
	 * 기록을 통째로 잃었으면 모든 캠페인을, 아니면 발급 정보가 없는 캠페인만 되살림
	 * 도중에 실패하면 되살리던 캠페인은 멈춘 채 남고, 다시 부르면 처음부터 되살림
	 * @throws CoreException 지금 되살릴 수 없으면 COUPON_REBUILD_REJECTED와 이유,
	 * 쿠폰 Redis가 멈춰 끝내지 못하면 COUPON_ISSUANCE_UNAVAILABLE
	 */
	public void rebuild() {
		try {
			if (!rebuildLock.runExclusively(this::rebuildLostRecords)) {
				throw reject(Reason.ALREADY_RUNNING);
			}
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException failure) {
			throw new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE, failure);
		}
	}

	private void rebuildLostRecords() {
		if (store.isReady()) {
			rebuildMissingCampaigns();
		} else {
			rebuildEveryCampaign();
		}
	}

	private void rebuildEveryCampaign() {
		List<Long> couponIds = toCouponIds(rebuilder.findCampaigns());
		requireSettled(store.areIssuesSettledSinceLoss(), couponIds);
		couponIds.forEach(rebuilder::rebuild);
		store.markReady();
	}

	private void rebuildMissingCampaigns() {
		List<CouponIssuanceTerms> campaigns = rebuilder.findCampaigns();
		List<Long> missingIds = store.findMissing(toCouponIds(campaigns));
		if (missingIds.isEmpty()) {
			throw reject(Reason.NOTHING_TO_REBUILD);
		}
		requireSettled(store.areIssuesSettledSinceMissing(
			campaigns.stream().filter(campaign -> missingIds.contains(campaign.couponId())).toList()), missingIds);
		missingIds.forEach(rebuilder::rebuild);
	}

	/** 확정된 발급이 모두 저장되거나 격리됐는지, 하나라도 남기고 되살리면 그 번호와 회원에게 다시 발급함 */
	private void requireSettled(boolean inFlightIssuesSettled, List<Long> couponIds) {
		if (!inFlightIssuesSettled) {
			throw reject(Reason.IN_FLIGHT_ISSUES_POSSIBLE);
		}
		if (!savingProgress.awaitSaved() || rebuilder.hasRetryingIssue(couponIds) || store.hasPending(couponIds)) {
			throw reject(Reason.UNSAVED_ISSUES_REMAIN);
		}
	}

	private static List<Long> toCouponIds(List<CouponIssuanceTerms> campaigns) {
		return campaigns.stream().map(CouponIssuanceTerms::couponId).toList();
	}

	private static CoreException reject(Reason reason) {
		return new CoreException(ErrorType.COUPON_REBUILD_REJECTED, new CouponRebuildRejection(reason));
	}
}
