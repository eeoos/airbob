package kr.kro.airbob.core.domain.accommodation.cache.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 숙소 상세 캐시의 TTL 분산기를 애플리케이션 빈으로 등록
 */
@Configuration
public class AccommodationDetailCacheConfiguration {

	@Bean
	AccommodationDetailCacheJitter accommodationDetailCacheJitter() {
		return new AccommodationDetailCacheJitter();
	}
}
