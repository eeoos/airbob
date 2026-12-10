package kr.kro.airbob.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Tags;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.data.redis.test.autoconfigure.DataRedisTest;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.testcontainers.containers.GenericContainer;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.testsupport.SharedContainers;
import kr.kro.airbob.testsupport.SharedElasticsearch;

/**
 * 테스트 분류 규칙이 잡아야 할 클래스를 잡고 허용할 클래스는 통과시키는지 확인
 * 아래 픽스처는 일부러 규칙을 어기므로 {@link TestClassificationRulesTest}는 이 클래스를 제외
 * 픽스처는 인스턴스를 만들지 않아 컨텍스트나 컨테이너를 띄우지 않음
 * 테스트 메서드가 있는 픽스처는 private 클래스 안에 두어 JUnit이 실행하지 않음
 * 대상이 없는 규칙은 실패하므로 통과 확인에는 규칙에 걸리는 클래스를 함께 넘김
 */
class TestClassificationRulesFixtureTest {

	@Test
	@DisplayName("ContextTest를 상속하지 않은 @SpringBootTest를 잡고, 상속한 것과 문서 테스트는 통과시킨다")
	void requiresContextTestForSpringBootTests() {
		ArchRule rule = inheritanceRule();

		assertThat(hasViolation(rule, StandaloneBootChecks.class)).isTrue();
		assertThat(hasViolation(rule, InheritedBootChecks.class, DocumentedBootChecks.class, ContextTest.class))
			.isFalse();
	}

	@Test
	@DisplayName("검사하는 슬라이스마다 context 태그가 없으면 잡는다")
	void reportsEveryCheckedSliceWithoutTheContextTag() {
		ArchRule rule = contextTagRule();

		assertThat(hasViolation(rule, StandaloneBootChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedRepositoryChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedJdbcChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedJsonChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedWebChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedRedisChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedSpringConfigChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedWebConfigChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedContextConfigurationChecks.class)).isTrue();
	}

	@Test
	@DisplayName("코드에서 직접 띄우는 스프링 컨텍스트와 Testcontainers 컨테이너에 context 태그가 없으면 잡는다")
	void reportsContextsAndContainersStartedInCode() {
		ArchRule rule = contextTagRule();

		assertThat(hasViolation(rule, UntaggedRunnerChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedWebRunnerChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedContextChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedExtensionChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedContainerChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedSharedDatabaseChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedSharedCleanupChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedSharedElasticsearchChecks.class)).isTrue();
		assertThat(hasViolation(rule, UntaggedElasticsearchCleanupChecks.class)).isTrue();
		// 규칙이 고르지 않는 클래스만으로는 평가가 비므로 태그를 단 사례와 함께 확인
		assertThat(hasViolation(rule, SharedExtensionOnlyChecks.class, SharedDatabaseHolderChecks.class,
			ElasticsearchExtensionOnlyChecks.class, TaggedRunnerChecks.class)).isFalse();
	}

	@Test
	@DisplayName("직접·컨테이너·상속으로 단 태그와 문서 테스트는 통과시킨다")
	void readsContextTagsLikeJUnit() {
		assertThat(hasViolation(contextTagRule(), TaggedRepositoryChecks.class, MultiTaggedJsonChecks.class,
			InheritedBootChecks.class, ContextTest.class, DocumentedBootChecks.class, TaggedRunnerChecks.class))
			.isFalse();
	}

	@Test
	@DisplayName("감싸는 클래스의 태그는 JUnit처럼 @Nested와 테스트를 실행하지 않는 중첩 클래스에만 적용한다")
	void followsEnclosingTagsOnlyWhereJUnitDoes() {
		ArchRule rule = contextTagRule();

		assertThat(hasViolation(rule, TaggedOuterTest.StaticSliceTest.class, TaggedOuterTest.class)).isTrue();
		assertThat(hasViolation(rule, TaggedOuterTest.NestedSliceTest.class, TaggedOuterTest.ContainerHelper.class,
			TaggedOuterTest.class)).isFalse();
	}

	@Test
	@DisplayName("합성 어노테이션 선언은 빼고, 그 어노테이션을 쓰는 테스트는 두 규칙 모두 검사한다")
	void checksComposedAnnotationUsersInsteadOfTheirDeclarations() {
		assertThat(hasViolation(inheritanceRule(), ComposedUserChecks.class, SharedBootTest.class)).isTrue();
		assertThat(hasViolation(contextTagRule(), ComposedUserChecks.class, SharedBootTest.class)).isTrue();
		assertThat(hasViolation(inheritanceRule(), ComposedContextChecks.class, SharedBootTest.class,
			ContextTest.class)).isFalse();
		assertThat(hasViolation(contextTagRule(), ComposedContextChecks.class, SharedBootTest.class,
			ContextTest.class)).isFalse();
	}

