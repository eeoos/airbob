package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDateTime;

public enum CouponIssuanceStatus {
	UPCOMING,
	OPEN,
	SOLD_OUT;

	/** 확정됐어도 저장되지 않은 발급이 있거나 돌아온 재고가 있으면 매진이 아님 */
	public static CouponIssuanceStatus resolve(LocalDateTime issueStartAt, Integer totalQuantity,
		int savedCount, LocalDateTime now) {
		if (now.isBefore(issueStartAt)) {
			return UPCOMING;
		}
		if (totalQuantity != null && savedCount >= totalQuantity) {
			return SOLD_OUT;
		}
		return OPEN;
	}
}
