package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDateTime;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * API 명령은 Instant를 받음
 * 엔티티 값과 DB 비교는 UTC
 */
@Service
@RequiredArgsConstructor
public class CouponService {
	private final CouponReader couponReader;
	private final CouponWriter couponWriter;

	@Transactional
	public Long createCoupon(NewCoupon dto) {
		var coupon = Coupon.of(dto);
		coupon.validateConfiguration();
		if (!couponReader.readDatabaseNow().isBefore(coupon.getIssueStartAt()))
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		return couponWriter.create(coupon);
	}

	@Transactional
	public void updateCoupon(CouponPatch dto, Long couponId) {
		var coupon = couponReader.readForUpdate(couponId);
		var now = couponReader.readDatabaseNow();
		if (!coupon.canUpdateAfterIssuanceStart(dto))
			requireBeforeStart(coupon, now);
		boolean issueStartChanged = coupon.changesIssueStart(dto);
		Integer previous = coupon.getTotalQuantity();
		coupon.update(dto);
		coupon.validateConfiguration();
		if (issueStartChanged && !now.isBefore(coupon.getIssueStartAt())) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
		if (!Objects.equals(previous, coupon.getTotalQuantity()))
			adjustPreparedUnits(coupon, previous);
	}

	@Transactional
	public void changeQuantity(Long couponId, Integer quantity) {
		Coupon.validateQuantity(quantity);
		var coupon = couponReader.readForUpdate(couponId);
		Integer previous = coupon.getTotalQuantity();
		// 같은 수량은 변경이 아니므로 발급이 시작됐어도 성공
		if (quantity.equals(previous))
			return;
		requireBeforeStart(coupon, couponReader.readDatabaseNow());
		coupon.changeTotalQuantity(quantity);
		adjustPreparedUnits(coupon, previous);
	}

	@Transactional
	public void deleteCoupon(Long couponId) {
		var coupon = couponReader.readForUpdate(couponId);
		requireBeforeStart(coupon, couponReader.readDatabaseNow());
		if (coupon.isStockPrepared())
			couponWriter.removeUnitsAbove(couponId, 0);
		// 시작 전이고 한 번도 발급하지 않은 쿠폰만 폐기 가능
		couponWriter.delete(coupon);
	}

	private void requireBeforeStart(Coupon coupon, LocalDateTime now) {
		if (!now.isBefore(coupon.getIssueStartAt())
			|| couponReader.countIssued(coupon.getId()) != 0) {
			throw new CoreException(ErrorType.COUPON_CONFIGURATION_LOCKED);
		}
	}

	private void adjustPreparedUnits(Coupon coupon, Integer previous) {
		if (!coupon.isStockPrepared())
			return;
		Coupon.validateQuantity(previous);
		int target = coupon.getTotalQuantity();
		if (target > previous) {
			couponWriter.addUnits(coupon.getId(), previous + 1, target);
		} else if (couponWriter.removeUnitsAbove(coupon.getId(), target) != previous - target) {
			throw new IllegalStateException("쿠폰 감량 건수가 저장된 총수량과 일치하지 않습니다.");
		}
	}
}
