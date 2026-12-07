package kr.kro.airbob.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Tags;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.SpringBootTest;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;

import kr.kro.airbob.ContextTest;

/**
 * 테스트 분류 규칙이 잡아야 할 클래스를 잡고 허용할 클래스는 통과시키는지 확인
 * 아래 픽스처는 일부러 규칙을 어기므로 {@link TestClassificationRulesTest}는 이 클래스를 제외
 * 픽스처에는 테스트 메서드가 없어 JUnit이 실행하지 않고 스프링 컨텍스트도 띄우지 않음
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
	@DisplayName("context 태그가 없는 슬라이스 테스트를 잡고, 직접·컨테이너·상속으로 단 태그와 문서 테스트는 통과시킨다")
	void contextTagRuleReadsTagsLikeJUnit() {
		ArchRule rule = TestClassificationRulesTest.springContextTestsAreTaggedContextIn(
			DescribedPredicate.alwaysTrue());

		assertThat(hasViolation(rule, UntaggedRepositoryChecks.class)).isTrue();
		assertThat(hasViolation(rule, StandaloneBootChecks.class)).isTrue();
		assertThat(hasViolation(rule, TaggedRepositoryChecks.class, MultiTaggedJsonChecks.class,
			InheritedBootChecks.class, DocumentedBootChecks.class, ContextTest.class)).isFalse();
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

	@DataJpaTest
	static class UntaggedRepositoryChecks {}

	@DataJpaTest
	@Tag("context")
	static class TaggedRepositoryChecks {}

	@JsonTest
	@Tags({@Tag("slow"), @Tag("context")})
	static class MultiTaggedJsonChecks {}
}
