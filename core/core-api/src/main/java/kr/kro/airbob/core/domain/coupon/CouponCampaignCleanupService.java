package kr.kro.airbob.core.domain.coupon;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import lombok.RequiredArgsConstructor;

/**
 * 발급이 끝난 캠페인의 발급 정보 정리
 */
@Service
@RequiredArgsConstructor
public class CouponCampaignCleanupService {

	private final CouponIssuanceStore store;

	/** 저장을 기다리거나 격리된 발급이 있는 캠페인은 남기고, 처리된 뒤의 실행에서 제거 */
	public void removeEnded() {
		store.removeEnded();
	}
}
