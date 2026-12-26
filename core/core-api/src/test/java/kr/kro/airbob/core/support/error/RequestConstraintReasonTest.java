package kr.kro.airbob.core.support.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.MessageInterpolator;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Size;
import jakarta.validation.metadata.BeanDescriptor;
import jakarta.validation.metadata.ConstraintDescriptor;
import jakarta.validation.metadata.ContainerElementTypeDescriptor;
import jakarta.validation.metadata.PropertyDescriptor;
import kr.kro.airbob.core.api.controller.v1.coupon.request.PromotionCouponRequestDto;
import kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.PropertyNamingStrategy;
import tools.jackson.databind.introspect.BeanPropertyDefinition;
import tools.jackson.databind.json.JsonMapper;

/**
 * 요청 DTO에 걸린 모든 검증 제약의 사유 문구 구조 검사
 * 사유는 ValidationMessages.properties의 제약별 문구나 DTO의 message
 * 문구를 정하지 않은 제약이나 문구 없는 Pattern이 들어오면 요청 언어에 따라 바뀌는 기본 문구가 나가기 전에 실패
 */
@DisplayName("요청 DTO 검증 제약의 사유 문구")
class RequestConstraintReasonTest {

	private static final String CONTROLLER_PACKAGE = "kr.kro.airbob.core.api.controller";
	private static final String REJECTED_SECRET = "secret-validation-value";
	private static final java.util.regex.Pattern HANGUL = java.util.regex.Pattern.compile("\\p{IsHangul}");

	private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();

	@AfterAll
	static void closeValidatorFactory() {
		VALIDATOR_FACTORY.close();
	}

	@Test
	@DisplayName("요청 DTO의 모든 제약은 요청 언어가 영어여도 한국어 사유로 답하고 거절 값을 끼워 넣지 않는다")
	void everyConstraintHasKoreanReason() {
		List<Constraint> constraints = requestConstraints();

		assertThat(constraints).as("요청 DTO 제약을 찾지 못하면 검사가 빈 채로 통과").hasSizeGreaterThan(50);
		assertThat(constraints).allSatisfy(constraint -> {
			String reason = VALIDATOR_FACTORY.getMessageInterpolator().interpolate(
				constraint.descriptor().getMessageTemplate(), new RejectedValue(constraint.descriptor()),
				Locale.ENGLISH);
			assertThat(HANGUL.matcher(reason).find()).as(constraint + " 한국어 사유: " + reason).isTrue();
			assertThat(reason).as(constraint.toString()).doesNotContain(REJECTED_SECRET, "{", "$");
			assertThat(reason).as(constraint + " 상한 없는 Size나 protocol 없는 URL은 DTO에 문구 필요")
				.doesNotContain(String.valueOf(Integer.MAX_VALUE)).doesNotStartWith(" ");
			if (constraint.descriptor().getAnnotation() instanceof Size
				&& !CharSequence.class.isAssignableFrom(constraint.valueType())) {
				assertThat(reason).as(constraint + " 목록 크기는 DTO 문구에 개로 적음").contains("개");
			}
		});
	}

	@Test
	@DisplayName("JSON 본문 DTO의 제약 걸린 속성마다 error.data의 field 이름이 앱 매퍼가 읽는 JSON 이름과 같다")
	void bodyFieldNamesMatchJsonPropertyNames() throws Exception {
		JsonMapper mapper = JsonMapper.builderWithJackson2Defaults()
			.propertyNamingStrategy(applicationNamingStrategy()).build();
		Set<Class<?>> bodyTypes = bodyTypes();

		assertThat(bodyTypes).as("@RequestBody 타입을 찾지 못하면 검사가 빈 채로 통과").hasSizeGreaterThan(15);
		assertThat(bodyTypes).allSatisfy(type -> {
			Map<String, String> jsonNames = mapper._deserializationContext()
				.introspectBeanDescriptionForCreation(mapper.constructType(type))
				.findProperties().stream()
				.collect(Collectors.toMap(BeanPropertyDefinition::getInternalName, BeanPropertyDefinition::getName));
			for (PropertyDescriptor property : VALIDATOR_FACTORY.getValidator().getConstraintsForClass(type)
				.getConstrainedProperties()) {
				assertThat(ErrorField.toJsonPath(property.getPropertyName()))
					.as(type.getName() + "." + property.getPropertyName())
					.isEqualTo(jsonNames.get(property.getPropertyName()));
			}
		});
	}

	/**
	 * 클래스 단위 위반은 그대로면 필드 오류가 아니라 error.data에 담기지 않음
	 * 검색 조건·지도 좌표·회차 조회 기간 제약만 위반마다 쿼리 이름을 속성으로 보고해 필드 오류가 되므로 허용
	 * 보고하는 쿼리 이름은 AccommodationSearchRequestDtoValidationTest와 PromotionCouponListingApiIntegrationTest가 확인
	 */
	@Test
	@DisplayName("요청 DTO의 클래스 단위 제약은 위반마다 쿼리 이름으로 보고하는 검색 조건·지도 좌표·회차 조회 기간 제약뿐이다")
	void allowsOnlyQueryNamingClassLevelConstraintsOnRequestTypes() {
		Map<Class<?>, Class<?>> allowed = Map.of(
			AccommodationSearchRequestDto.Condition.class, AccommodationSearchRequestDto.ValidStayAndPriceRanges.class,
			AccommodationSearchRequestDto.MapBounds.class, AccommodationSearchRequestDto.ValidMapBounds.class,
			PromotionCouponRequestDto.Period.class, PromotionCouponRequestDto.ValidPeriod.class);
		Set<Class<?>> types = new LinkedHashSet<>(requestTypes());
		types.addAll(bodyTypes());

		assertThat(types).as("요청 DTO를 찾지 못하면 검사가 빈 채로 통과").hasSizeGreaterThan(30).containsAll(allowed.keySet());
		assertThat(types).allSatisfy(type -> assertThat(
			VALIDATOR_FACTORY.getValidator().getConstraintsForClass(type).getConstraintDescriptors())
			.extracting(descriptor -> descriptor.getAnnotation().annotationType().getName())
			.as(type.getName())
			.containsExactlyElementsOf(Stream.ofNullable(allowed.get(type)).map(Class::getName).toList()));
	}

