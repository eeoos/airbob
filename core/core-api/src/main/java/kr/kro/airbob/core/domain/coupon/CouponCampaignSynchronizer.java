package kr.kro.airbob.core.domain.coupon;

import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceTerms;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 전용 Redis의 캠페인 설정을 DB 값에 맞추는 구현 컴포넌트
 */
@Component
@RequiredArgsConstructor
public class CouponCampaignSynchronizer {

	private final CouponRepository couponRepository;
	private final CouponIssuanceStore store;

	/**
	 * DB 값으로 맞춰 열고, 발급하지 않는 캠페인이면 발급 정보를 제거
	 * 맞추는 동안 설정이 바뀌면 옛 값으로 열리므로 쿠폰 행을 잠근 채 Redis를 부름
	 * 다른 트랜잭션이 행을 잡고 있으면 아무것도 하지 않음
	 */
	@Transactional
	public void synchronizeIfUnlocked(long couponId) {
		Optional<Coupon> coupon = couponRepository.findByIdForUpdateSkipLocked(couponId);
		if (coupon.isEmpty() && couponRepository.existsById(couponId)) {
			return;
		}
		coupon.filter(Coupon::isIssuancePrepared).ifPresentOrElse(
			prepared -> store.open(CouponIssuanceTerms.from(prepared)), () -> store.remove(couponId));
	}
}
