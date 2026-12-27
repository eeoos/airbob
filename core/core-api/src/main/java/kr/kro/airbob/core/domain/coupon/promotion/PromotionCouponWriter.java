package kr.kro.airbob.core.domain.coupon.promotion;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponWriter;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 이벤트의 회차를 만드는 구현 컴포넌트, 이벤트 행은 호출하는 쪽이 먼저 FOR UPDATE로 잠금 */
@Component
@RequiredArgsConstructor
public class PromotionCouponWriter {

	private final CouponReader couponReader;
	private final CouponWriter couponWriter;

	/**
	 * 이벤트 값과 합친 회차를 저장
	 * 발급 시작이 지난 회차는 관리자가 고치거나 지울 때까지 열리지 않은 채 그 이벤트 날짜를 막으므로, 저장하는 사이 지난 것까지 저장 뒤에 확인해 되돌림
	 */
	public Long create(Promotion promotion, NewPromotionCoupon newCoupon) {
		Coupon coupon = Coupon.of(promotion.toNewCoupon(newCoupon));
		coupon.validateConfiguration();
		Long couponId = couponWriter.create(coupon);
		if (!couponReader.readDatabaseNow().isBefore(coupon.getIssueStartAt())) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
		return couponId;
	}
}
