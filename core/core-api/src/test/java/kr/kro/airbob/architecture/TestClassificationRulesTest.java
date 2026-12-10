package kr.kro.airbob.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.platform.commons.support.AnnotationSupport;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.CacheMode;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.testsupport.SharedContainers;
import kr.kro.airbob.testsupport.SharedElasticsearch;

/**
 * core-api 테스트 분류 규칙, 상세는 docs/development/coding-convention.md("테스트")
 * 스프링 컨텍스트나 Testcontainers 컨테이너를 띄우는 테스트는 context 태그로 unitTest에서 빠지고 contextTest에서 실행
 * {@link TestClassificationRulesFixtureTest}의 위반 픽스처는 제외
 */
@AnalyzeClasses(packages = ArchitectureSlices.ROOT_PACKAGE, importOptions = ImportOption.OnlyIncludeTests.class,
	// 이 클래스가 끝나면 가져온 클래스를 해제, 기본값은 테스트 JVM 전체에서 유지
	cacheMode = CacheMode.PER_CLASS)
class TestClassificationRulesTest {

	static final String CONTEXT_TAG = "context";
	/** REST Docs 문서 테스트는 restDocsTest가 따로 실행 */
	private static final String REST_DOCS_TAG = "restdocs";
	private static final String SPRING_BOOT_TEST = "org.springframework.boot.test.context.SpringBootTest";
	/** 스프링 테스트 컨텍스트를 띄우는 어노테이션(이 저장소가 쓰는 슬라이스와 자주 쓰는 슬라이스) */
	private static final Set<String> SPRING_CONTEXT_TESTS = Set.of(
		SPRING_BOOT_TEST,
		"org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest",
		"org.springframework.boot.jdbc.test.autoconfigure.JdbcTest",
		"org.springframework.boot.test.autoconfigure.json.JsonTest",
		"org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest",
		"org.springframework.boot.data.redis.test.autoconfigure.DataRedisTest",
		"org.springframework.test.context.junit.jupiter.SpringJUnitConfig",
		"org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig",
		"org.springframework.test.context.ContextConfiguration");
	/** 테스트 코드가 직접 스프링 컨텍스트를 띄우는 클래스 */
	private static final Set<String> CONTEXT_FACTORIES = Set.of(
		"org.springframework.boot.test.context.runner.ApplicationContextRunner",
		"org.springframework.boot.test.context.runner.WebApplicationContextRunner",
		"org.springframework.context.annotation.AnnotationConfigApplicationContext",
		// @ExtendWith(SpringExtension.class)의 인자도 ArchUnit이 의존으로 기록
		"org.springframework.test.context.junit.jupiter.SpringExtension");
	private static final String TESTCONTAINERS_PACKAGE = "org.testcontainers.";
	// 공유 컨테이너를 정적 초기화로 띄우는 바깥 클래스(MySQL·Redis, Elasticsearch)
	// createDatabase나 공유 ES 주소만 쓰는 테스트는 org.testcontainers를 직접 쓰지 않음
	// 중첩 클래스(정리 확장, 초기화기, Database)만 참조하는 것은 컨테이너를 띄우지 않아 제외(SharedContainersCleanupExtensionTest)
	// 정리 확장은 @ExtendWith로 등록했을 때만 클래스 시작 전 정리에서 바깥 클래스를 초기화하므로 따로 확인
	private static final Set<String> SHARED_CONTAINER_HOLDERS = Set.of(
		"kr.kro.airbob.testsupport.SharedContainers",
		"kr.kro.airbob.testsupport.SharedElasticsearch");
	private static final Set<Class<?>> SHARED_CLEANUP_EXTENSIONS = Set.of(
		SharedContainers.CleanupExtension.class,
		SharedElasticsearch.CleanupExtension.class);
	private static final String NESTED = "org.junit.jupiter.api.Nested";
	/** 테스트 메서드 어노테이션(TestNamingRulesTest와 같은 목록) */
	private static final Set<String> TEST_ANNOTATIONS = Set.of(
		"org.junit.jupiter.api.Test",
		"org.junit.jupiter.api.RepeatedTest",
		"org.junit.jupiter.api.TestFactory",
		"org.junit.jupiter.api.TestTemplate",
		"org.junit.jupiter.params.ParameterizedTest");

	@ArchTest
	static final ArchRule springBootTestsExtendContextTest = springBootTestsExtendContextTestIn(
		notClassificationFixtures());

	@ArchTest
	static final ArchRule contextTestsAreTaggedContext = contextTestsAreTaggedContextIn(notClassificationFixtures());

	/** 공통 설정을 담은 합성 어노테이션 선언은 제외, 그것을 쓰는 테스트가 대상 */
	static ArchRule springBootTestsExtendContextTestIn(DescribedPredicate<? super JavaClass> scope) {
		return classes()
			.that(DescribedPredicate.describe("use @SpringBootTest directly or through a composed annotation",
				javaClass -> isAnnotatedOrMetaAnnotatedWith(javaClass, SPRING_BOOT_TEST)))
			.and().areNotAnnotations().and(notRestDocs()).and(scope)
			.should().beAssignableTo(ContextTest.class)
			.as("@SpringBootTest classes outside REST Docs tests should extend ContextTest");
	}

