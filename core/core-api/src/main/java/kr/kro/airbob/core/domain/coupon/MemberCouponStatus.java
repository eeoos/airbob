package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDateTime;

public enum MemberCouponStatus {
	UPCOMING,
	AVAILABLE,
	USED,
	EXPIRED;

	public static MemberCouponStatus resolve(boolean used, LocalDateTime usableFrom, LocalDateTime usableUntil,
		LocalDateTime now) {
		if (used) {
			return USED;
		}
		if (!now.isBefore(usableUntil)) {
			return EXPIRED;
		}
		if (now.isBefore(usableFrom)) {
			return UPCOMING;
		}
		return AVAILABLE;
	}
}
