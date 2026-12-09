package kr.kro.airbob.core.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

// 토스페이먼츠 클라이언트는 clients:client-toss-payments로 domain/payment/config/PaymentOperationConfiguration이 생성
@Configuration
public class RestClientConfiguration {

	@Bean(name = "generalRestClient")
	public RestClient generalRestClient() {
		// 외부 API 본문은 Jackson 2 기본값과 같게 읽고 씀(원시형 null은 기본값, 모르는 필드는 무시)
		return RestClient.builder()
			.configureMessageConverters(converters -> converters.registerDefaults()
				.withJsonConverter(new JacksonJsonHttpMessageConverter(JsonMapper.builderWithJackson2Defaults()
					.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES))))
			.build();
	}
}
