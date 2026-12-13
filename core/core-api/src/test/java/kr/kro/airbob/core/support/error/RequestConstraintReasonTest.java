package kr.kro.airbob.core.support.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.util.ClassUtils;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.metadata.BeanDescriptor;
import jakarta.validation.metadata.ConstraintDescriptor;
import jakarta.validation.metadata.ContainerElementTypeDescriptor;
import jakarta.validation.metadata.PropertyDescriptor;

/**
 * 요청 DTO에 걸린 모든 검증 제약의 사유 문구 구조 검사
 * 사유는 ErrorField가 제약 종류마다 정한 한국어 문구, 규칙을 문구로 만들 수 없는 Pattern·AssertTrue만 DTO 문구
 * 새 제약 종류나 문구 없는 Pattern이 들어오면 일반 문구로 새어 나가기 전에 실패
 */
@DisplayName("요청 DTO 검증 제약의 사유 문구")
class RequestConstraintReasonTest {

	private static final String CONTROLLER_PACKAGE = "kr.kro.airbob.core.api.controller";
	private static final Set<Class<?>> DTO_WORDED_CONSTRAINTS = Set.of(Pattern.class, AssertTrue.class);
	private static final java.util.regex.Pattern HANGUL = java.util.regex.Pattern.compile("\\p{IsHangul}");

	private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();

	@AfterAll
	static void closeValidatorFactory() {
		VALIDATOR_FACTORY.close();
	}

	@Test
	@DisplayName("요청 DTO의 모든 제약 종류에 일반 문구가 아닌 한국어 사유가 정해져 있다")
	void everyConstraintHasKoreanReason() {
		List<Constraint> constraints = requestConstraints();

		assertThat(constraints).as("요청 DTO 제약을 찾지 못하면 검사가 빈 채로 통과").hasSizeGreaterThan(50);
		assertThat(constraints).allSatisfy(constraint -> {
			String reason = ErrorField.resolveReason(constraint.descriptor(), null);
			assertThat(reason).as(constraint.toString()).isNotEqualTo(ErrorField.GENERIC_REASON);
			assertThat(HANGUL.matcher(reason).find()).as(constraint + " 한국어 사유").isTrue();
		});
	}

	@Test
	@DisplayName("Pattern·AssertTrue는 허용 형식을 적은 한국어 DTO 문구가 있고 표준 제약은 쓰이지 않는 DTO 문구를 두지 않는다")
	void onlyPatternAndAssertTrueCarryDtoMessages() {
		assertThat(requestConstraints()).allSatisfy(constraint -> {
			String template = constraint.descriptor().getMessageTemplate();
			Class<?> type = constraint.descriptor().getAnnotation().annotationType();
			if (DTO_WORDED_CONSTRAINTS.contains(type)) {
				assertThat(template).as(constraint.toString()).doesNotContain("{");
				assertThat(HANGUL.matcher(template).find()).as(constraint + " 한국어 문구").isTrue();
			} else if (type.getPackageName().equals("jakarta.validation.constraints")) {
				assertThat(template).as(constraint + " 쓰이지 않는 문구").startsWith("{jakarta.validation.constraints.");
			}
		});
	}

	@Test
	@DisplayName("어떤 제약 문구도 거절 값을 끼워 넣지 않는다")
	void noMessageReferencesTheRejectedValue() {
		assertThat(requestConstraints()).allSatisfy(constraint -> assertThat(constraint.descriptor()
			.getMessageTemplate()).as(constraint.toString()).doesNotContain("validatedValue"));
	}

	private static List<Constraint> requestConstraints() {
		List<Constraint> constraints = new ArrayList<>();
		for (Class<?> type : requestTypes()) {
			BeanDescriptor bean = VALIDATOR_FACTORY.getValidator().getConstraintsForClass(type);
			bean.getConstraintDescriptors().forEach(descriptor -> constraints.add(
				new Constraint(type, "(class)", descriptor)));
			for (PropertyDescriptor property : bean.getConstrainedProperties()) {
				property.getConstraintDescriptors().forEach(descriptor -> constraints.add(
					new Constraint(type, property.getPropertyName(), descriptor)));
				containerElementConstraints(property.getConstrainedContainerElementTypes()).forEach(
					descriptor -> constraints.add(new Constraint(type, property.getPropertyName() + "[]", descriptor)));
			}
		}
		return constraints;
	}

	private static Stream<ConstraintDescriptor<?>> containerElementConstraints(
		Set<ContainerElementTypeDescriptor> elements) {
		return elements.stream().flatMap(element -> Stream.concat(element.getConstraintDescriptors().stream(),
			containerElementConstraints(element.getConstrainedContainerElementTypes())));
	}

	/** 컨트롤러 request 패키지의 클래스(요청 DTO와 그 중첩 레코드) */
	private static List<Class<?>> requestTypes() {
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
			@Override
			protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
				return definition.getMetadata().isIndependent();
			}
		};
		scanner.addIncludeFilter((reader, factory) -> ClassUtils.getPackageName(
			reader.getClassMetadata().getClassName()).endsWith(".request"));
		return scanner.findCandidateComponents(CONTROLLER_PACKAGE).stream()
			.<Class<?>>map(definition -> ClassUtils.resolveClassName(definition.getBeanClassName(), null))
			.toList();
	}

	private record Constraint(Class<?> owner, String property, ConstraintDescriptor<?> descriptor) {

		@Override
		public String toString() {
			return owner.getName() + "." + property + " @"
				+ descriptor.getAnnotation().annotationType().getSimpleName();
		}
	}
}
