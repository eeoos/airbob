package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

import kr.kro.airbob.core.api.controller.v1.accommodation.request.AccommodationRequestDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.request.AmenityRequestDto;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * MVC가 쓰는 JSON 변환기
 * 응답 JSON은 application.yaml의 spring.jackson.*(Jackson 2 기본값에서 시작)에 달려 있음
 */
@DisplayName("MVC JSON 변환기 선택 테스트")
@Tag("context")
class MvcJsonConverterSelectionTest {

	private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
		.withInitializer(new ConfigDataApplicationContextInitializer())
		.withPropertyValues("spring.profiles.active=test")
		.withConfiguration(AutoConfigurations.of(
			JacksonAutoConfiguration.class,
			HttpMessageConvertersAutoConfiguration.class,
			WebMvcAutoConfiguration.class));

	@Test
	@DisplayName("MVC는 SNAKE_CASE와 선언 순서로 설정한 Jackson 3 변환기 하나만 쓴다")
	void usesJackson3ConverterConfiguredByApplicationYaml() {
		contextRunner.run(context -> {
			assertThat(context).hasNotFailed();
			List<HttpMessageConverter<?>> converters = context.getBean(RequestMappingHandlerAdapter.class)
				.getMessageConverters();

			assertThat(converters)
				.noneMatch(
					converter -> converter.getClass().getSimpleName().equals("MappingJackson2HttpMessageConverter"));
			assertThat(converters).filteredOn(JacksonJsonHttpMessageConverter.class::isInstance)
				.singleElement()
				.satisfies(converter -> {
					JsonMapper mapper = ((JacksonJsonHttpMessageConverter)converter).getMapper();
					assertThat(mapper.serializationConfig().getPropertyNamingStrategy())
						.isSameAs(PropertyNamingStrategies.SNAKE_CASE);
					assertThat(mapper.isEnabled(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)).isFalse();
					assertThat(mapper.isEnabled(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)).isTrue();
				});
		});
	}

	@Test
	@DisplayName("숙소 수정 요청의 amenity_infos에 객체 하나만 보내도 목록으로 받는다")
	void readsSingleAmenityObjectAsList() {
		contextRunner.run(context -> {
			JsonMapper mapper = context.getBean(JsonMapper.class);

			AccommodationRequestDto.Update update = mapper.readValue(
				"{\"amenity_infos\":{\"name\":\"WIFI\",\"count\":1}}", AccommodationRequestDto.Update.class);

			assertThat(update.amenityInfos()).containsExactly(new AmenityRequestDto.AmenityInfo("WIFI", 1));
		});
	}
}
