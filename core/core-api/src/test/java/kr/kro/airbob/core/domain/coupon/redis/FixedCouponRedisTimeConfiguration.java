package kr.kro.airbob.core.domain.coupon.redis;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 발급 저장소가 읽는 Redis 시각을 테스트가 정하게 하는 구성
 * CouponRedisFixture.fixTime으로 정한 시각을 읽고, 정하지 않았으면 운영과 같은 Redis 시각
 */
@TestConfiguration(proxyBeanMethods = false)
public class FixedCouponRedisTimeConfiguration {

	static final String FIXED_TIME_KEY = "test:fixed-time";
	private static final String READ_FIXED_TIME = CouponIssuanceScripts.READ_REDIS_TIME + """
		now = tonumber(redis.call('GET', '%s') or now)
		""".formatted(FIXED_TIME_KEY);

	@Bean
	@Primary
	CouponIssuanceStore fixedTimeCouponIssuanceStore(CouponRedisClient client) {
		return new CouponIssuanceStore(client, READ_FIXED_TIME);
	}
}
