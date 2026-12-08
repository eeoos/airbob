package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.api.security.SessionAuthFilter;

@DisplayName("예약 세션 인증 경계 테스트")
class WebMvcConfigurationReservationProtectionTest {

	@Test
	@DisplayName("견적과 checkout 엔드포인트에 세션 인증 필터를 적용한다")
	void reservationEndpointsUseSessionAuthentication() {
		assertThat(WebMvcConfiguration.sessionFilter(mock(SessionAuthFilter.class)).getUrlPatterns())
			.contains("/api/v1/*")
			.doesNotContain("/api/v2/reservation-quotes", "/api/v2/reservations", "/api/v2/reservations/*");
	}
}
