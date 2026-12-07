package kr.kro.airbob.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Tags;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.testcontainers.containers.GenericContainer;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;

import kr.kro.airbob.ContextTest;

/**
 * 테스트 분류 규칙이 잡아야 할 클래스를 잡고 허용할 클래스는 통과시키는지 확인
 * 아래 픽스처는 일부러 규칙을 어기므로 {@link TestClassificationRulesTest}는 이 클래스를 제외
 * 픽스처에는 테스트 메서드가 없어 JUnit이 실행하지 않고, 인스턴스도 만들지 않아 컨텍스트나 컨테이너도 띄우지 않음
 * 대상이 없는 규칙은 실패하므로 통과 확인에는 규칙에 걸리는 클래스를 함께 넘김
 */
class TestClassificationRulesFixtureTest {

	@Test
	@DisplayName("ContextTest를 상속하지 않은 @SpringBootTest를 잡고, 상속한 것과 문서 테스트는 통과시킨다")
	void springBootTestRuleRequiresContextTest() {
		ArchRule rule = TestClassificationRulesTest.springBootTestsExtendContextTestIn(
			DescribedPredicate.alwaysTrue());

		assertThat(hasViolation(rule, StandaloneBootChecks.class)).isTrue();
		assertThat(hasViolation(rule, InheritedBootChecks.class, DocumentedBootChecks.class, ContextTest.class))
			.isFalse();
	}

	@Test
	@DisplayName("검사하는 슬라이스마다 context 태그가 없으면 잡는다")
	void contextTagRuleCatchesEverySliceItChecks() {
		ArchRule rule = contextTagRule();

		assertThat(hasViolation(rule, StandaloneBootChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedRepositoryChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedJdbcChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedJsonChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedSpringConfigChecks.class)).isTrue();
	}

	@Test
	@DisplayName("코드에서 직접 띄우는 스프링 컨텍스트와 Testcontainers 컨테이너에 context 태그가 없으면 잡는다")
	void contextTagRuleCatchesContextsAndContainersStartedInCode() {
		ArchRule rule = contextTagRule();

		assertThat(hasViolation(rule, UntaggedRunnerChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedContextChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedContainerChecks.class)).isTrue();
	}

	@Test
	@DisplayName("직접·컨테이너·상속·감싸는 클래스로 단 태그와 문서 테스트는 통과시킨다")
	void contextTagRuleReadsTagsLikeJUnit() {
		assertThat(hasViolation(contextTagRule(), TaggedRepositoryChecks.class, MultiTaggedJsonChecks.class,
			InheritedBootChecks.class, ContextTest.class, DocumentedBootChecks.class, TaggedRunnerChecks.class,
			TaggedContainerChecks.class, TaggedContainerChecks.Inner.class)).isFalse();
	}

	@Test
	@DisplayName("@SpringBootTest를 붙인 합성 어노테이션 선언은 두 규칙 모두 대상으로 삼지 않는다")
	void rulesLeaveOutComposedAnnotationDeclarations() {
		ArchRule inheritance = TestClassificationRulesTest.springBootTestsExtendContextTestIn(
			DescribedPredicate.alwaysTrue());

		assertThat(hasViolation(inheritance, SharedBootTest.class, InheritedBootChecks.class, ContextTest.class))
			.isFalse();
		assertThat(hasViolation(contextTagRule(), SharedBootTest.class, TaggedRepositoryChecks.class)).isFalse();
	}

	private static ArchRule contextTagRule() {
		return TestClassificationRulesTest.contextTestsAreTaggedContextIn(DescribedPredicate.alwaysTrue());
	}

	private static boolean hasViolation(ArchRule rule, Class<?>... fixtures) {
		return rule.evaluate(new ClassFileImporter().importClasses(fixtures)).hasViolation();
	}

	@SpringBootTest
	static class StandaloneBootChecks {}

	/** 자기 @SpringBootTest 설정을 두고 ContextTest를 상속, 태그는 상속으로 받음 */
	@SpringBootTest(properties = "fixture=true")
	static class InheritedBootChecks extends ContextTest {}

	@SpringBootTest
	@Tag("restdocs")
	static class DocumentedBootChecks {}

	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@SpringBootTest
	@interface SharedBootTest{}

	@DataJpaTest
	static class UntaggedRepositoryChecks {}

	@JdbcTest
	static class UntaggedJdbcChecks {}

	@JsonTest
	static class UntaggedJsonChecks {}

	@SpringJUnitConfig
	static class UntaggedSpringConfigChecks {}

	@DataJpaTest
	@Tag("context")
	static class TaggedRepositoryChecks {}

	@JsonTest
	@Tags({@Tag("slow"), @Tag("context")})
	static class MultiTaggedJsonChecks {}

	static class UntaggedRunnerChecks {
		private final ApplicationContextRunner runner = new ApplicationContextRunner();
	}

	static class UntaggedContextChecks {
		private AnnotationConfigApplicationContext context;
	}

	static class UntaggedContainerChecks {
		private GenericContainer<?> redis;
	}

	@Tag("context")
	static class TaggedRunnerChecks {
		private final ApplicationContextRunner runner = new ApplicationContextRunner();
	}

	@Tag("context")
	static class TaggedContainerChecks {
		/** 감싸는 클래스의 태그를 받는 내부 클래스(Nested 클래스처럼) */
		class Inner {
			private GenericContainer<?> redis;
		}
	}
}