	static ArchRule contextTestsAreTaggedContextIn(DescribedPredicate<? super JavaClass> scope) {
		return classes()
			.that(startSpringContextsOrContainers()).and().areNotAnnotations().and(notRestDocs()).and(scope)
			.should(beTagged(CONTEXT_TAG))
			.as("classes that start a Spring context or a Testcontainers container should be tagged " + CONTEXT_TAG);
	}

	/**
	 * 스프링 테스트 어노테이션, 컨텍스트를 직접 만드는 클래스, Testcontainers나 공유 컨테이너 중 하나를 쓰는 클래스
	 * 공유 컨테이너 정리 확장을 등록한 클래스도 포함
	 */
	private static DescribedPredicate<JavaClass> startSpringContextsOrContainers() {
		return DescribedPredicate.describe("start a Spring context or a Testcontainers container",
			javaClass -> SPRING_CONTEXT_TESTS.stream().anyMatch(name -> isAnnotatedOrMetaAnnotatedWith(javaClass, name))
				|| javaClass.getDirectDependenciesFromSelf().stream()
					.map(dependency -> dependency.getTargetClass().getName())
					.anyMatch(name -> CONTEXT_FACTORIES.contains(name) || name.startsWith(TESTCONTAINERS_PACKAGE)
						|| SHARED_CONTAINER_HOLDERS.contains(name))
				|| registersSharedCleanup(javaClass));
	}

	/**
	 * JUnit과 같은 방식으로 찾은 @ExtendWith(합성 어노테이션, 상위 클래스, Extensions 컨테이너 포함)에 정리 확장이 있는지
	 * 클래스 리터럴로만 참조하는 것은 등록이 아니라 제외
	 */
	private static boolean registersSharedCleanup(JavaClass javaClass) {
		return AnnotationSupport.findRepeatableAnnotations(javaClass.reflect(), ExtendWith.class).stream()
			.flatMap(extendWith -> Arrays.stream(extendWith.value()))
			.anyMatch(SHARED_CLEANUP_EXTENSIONS::contains);
	}

	/** 합성 어노테이션은 테스트 소스에 있어 ArchUnit이 그 어노테이션까지 읽음 */
	private static boolean isAnnotatedOrMetaAnnotatedWith(JavaClass javaClass, String annotation) {
		return javaClass.isAnnotatedWith(annotation) || javaClass.isMetaAnnotatedWith(annotation);
	}

	private static DescribedPredicate<JavaClass> notRestDocs() {
		return DescribedPredicate.describe("are not REST Docs tests",
			javaClass -> !tagsOf(javaClass).contains(REST_DOCS_TAG));
	}

	private static ArchCondition<JavaClass> beTagged(String tag) {
		return new ArchCondition<>("be tagged " + tag) {
			@Override
			public void check(JavaClass javaClass, ConditionEvents events) {
				boolean tagged = tagsOf(javaClass).contains(tag);
				events.add(new SimpleConditionEvent(javaClass, tagged, javaClass.getName()
					+ (tagged ? " is tagged " : " starts a Spring context or a container but is not tagged ") + tag));
			}
		};
	}

	/**
	 * JUnit과 같은 방식으로 읽은 태그
	 * 상위 클래스가 단 태그(Tag 어노테이션은 상속됨)와 Tags 컨테이너까지 포함
	 * 감싸는 클래스의 태그는 JUnit처럼 Nested 클래스만 받고, 따로 실행되는 정적 중첩 테스트 클래스는 받지 않음
	 * 테스트를 실행하지 않는 중첩 클래스(익명 컨테이너 클래스, 설정 도우미)는 감싸는 테스트가 실행할 때 쓰이므로 그 태그를 따름
	 * 라이브러리 클래스는 가져오지 않으므로(archunit.properties) 테스트 클래스패스의 클래스를 직접 읽음
	 */
	static Set<String> tagsOf(JavaClass javaClass) {
		Set<String> tags = new HashSet<>();
		AnnotationSupport.findRepeatableAnnotations(javaClass.reflect(), Tag.class)
			.forEach(tag -> tags.add(tag.value()));
		Optional<JavaClass> enclosing = javaClass.getEnclosingClass();
		if (enclosing.isPresent() && (javaClass.isAnnotatedWith(NESTED) || !runsTests(javaClass))) {
			tags.addAll(tagsOf(enclosing.get()));
		}
		return tags;
	}

	private static boolean runsTests(JavaClass javaClass) {
		return javaClass.getAllMethods().stream()
			.anyMatch(method -> TEST_ANNOTATIONS.stream().anyMatch(method::isAnnotatedWith));
	}

	private static DescribedPredicate<JavaClass> notClassificationFixtures() {
		return DescribedPredicate.describe("are not test classification rule fixtures", javaClass -> !NamingRulesTest
			.topLevelOf(javaClass).getName().equals(TestClassificationRulesFixtureTest.class.getName()));
	}
}
