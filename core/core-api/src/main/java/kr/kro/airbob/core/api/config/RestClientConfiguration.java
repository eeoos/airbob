package kr.kro.airbob.core.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestClient;

// 토스페이먼츠 클라이언트는 clients:client-toss-payments로 domain/payment/config/PaymentOperationConfiguration이 생성
@Configuration
public class RestClientConfiguration {

	@Bean(name = "generalRestClient")
	public RestClient generalRestClient() {
		// Jackson 3이 함께 있으면 기본 JSON 변환기가 Jackson 3, Jackson 3 전환 전까지 Jackson 2 기본값 유지
		return RestClient.builder()
			.configureMessageConverters(converters -> converters.registerDefaults()
				.withJsonConverter(new MappingJackson2HttpMessageConverter()))
			.build();
	}
}
