package kr.kro.airbob.core.domain.coupon;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import lombok.RequiredArgsConstructor;

/**
 * 설정을 바꾸다 실패해 닫힌 채 남은 캠페인의 다시 열기
 */
@Service
@RequiredArgsConstructor
public class CouponCampaignReopenService {

	private final CouponIssuanceStore store;
	private final CouponCampaignSynchronizer synchronizer;

	/** 바꾸는 중인 캠페인은 건너뛰고, 남은 것은 다음 실행에서 다시 시도 */
	public void reopenClosed() {
		store.readClosed().forEach(synchronizer::synchronizeIfUnlocked);
	}
}
