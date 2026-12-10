package kr.kro.airbob.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.mock;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.platform.commons.support.AnnotationSupport;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestContextAnnotationUtils;

import kr.kro.airbob.ContainerContextTest;

/**
 * 공유 컨테이너를 띄우지 않는 정리 확장 시험(목 객체와 어노테이션만 사용)
 * 클래스 리터럴로는 SharedContainers 초기화가 일어나지 않고, PER_CLASS 거부는 정리 전에 실패
 */
@DisplayName("공유 컨테이너 정리 확장은 컨텍스트보다 먼저 돈다")
class SharedContainersCleanupExtensionTest {

	@Test
	@DisplayName("PER_CLASS 테스트 인스턴스는 컨텍스트가 정리보다 먼저 떠 바로 실패한다")
	void rejectsPerClassLifecycle() {
		ExtensionContext context = mock(ExtensionContext.class);
		given(context.getTestInstanceLifecycle()).willReturn(Optional.of(TestInstance.Lifecycle.PER_CLASS));

		assertThatThrownBy(() -> new SharedContainers.CleanupExtension().beforeAll(context))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("PER_CLASS");
	}

	@Test
	@DisplayName("JUnit 병렬 실행이 켜져 있으면 다른 클래스의 데이터를 지울 수 있어 바로 실패한다")
	void rejectsParallelExecution() {
		ExtensionContext context = mock(ExtensionContext.class);
		given(context.getTestInstanceLifecycle()).willReturn(Optional.of(TestInstance.Lifecycle.PER_METHOD));
		given(context.getConfigurationParameter("junit.jupiter.execution.parallel.enabled"))
			.willReturn(Optional.of("true"));

		assertThatThrownBy(() -> new SharedContainers.CleanupExtension().beforeAll(context))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("parallel");
	}

	@Test
	@DisplayName("ContainerContextTest와 @ContainerDataJpaTest는 속성 초기화기와 정리 확장을 등록한다")
	void registersInitializerAndCleanupOnBothEntryPoints() {
		for (Class<?> entryPoint : List.of(ContainerContextTest.class, ContainerDataJpaTest.class)) {
			assertThat(AnnotationSupport.findRepeatableAnnotations(entryPoint, ExtendWith.class).stream()
				.flatMap(extendWith -> List.of(extendWith.value()).stream()))
				.as(entryPoint.getSimpleName())
				.contains(SharedContainers.CleanupExtension.class);
			assertThat(
				AnnotatedElementUtils.findMergedAnnotation(entryPoint, ContextConfiguration.class).initializers())
				.as(entryPoint.getSimpleName())
				.contains(SharedContainers.PropertiesInitializer.class);
		}
	}

	@Test
	@DisplayName("ContainerContextTest와 @ContainerDataJpaTest를 쓰는 테스트는 클래스가 끝나면 컨텍스트를 닫는다")
	void closesContextAfterEachClassOnBothEntryPoints() {
		for (Class<?> testClass : List.of(ContextEntryPointUser.class, DataJpaEntryPointUser.class)) {
			DirtiesContext dirtiesContext = TestContextAnnotationUtils.findMergedAnnotation(testClass,
				DirtiesContext.class);

			assertThat(dirtiesContext).as(testClass.getSimpleName()).isNotNull();
			assertThat(dirtiesContext.classMode()).as(testClass.getSimpleName())
				.isEqualTo(DirtiesContext.ClassMode.AFTER_CLASS);
		}
	}

	/** 진입점을 쓰는 테스트처럼 스프링이 어노테이션을 찾는 대상, 테스트 메서드가 없어 실행되지 않음 */
	static class ContextEntryPointUser extends ContainerContextTest {}

	@ContainerDataJpaTest
	static class DataJpaEntryPointUser {}
}
