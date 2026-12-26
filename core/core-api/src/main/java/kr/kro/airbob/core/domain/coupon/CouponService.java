package kr.kro.airbob.core.domain.coupon;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 캠페인 관리
 * API 명령은 Instant를 받고, 엔티티 값과 DB 비교는 UTC
 */
@Service
@RequiredArgsConstructor
public class CouponService {
	private final CouponCampaignChanger changer;
	private final CouponCampaignSynchronizer synchronizer;

	public void updateCoupon(CouponPatch dto, Long couponId) {
		reopenIfClosed(couponId, changer.update(couponId, dto));
	}

	public void changeQuantity(Long couponId, Integer quantity) {
		reopenIfClosed(couponId, changer.changeQuantity(couponId, quantity));
	}

	public void deleteCoupon(Long couponId) {
		reopenIfClosed(couponId, changer.delete(couponId));
	}

	private void reopenIfClosed(Long couponId, boolean closed) {
		if (closed) {
			synchronizer.synchronizeAfterChange(couponId);
		}
	}
}
