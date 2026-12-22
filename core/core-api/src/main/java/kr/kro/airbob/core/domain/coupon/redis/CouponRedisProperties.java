package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.Assert;

/**
 * 일반 Redis, 상세 캐시 Redis와 분리된 쿠폰 전용 Redis 접속 정보
 */
@ConfigurationProperties(prefix = "coupon.redis")
public record CouponRedisProperties(
	String host,
	int port,
	Duration connectTimeout,
	Duration commandTimeout) {
	public CouponRedisProperties {
		Assert.hasText(host, "coupon.redis.host must not be blank");
		Assert.isTrue(port > 0 && port <= 65_535, "coupon.redis.port must be between 1 and 65535");
		Assert.isTrue(connectTimeout != null && connectTimeout.isPositive(),
			"coupon.redis.connect-timeout must be positive");
		Assert.isTrue(commandTimeout != null && commandTimeout.isPositive(),
			"coupon.redis.command-timeout must be positive");
	}
}
