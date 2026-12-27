package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDateTime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.promotion.PromotionReader;
import kr.kro.airbob.core.domain.coupon.redis.CouponCampaignClosing;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceTerms;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisOutcomeUnknownException;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 쿠폰 캠페인 설정 변경 구현 컴포넌트
 * 쿠폰 행을 잠근 채 쿠폰 전용 Redis에서 발급을 닫고 DB를 바꿈
 * 발급을 닫았으면 true를 반환하고, 호출한 쪽이 커밋된 뒤 CouponCampaignSynchronizer로 다시 엶
 * 닫은 뒤 DB를 바꾸지 못하면 닫힌 채 남아 주기 작업이 DB 값으로 다시 엶
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponCampaignChanger {

	private final CouponReader couponReader;
	private final CouponWriter couponWriter;
	private final PromotionReader promotionReader;
	private final CouponIssuanceStore store;

	/** 시작된 캠페인은 발급 종료를 앞당길 때만 닫음, 나머지 허용되는 변경은 발급 판정과 관계없음 */
	@Transactional
	public boolean update(Long couponId, CouponPatch patch) {
		Coupon coupon = couponReader.readForUpdate(couponId);
		LocalDateTime now = couponReader.readDatabaseNow();
		boolean started = isStarted(coupon, now);
		boolean allowedAfterStart = coupon.canUpdateAfterIssuanceStart(patch);
		if (started && !allowedAfterStart) {
			throw new CoreException(ErrorType.COUPON_CONFIGURATION_LOCKED);
		}
		boolean closing = coupon.isStockPrepared() && (!started || coupon.movesIssueEndEarlier(patch));
		if (!closing) {
			apply(coupon, patch, now);
			return false;
		}
		CouponIssuanceTerms terms = CouponIssuanceTerms.from(coupon);
		boolean issuable = coupon.isIssuancePrepared();
		apply(coupon, patch, now);
		CouponCampaignClosing closed = close(terms);
		if (!allowedAfterStart) {
			requireNotStarted(closed, terms, issuable);
		}
		return true;
	}

	@Transactional
	public boolean changeQuantity(Long couponId, Integer quantity) {
		Coupon.validateQuantity(quantity);
		Coupon coupon = couponReader.readForUpdate(couponId);
		// 같은 수량은 변경이 아니므로 발급이 시작됐어도 성공
		if (quantity.equals(coupon.getTotalQuantity())) {
			return false;
		}
		boolean closed = closeBeforeStart(coupon);
		coupon.changeTotalQuantity(quantity);
		return closed;
	}

	/** 시작 전이고 한 번도 발급하지 않은 캠페인만 삭제 */
	@Transactional
	public boolean delete(Long couponId) {
		Coupon coupon = couponReader.readForUpdate(couponId);
		boolean closed = closeBeforeStart(coupon);
		couponWriter.delete(coupon);
		return closed;
	}

	/** 켜진 이벤트의 닫힌 발급 정보를 만들고 준비됨으로 바꿈, 다시 열 때까지 발급하지 않음 */
	@Transactional
	public void prepareStock(Long couponId) {
		Coupon coupon = couponReader.readForUpdate(couponId);
		LocalDateTime now = couponReader.readDatabaseNow();
		if (coupon.isStockPrepared()) {
			throw new CoreException(ErrorType.COUPON_ALREADY_PREPARED);
		}
		if (!Boolean.TRUE.equals(coupon.getIsActive()) || !now.isBefore(coupon.getIssueStartAt())
			|| isStarted(coupon, now) || !promotionReader.read(coupon.getPromotionId()).isActive()) {
			throw new CoreException(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED);
		}
		coupon.validateConfiguration();
		CouponCampaignClosing closed = close(CouponIssuanceTerms.from(coupon));
		if (closed.started() || closed.issued()) {
			throw new CoreException(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED);
		}
		coupon.markStockPrepared(now);
	}

	private void apply(Coupon coupon, CouponPatch patch, LocalDateTime now) {
		boolean issueStartChanged = coupon.changesIssueStart(patch);
		coupon.update(patch);
		coupon.validateConfiguration();
		if (issueStartChanged && !now.isBefore(coupon.getIssueStartAt())) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
	}

	/** 재고를 준비한 적 없는 캠페인은 발급되지 않으므로, 시작 시각이 지나도 시작되지 않은 것으로 봄 */
	private boolean isStarted(Coupon coupon, LocalDateTime now) {
		return (coupon.isStockPrepared() && !now.isBefore(coupon.getIssueStartAt()))
			|| couponReader.countIssued(coupon.getId()) != 0;
	}

	/** 시작된 뒤에는 할 수 없는 변경, 재고를 준비하지 않은 캠페인은 발급되지 않으므로 닫지 않음 */
	private boolean closeBeforeStart(Coupon coupon) {
		if (isStarted(coupon, couponReader.readDatabaseNow())) {
			throw new CoreException(ErrorType.COUPON_CONFIGURATION_LOCKED);
		}
		if (!coupon.isStockPrepared()) {
			return false;
		}
		CouponIssuanceTerms terms = CouponIssuanceTerms.from(coupon);
		requireNotStarted(close(terms), terms, coupon.isIssuancePrepared());
		return true;
	}

	private CouponCampaignClosing close(CouponIssuanceTerms terms) {
		try {
			return store.close(terms);
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException failure) {
			throw new CoreException(ErrorType.COUPON_ISSUANCE_UNAVAILABLE, failure);
		}
	}

	/**
	 * DB로 판정한 뒤 닫는 사이에 시작됐거나, 저장되기 전의 발급이 있으면 거절
	 * 쿠폰 행을 아직 잠그고 있고 DB는 그대로이므로 원래 설정으로 바로 다시 엶
	 * @param issuable 저장된 값이 발급하는 캠페인인지, 아니면 닫힌 채 두고 주기 작업이 발급 정보를 제거
	 */
	private void requireNotStarted(CouponCampaignClosing closed, CouponIssuanceTerms terms, boolean issuable) {
		if (!closed.started() && !closed.issued()) {
			return;
		}
		if (issuable) {
			reopen(terms);
		}
		throw new CoreException(ErrorType.COUPON_CONFIGURATION_LOCKED);
	}

	private void reopen(CouponIssuanceTerms terms) {
		try {
			store.open(terms);
		} catch (CouponRedisRejectedException | CouponRedisOutcomeUnknownException failure) {
			log.warn("A campaign is still closed after a rejected change. couponId={}, failure={}", terms.couponId(),
				failure.getClass().getName());
		}
	}
}
