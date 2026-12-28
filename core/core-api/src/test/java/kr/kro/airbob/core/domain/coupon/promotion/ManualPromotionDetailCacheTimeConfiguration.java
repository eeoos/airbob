package kr.kro.airbob.core.domain.coupon.promotion;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.PlatformTransactionManager;

import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.testsupport.ManualTicker;

/** 이벤트 상세 캐시의 만료와 흐른 시간을 테스트가 정하게 하는 구성, ManualTicker를 넘길 때만 흐름 */
@TestConfiguration(proxyBeanMethods = false)
public class ManualPromotionDetailCacheTimeConfiguration {

	@Bean
	ManualTicker promotionDetailCacheTicker() {
		return new ManualTicker();
	}

	@Bean
	@Primary
	PromotionDetailCache manualTimePromotionDetailCache(PromotionReader promotionReader, CouponReader couponReader,
		PlatformTransactionManager transactionManager, ManualTicker promotionDetailCacheTicker) {
		return new PromotionDetailCache(promotionReader, couponReader, transactionManager, promotionDetailCacheTicker);
	}
}
