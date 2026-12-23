package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * 발급이 멈춘 원인과 처음 만난 시각, 시각이 다르면 풀렸다가 다시 생긴 다른 원인
 * @param couponId 한 캠페인만 멈춘 원인일 때만 있음
 */
public record CouponIssuanceStop(CouponIssuanceStopCause cause, Optional<Long> couponId, Instant startedAt) {

	static CouponIssuanceStop from(String field, String startedAtMicros) {
		String[] parts = field.split(":");
		return new CouponIssuanceStop(CouponIssuanceStopCause.valueOf(parts[0]),
			parts.length > 1 ? Optional.of(Long.valueOf(parts[1])) : Optional.empty(),
			Instant.EPOCH.plus(Long.parseLong(startedAtMicros), ChronoUnit.MICROS));
	}

	String toField() {
		return cause + couponId.map(id -> ":" + id).orElse("");
	}
}
