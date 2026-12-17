package kr.kro.airbob.core.domain.accommodation.location.config;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import kr.kro.airbob.client.google.GoogleGeocodingClient;

@Configuration(proxyBeanMethods = false)
public class GoogleGeocodingConfiguration {

	// todo: 배포 후엔 api ip 제한 걸기
	@Bean
	public GoogleGeocodingClient googleGeocodingClient(
		@Value("${google.api.key}")
		String googleApiKey,
		@Value("${google.api.connect-timeout:2s}")
		Duration connectTimeout,
		@Value("${google.api.read-timeout:10s}")
		Duration readTimeout) {
		return GoogleGeocodingClient.create(googleApiKey, connectTimeout, readTimeout);
	}
}