	private static ArchRule inheritanceRule() {
		return TestClassificationRulesTest.springBootTestsExtendContextTestIn(DescribedPredicate.alwaysTrue());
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

	/** 공통 설정을 담은 합성 어노테이션 */
	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@SpringBootTest
	@interface SharedBootTest{}

	@SharedBootTest
	static class ComposedUserChecks {}

	@SharedBootTest
	static class ComposedContextChecks extends ContextTest {}

	@DataJpaTest
	static class UntaggedRepositoryChecks {}

	@JdbcTest
	static class UntaggedJdbcChecks {}

	@JsonTest
	static class UntaggedJsonChecks {}

	@WebMvcTest
	static class UntaggedWebChecks {}

	@DataRedisTest
	static class UntaggedRedisChecks {}

	@SpringJUnitConfig
	static class UntaggedSpringConfigChecks {}

	@SpringJUnitWebConfig
	static class UntaggedWebConfigChecks {}

	/** SpringExtension과 함께 쓰는 컨텍스트 설정 */
	@ContextConfiguration
	static class UntaggedContextConfigurationChecks {}

	@DataJpaTest
	@Tag("context")
	static class TaggedRepositoryChecks {}

	@JsonTest
	@Tags({@Tag("slow"), @Tag("context")})
	static class MultiTaggedJsonChecks {}

	static class UntaggedRunnerChecks {
		private final ApplicationContextRunner runner = new ApplicationContextRunner();
	}

	static class UntaggedWebRunnerChecks {
		private final WebApplicationContextRunner runner = new WebApplicationContextRunner();
	}

	static class UntaggedContextChecks {
		private AnnotationConfigApplicationContext context;
	}

	/** 컨텍스트 설정 없이 SpringExtension만 등록해도 정적 중첩 설정 클래스로 컨텍스트를 띄움 */
	@ExtendWith(SpringExtension.class)
	static class UntaggedExtensionChecks {}

	static class UntaggedContainerChecks {
		private GenericContainer<?> redis;
	}

	/** 공유 MySQL 안의 새 데이터베이스만 쓰고 org.testcontainers는 직접 쓰지 않는 테스트(마이그레이션 검증 등) */
	static class UntaggedSharedDatabaseChecks {
		private final SharedContainers.Database database = SharedContainers.createDatabase("fixture");
	}

	/** 정리 확장만 등록해도 클래스 시작 전 정리에서 공유 컨테이너를 띄움 */
	@ExtendWith(SharedContainers.CleanupExtension.class)
	static class UntaggedSharedCleanupChecks {}

	/** 공유 컨테이너의 중첩 확장을 등록하지 않고 클래스로만 참조해 컨테이너를 띄우지 않는 단위 시험 */
	static class SharedExtensionOnlyChecks {
		private final Class<?> extension = SharedContainers.CleanupExtension.class;
	}

	/** 공유 ES 주소만 쓰고 org.testcontainers는 직접 쓰지 않는 ES 테스트 */
	static class UntaggedSharedElasticsearchChecks {
		private final String uri = SharedElasticsearch.uri();
	}

	/** ES 정리 확장만 등록해도 클래스 시작 전 정리에서 공유 ES를 띄움 */
	@ExtendWith(SharedElasticsearch.CleanupExtension.class)
	static class UntaggedElasticsearchCleanupChecks {}

	/** ES 정리 확장을 등록하지 않고 클래스로만 참조해 컨테이너를 띄우지 않는 단위 시험 */
	static class ElasticsearchExtensionOnlyChecks {
		private final Class<?> extension = SharedElasticsearch.CleanupExtension.class;
	}

	/** 만들어진 Database를 받기만 하고 createDatabase를 부르지 않아 컨테이너를 띄우지 않는 도우미 */
	static class SharedDatabaseHolderChecks {
		private final SharedContainers.Database database;

		SharedDatabaseHolderChecks(SharedContainers.Database database) {
			this.database = database;
		}
	}

	@Tag("context")
	static class TaggedRunnerChecks {
		private final ApplicationContextRunner runner = new ApplicationContextRunner();
	}

	/** private이라 JUnit이 실행하지 않음, 안의 테스트 메서드는 규칙이 테스트 클래스로 알아보게 하는 용도 */
	@Tag("context")
	private static class TaggedOuterTest {

		/** JUnit이 따로 실행하는 정적 중첩 테스트라 바깥 태그를 받지 않음 */
		@JsonTest
		private static class StaticSliceTest {
			@Test
			void runs() {}
		}

		/** JUnit이 바깥 태그를 물려주는 @Nested 테스트 */
		@Nested
		@JsonTest
		class NestedSliceTest {
			@Test
			void runs() {}
		}

		/** 테스트를 실행하지 않고 바깥 테스트가 쓰는 도우미라 바깥 태그를 따름 */
		static class ContainerHelper {
			private GenericContainer<?> redis;
		}
	}
}
