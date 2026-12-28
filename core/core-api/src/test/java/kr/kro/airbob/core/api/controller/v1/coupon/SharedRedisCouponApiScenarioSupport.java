package kr.kro.airbob.core.api.controller.v1.coupon;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockS3;

/**
 * 공유 쿠폰 Redis를 쓰는 시나리오 테스트의 기반
 * 상위 클래스의 @DynamicPropertySource는 하위 클래스가 바꿀 수 없어, Redis를 멈추는 테스트와 기반을 나눔
 */
@MockS3
abstract class SharedRedisCouponApiScenarioSupport extends CouponApiScenarioSupport {

	private static final CouponRedisFixture REDIS = new CouponRedisFixture(CouponRedisContainer.shared());

	@DynamicPropertySource
	static void couponRedis(DynamicPropertyRegistry registry) {
		registerCouponRedis(registry, CouponRedisContainer.shared());
	}

	@Override
	CouponRedisFixture redis() {
		return REDIS;
	}
}
