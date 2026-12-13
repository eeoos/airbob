package kr.kro.airbob.core.api.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/**
 * MVC JSON 요청 본문 읽기의 엄격 변환기 등록
 * 기본 변환기보다 앞에 두어 JSON 본문 읽기는 이 변환기, 응답 쓰기는 기본 변환기
 * spring.jackson.*와 공유 JsonMapper 빈은 바꾸지 않음
 */
@Configuration
@RequiredArgsConstructor
public class RequestBodyJsonConfiguration implements WebMvcConfigurer {

	private final JsonMapper jsonMapper;

	@Override
	public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
		builder.addCustomConverter(RequestBodyJsonHttpMessageConverter.from(jsonMapper));
	}
}
