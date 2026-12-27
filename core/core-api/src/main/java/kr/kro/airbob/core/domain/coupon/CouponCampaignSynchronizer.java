package kr.kro.airbob.core.domain.coupon;

import java.util.Optional;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.coupon.promotion.Promotion;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceTerms;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.PromotionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 쿠폰 전용 Redis의 캠페인 설정과 꺼짐 표시를 DB 값에 맞추는 구현 컴포넌트
 * 맞추는 동안 설정이나 이벤트가 바뀌면 옛 값으로 열리므로 이벤트 행, 쿠폰 행 순서로 잠근 채 Redis를 부름
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponCampaignSynchronizer {

	private final PromotionRepository promotionRepository;
	private final CouponRepository couponRepository;
	private final CouponIssuanceStore store;
	private final PlatformTransactionManager transactionManager;

	/**
	 * 방금 바꾸고 커밋한 캠페인을 DB 값으로 맞춤
	 * 변경은 이미 끝났으므로 실패해도 알리지 않고, 닫힌 채 두어 synchronizeIfUnlocked가 이어서 함
	 */
	public void synchronizeAfterChange(long couponId) {
		try {
			new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> {
					Optional<Promotion> promotion = promotionRepository.findByCouponIdForShare(couponId);
					couponRepository.findByIdForUpdate(couponId)
						.filter(Coupon::isIssuancePrepared)
						.ifPresentOrElse(coupon -> open(coupon, promotion.orElseThrow()), () -> store.remove(couponId));
				});
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException | DataAccessException
			| TransactionException failure) {
			log.warn("A changed campaign is not reopened yet. couponId={}, failure={}", couponId,
				failure.getClass().getName());
		}
	}

	/**
	 * DB 값으로 맞춰 열고, 발급하지 않는 캠페인이면 발급 정보를 제거
	 * 다른 트랜잭션이 이벤트나 쿠폰 행을 잡고 있으면 아무것도 하지 않음
	 */
	@Transactional
	public void synchronizeIfUnlocked(long couponId) {
		Optional<Promotion> promotion = promotionRepository.findByCouponIdForShareSkipLocked(couponId);
		Optional<Coupon> coupon = promotion.isEmpty() ? Optional.empty()
			: couponRepository.findByIdForUpdateSkipLocked(couponId);
		if (coupon.isEmpty() && couponRepository.existsById(couponId)) {
			return;
		}
		coupon.filter(Coupon::isIssuancePrepared)
			.ifPresentOrElse(prepared -> open(prepared, promotion.orElseThrow()), () -> store.remove(couponId));
	}

	private void open(Coupon coupon, Promotion promotion) {
		store.open(CouponIssuanceTerms.from(coupon), !promotion.isActive());
	}
}
