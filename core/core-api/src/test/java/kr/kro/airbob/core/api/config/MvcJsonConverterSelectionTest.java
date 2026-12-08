package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;

/**
 * Jackson 2와 Jackson 3이 함께 있을 때 MVC가 고르는 JSON 변환기
 * 응답 JSON은 application.yaml의 spring.http.converters.preferred-json-mapper와 spring.jackson2.*에 달려 있음
 */
@DisplayName("MVC JSON 변환기 선택 테스트")
@Tag("context")
class MvcJsonConverterSelectionTest {

	private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
		.withInitializer(new ConfigDataApplicationContextInitializer())
		.withPropertyValues("spring.profiles.active=test")
		.withConfiguration(AutoConfigurations.of(
			JacksonAutoConfiguration.class,
			Jackson2AutoConfiguration.class,
			HttpMessageConvertersAutoConfiguration.class,
			WebMvcAutoConfiguration.class));

	@Test
	@DisplayName("Jackson 3이 함께 있어도 MVC는 SNAKE_CASE로 설정한 Jackson 2 변환기를 쓴다")
	void usesJackson2ConverterConfiguredByApplicationYaml() {
		contextRunner.run(context -> {
			assertThat(context).hasNotFailed();
			List<HttpMessageConverter<?>> converters = context.getBean(RequestMappingHandlerAdapter.class)
				.getMessageConverters();

			assertThat(converters).noneMatch(JacksonJsonHttpMessageConverter.class::isInstance);
			assertThat(converters).filteredOn(MappingJackson2HttpMessageConverter.class::isInstance)
				.singleElement()
				.satisfies(converter -> assertThat(
					((MappingJackson2HttpMessageConverter)converter).getObjectMapper().getPropertyNamingStrategy())
					.isSameAs(PropertyNamingStrategies.SNAKE_CASE));
		});
	}
}