	private static List<Constraint> requestConstraints() {
		List<Constraint> constraints = new ArrayList<>();
		for (Class<?> type : requestTypes()) {
			BeanDescriptor bean = VALIDATOR_FACTORY.getValidator().getConstraintsForClass(type);
			bean.getConstraintDescriptors().forEach(descriptor -> constraints.add(
				new Constraint(type, "(class)", type, descriptor)));
			for (PropertyDescriptor property : bean.getConstrainedProperties()) {
				property.getConstraintDescriptors().forEach(descriptor -> constraints.add(
					new Constraint(type, property.getPropertyName(), property.getElementClass(), descriptor)));
				containerElements(property.getConstrainedContainerElementTypes()).forEach(
					element -> element.getConstraintDescriptors().forEach(descriptor -> constraints.add(
						new Constraint(type, property.getPropertyName() + "[]", element.getElementClass(),
							descriptor))));
			}
		}
		return constraints;
	}

	private static Stream<ContainerElementTypeDescriptor> containerElements(
		Set<ContainerElementTypeDescriptor> elements) {
		return elements.stream().flatMap(element -> Stream.concat(Stream.of(element),
			containerElements(element.getConstrainedContainerElementTypes())));
	}

	/**
	 * 컨트롤러 request 패키지와 그 하위 패키지의 클래스(요청 DTO와 그 중첩 레코드)
	 * NamingRulesTest의 요청 DTO 범위(controller..request..)와 같은 범위
	 */
	private static List<Class<?>> requestTypes() {
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
			@Override
			protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
				return definition.getMetadata().isIndependent();
			}
		};
		scanner.addIncludeFilter((reader, factory) -> (ClassUtils.getPackageName(
			reader.getClassMetadata().getClassName()) + ".").contains(".request."));
		return scanner.findCandidateComponents(CONTROLLER_PACKAGE).stream()
			.<Class<?>>map(definition -> ClassUtils.resolveClassName(definition.getBeanClassName(), null))
			.toList();
	}

	/**
	 * 컨트롤러가 @RequestBody로 받는 타입과 @Valid로 이어지는 중첩 타입
	 */
	private static Set<Class<?>> bodyTypes() {
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
		Set<Class<?>> types = new LinkedHashSet<>();
		scanner.findCandidateComponents(CONTROLLER_PACKAGE + ".v1").stream()
			.map(definition -> ClassUtils.resolveClassName(definition.getBeanClassName(), null))
			.flatMap(controller -> Stream.of(controller.getDeclaredMethods()))
			.flatMap(method -> Stream.of(method.getParameters()))
			.filter(parameter -> parameter.isAnnotationPresent(RequestBody.class))
			.forEach(parameter -> collectCascadedTypes(parameter.getType(), types));
		return types;
	}

	private static void collectCascadedTypes(Class<?> type, Set<Class<?>> types) {
		if (!types.add(type)) {
			return;
		}
		for (PropertyDescriptor property : VALIDATOR_FACTORY.getValidator().getConstraintsForClass(type)
			.getConstrainedProperties()) {
			if (property.isCascaded()) {
				collectCascadedTypes(property.getElementClass(), types);
			}
			property.getConstrainedContainerElementTypes().stream()
				.filter(ContainerElementTypeDescriptor::isCascaded)
				.forEach(element -> collectCascadedTypes(element.getElementClass(), types));
		}
	}

	// 앱 설정(application.yaml)의 JSON 이름 규칙
	private static PropertyNamingStrategy applicationNamingStrategy() throws ReflectiveOperationException {
		YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
		yaml.setResources(new ClassPathResource("application.yaml"));
		String name = yaml.getObject().getProperty("spring.jackson.property-naming-strategy");
		return (PropertyNamingStrategy)PropertyNamingStrategies.class.getField(name).get(null);
	}

	private record RejectedValue(ConstraintDescriptor<?> descriptor) implements MessageInterpolator.Context {

		@Override
		public ConstraintDescriptor<?> getConstraintDescriptor() {
			return descriptor;
		}

		@Override
		public Object getValidatedValue() {
			return REJECTED_SECRET;
		}

		@Override
		public <T> T unwrap(Class<T> type) {
			return type.cast(this);
		}
	}

	private record Constraint(Class<?> owner, String property, Class<?> valueType, ConstraintDescriptor<?> descriptor) {

		@Override
		public String toString() {
			return owner.getName() + "." + property + " @"
				+ descriptor.getAnnotation().annotationType().getSimpleName();
		}
	}
}
