package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

import kr.kro.airbob.core.api.controller.v1.accommodation.request.AccommodationRequestDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.request.AmenityRequestDto;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/**
 * MVC가 쓰는 JSON 변환기
 * 응답 JSON은 application.yaml의 spring.jackson.*(Jackson 2 기본값에서 시작)로 만든 공유 매퍼
 * JSON 요청 본문은 그 앞의 읽기 전용 엄격 변환기
 */
@DisplayName("MVC JSON 변환기 선택 테스트")
@Tag("context")
class MvcJsonConverterSelectionTest {

	private static final String SINGLE_AMENITY = "{\"amenity_infos\":{\"name\":\"WIFI\",\"count\":1}}";

	private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
		.withInitializer(new ConfigDataApplicationContextInitializer())
		.withPropertyValues("spring.profiles.active=test")
		.withConfiguration(AutoConfigurations.of(
			JacksonAutoConfiguration.class,
			HttpMessageConvertersAutoConfiguration.class,
			WebMvcAutoConfiguration.class))
		.withUserConfiguration(RequestBodyJsonConfiguration.class);

	@Test
	@DisplayName("MVC는 Jackson 3 변환기만 쓰고 요청 본문은 앞의 읽기 전용 엄격 변환기가, 응답은 SNAKE_CASE와 선언 순서의 공유 매퍼 변환기가 맡는다")
	void readsWithStrictConverterAndWritesWithSharedMapper() {
		contextRunner.run(context -> {
			assertThat(context).hasNotFailed();
			List<HttpMessageConverter<?>> converters = context.getBean(RequestMappingHandlerAdapter.class)
				.getMessageConverters();
			JsonMapper sharedMapper = context.getBean(JsonMapper.class);

			assertThat(converters)
				.noneMatch(
					converter -> converter.getClass().getSimpleName().equals("MappingJackson2HttpMessageConverter"));
			List<HttpMessageConverter<?>> jsonConverters = converters.stream()
				.filter(JacksonJsonHttpMessageConverter.class::isInstance)
				.toList();
			assertThat(jsonConverters).hasSize(2);
			assertThat(jsonConverters.get(0)).isInstanceOf(RequestBodyJsonHttpMessageConverter.class);
			assertThat(jsonConverters.get(0).canRead(AccommodationRequestDto.Update.class, MediaType.APPLICATION_JSON))
				.isTrue();
			assertThat(jsonConverters.get(0).canWrite(AccommodationRequestDto.Update.class, MediaType.APPLICATION_JSON))
				.isFalse();
			JsonMapper responseMapper = ((JacksonJsonHttpMessageConverter)jsonConverters.get(1)).getMapper();
			assertThat(responseMapper).isSameAs(sharedMapper);
			assertThat(responseMapper.serializationConfig().getPropertyNamingStrategy())
				.isSameAs(PropertyNamingStrategies.SNAKE_CASE);
			assertThat(responseMapper.isEnabled(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)).isFalse();
		});
	}

	@Test
	@DisplayName("숙소 수정 요청의 amenity_infos에 객체 하나만 보내면 요청 읽기는 목록으로 받지 않고, 공유 매퍼의 읽기 설정은 그대로다")
	void rejectsSingleAmenityObjectOnlyForRequestBodies() {
		contextRunner.run(context -> {
			JsonMapper sharedMapper = context.getBean(JsonMapper.class);
			JsonMapper requestMapper = context.getBean(RequestMappingHandlerAdapter.class).getMessageConverters()
				.stream()
				.filter(RequestBodyJsonHttpMessageConverter.class::isInstance)
				.map(converter -> ((RequestBodyJsonHttpMessageConverter)converter).getMapper())
				.findFirst()
				.orElseThrow();

			assertThatThrownBy(() -> requestMapper.readValue(SINGLE_AMENITY, AccommodationRequestDto.Update.class))
				.isInstanceOf(MismatchedInputException.class);
			// Elasticsearch 문서·상세 캐시 값을 읽는 공유 매퍼는 바꾸지 않음
			assertThat(sharedMapper.isEnabled(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)).isTrue();
			assertThat(sharedMapper.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)).isFalse();
			assertThat(sharedMapper.readValue(SINGLE_AMENITY, AccommodationRequestDto.Update.class).amenityInfos())
				.containsExactly(new AmenityRequestDto.AmenityInfo("WIFI", 1));
		});
	}
}
