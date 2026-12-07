package kr.kro.airbob.architecture;

import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.CacheMode;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

/**
 * 애플리케이션 코드의 이름 규칙, 상세는 docs/development/coding-convention.md("이름")
 * {@link NamingRulesFixtureTest}는 자체 조건을 가진 규칙이 잡아야 할 이름을 잡는지 확인
 * 패키지 범위를 가진 규칙은 픽스처가 자기 패키지를 쓰도록 패키지를 인자로 받음
 * 테스트 코드는 {@link TestNamingRulesTest}, 테스트 메서드 이름은 Spotless lint(build.gradle)가 검사
 */
@AnalyzeClasses(packages = ArchitectureSlices.ROOT_PACKAGE, importOptions = ImportOption.DoNotIncludeTests.class,
	// 이 클래스가 끝나면 가져온 클래스를 해제, 기본값은 테스트 JVM 전체에서 유지
	cacheMode = CacheMode.PER_CLASS)
class NamingRulesTest {

	static final String CORE_DOMAIN = "kr.kro.airbob.core.domain..";

	private static final String OPTIONAL = "java.util.Optional";
	private static final Set<String> BOOLEANS = Set.of("boolean", "java.lang.Boolean");
	private static final String GET_MAPPING = "org.springframework.web.bind.annotation.GetMapping";
	private static final String INTEGRATION_EVENT = "kr.kro.airbob.core.support.messaging.event.IntegrationEvent";
	// 템플릿처럼 컨트롤러 요청·응답 DTO만 *RequestDto·*ResponseDto로 짓는 패키지
	private static final String CONTROLLER_REQUEST_PACKAGES = "kr.kro.airbob.core.api.controller..request..";
	private static final String CONTROLLER_RESPONSE_PACKAGES = "kr.kro.airbob.core.api.controller..response..";

	/**
	 * get 외의 조회 동사
	 * Business 계층의 @Service 메서드는 이름만으로 조회인지 알 수 없어 이 목록으로 검사하고, 그 밖의 동사는 리뷰가 확인
	 * 컨트롤러의 @GetMapping 메서드는 get 시작을 직접 검사
	 */
	private static final String QUERY_VERBS_OTHER_THAN_GET = "(find|read|search|list|load|fetch|retrieve|query|select|lookup)([A-Z0-9].*)?";
	/** 대문자 3개 연속, 대문자로 쓴 약어(HTTPClient, getURL, mySQLContainer) */
	private static final Pattern CAPITALIZED_ABBREVIATION = Pattern.compile("[A-Z]{3,}");
	/**
	 * 상수(대문자로 쓴 static final 필드, 예: MAX_URL_LENGTH, enum 상수)는 제외
	 * 테스트 컨테이너처럼 카멜 표기로 쓴 static final 필드와 static final이 아닌 필드는 검사
	 */
	private static final Pattern CONSTANT_NAME = Pattern.compile("[A-Z][A-Z0-9_]*");

	@ArchTest
	static final ArchRule readerMethods = readerMethodsIn(CORE_DOMAIN);

	@ArchTest
	static final ArchRule queriesUseGet = queriesUseGetIn(CORE_DOMAIN);

	@ArchTest
	static final ArchRule getEndpointsStartWithGet = methods()
		.that().areAnnotatedWith(GET_MAPPING)
		.should().haveNameMatching("get([A-Z0-9].*)?")
		.as("@GetMapping methods should be named get...");

	@ArchTest
	static final ArchRule componentsHaveSpecificNames = componentsHaveSpecificNamesIn(CORE_DOMAIN);

	@ArchTest
	static final ArchRule configurationNaming = classes()
		.that().areAnnotatedWith(Configuration.class)
		.should().haveSimpleNameEndingWith("Configuration")
		.as("@Configuration classes should be named *Configuration");

	@ArchTest
	static final ArchRule noDtoSuffix = noClasses()
		.that().resideOutsideOfPackages(CONTROLLER_REQUEST_PACKAGES, CONTROLLER_RESPONSE_PACKAGES)
		.should().haveSimpleNameEndingWith("Dto").orShould().haveSimpleNameEndingWith("DTO")
		.as("classes outside controller request and response packages should not be named *Dto; "
			+ "name the role (Request, Response, Condition, ...)");

	@ArchTest
	static final ArchRule controllerNaming = classes()
		.that().areAnnotatedWith(RestController.class)
		.should().haveSimpleNameEndingWith("Controller")
		.as("@RestController classes should be named *Controller");

	@ArchTest
	static final ArchRule schedulerNaming = classes()
		.that(DescribedPredicate.describe("declare @Scheduled methods", ArchitectureSlices::isScheduler))
		.should().haveSimpleNameEndingWith("Scheduler")
		.as("classes with @Scheduled methods should be named *Scheduler");

	@ArchTest
	static final ArchRule listenerNaming = classes()
		.that(DescribedPredicate.describe("are Kafka listeners", ArchitectureSlices::isKafkaListener))
		.should().haveSimpleNameEndingWith("Listener")
		.as("@KafkaListener classes should be named *Listener");

	@ArchTest
	static final ArchRule exceptionNaming = classes()
		.that(areExceptions()).and().areNotAnonymousClasses()
		.should().haveSimpleNameEndingWith("Exception")
		.as("exceptions should be named *Exception");

	@ArchTest
	static final ArchRule requestNaming = classes()
		.that().resideInAPackage(CONTROLLER_REQUEST_PACKAGES).and().areTopLevelClasses()
		.should().haveSimpleNameEndingWith("RequestDto")
		.as("top-level classes in controller request packages should be named *RequestDto");

	@ArchTest
	static final ArchRule responseNaming = classes()
		.that().resideInAPackage(CONTROLLER_RESPONSE_PACKAGES).and().areTopLevelClasses()
		.should().haveSimpleNameEndingWith("ResponseDto")
		.as("top-level classes in controller response packages should be named *ResponseDto");

	@ArchTest
	static final ArchRule otherResponseNaming = classes()
		.that().resideInAPackage("..response..").and().resideOutsideOfPackage(CONTROLLER_RESPONSE_PACKAGES)
		.and().areTopLevelClasses()
		.should().haveSimpleNameEndingWith("Response")
		.as("top-level classes in other response packages should be named *Response");

	@ArchTest
	static final ArchRule integrationEventNaming = classes()
		.that().implement(INTEGRATION_EVENT)
		.should().haveNameMatching(".*[.$][A-Z][A-Za-z0-9]*[a-z]V[1-9][0-9]*")
		.as("integration events should be named <subject><past participle>V<version>, such as "
			+ "AccommodationSearchRefreshRequestedV1");

	@ArchTest
	static final ArchRule abbreviations = abbreviationsIn(DescribedPredicate.alwaysTrue());

	/**
	 * 다른 클래스가 쓰는 Reader 메서드의 동사 규칙
	 * read는 반드시 있는 값이나 목록(void 아님), find는 Optional, 확인은 is·exists·has·count로 시작
	 * 클래스 안이나 테스트에서만 부르는 메서드(테스트 진입점, 테스트용 팩터리 등)는 Reader 어휘에서 제외
	 */
	static ArchRule readerMethodsIn(String domainPackage) {
		return methods()
			.that().areDeclaredInClassesThat().resideInAPackage(domainPackage)
			.and().areDeclaredInClassesThat().haveSimpleNameEndingWith("Reader")
			.and(areUsedOutsideTheirClass())
			.should(useAReaderVerbForTheirResult())
			.as("Reader methods used by other classes should use read (required value or list), find (Optional), "
				+ "is/exists/has (boolean), count or search");
	}

	static ArchRule queriesUseGetIn(String domainPackage) {
		return noMethods()
			.that().arePublic()
			.and().areDeclaredInClassesThat(JavaClass.Predicates.resideInAPackage(domainPackage)
				.and(annotatedWith(Service.class))
				.or(annotatedWith(RestController.class)))
			.should().haveNameMatching(QUERY_VERBS_OTHER_THAN_GET)
			.as("public @Service and @RestController methods should name queries with get");
	}

	static ArchRule componentsHaveSpecificNamesIn(String domainPackage) {
		return noClasses()
			.that().resideInAPackage(domainPackage).and().areAnnotatedWith(Component.class)
			.should().haveNameMatching(".*(Helper|Util|Utils|Common|Misc|Etc)")
			.as("@Component classes in core.domain should name their role, not Helper, Util(s), Common, Misc or Etc");
	}

	static ArchRule abbreviationsIn(DescribedPredicate<? super JavaClass> scope) {
		return classes()
			.that(DescribedPredicate.not(generatedQueryTypes())).and(scope)
			.should(spellAbbreviationsAsWords())
			.as("class, method and field names should capitalize only the first letter of an abbreviation "
				+ "(HttpApiUrl, not HTTPApiURL)");
	}

	private static DescribedPredicate<JavaMethod> areUsedOutsideTheirClass() {
		return DescribedPredicate.describe("are public or used by another class", method -> !method.getModifiers()
			.contains(JavaModifier.SYNTHETIC)
			&& (method.getModifiers().contains(JavaModifier.PUBLIC)
				|| method.getAccessesToSelf().stream()
					.anyMatch(access -> !isInside(access.getOriginOwner(), method.getOwner()))));
	}

	/** 클래스가 Reader 자신이거나 그 안에 중첩된 클래스(람다, Reader 안에 선언한 record 등)인지 여부 */
	private static boolean isInside(JavaClass javaClass, JavaClass owner) {
		Optional<JavaClass> current = Optional.of(javaClass);
		while (current.isPresent()) {
			if (current.get().equals(owner)) {
				return true;
			}
			current = current.get().getEnclosingClass();
		}
		return false;
	}

	private static ArchCondition<JavaMethod> useAReaderVerbForTheirResult() {
		return new ArchCondition<>("use a Reader verb that matches the result") {
			@Override
			public void check(JavaMethod method, ConditionEvents events) {
				String verb = method.getName().replaceFirst("^([a-z]+).*$", "$1");
				String result = method.getRawReturnType().getName();
				String problem = switch (verb) {
					case "read" -> result.equals(OPTIONAL) ? "read returns Optional; name it find"
						: result.equals("void") ? "read returns nothing" : null;
					case "find" -> result.equals(OPTIONAL) ? null : "find returns " + result + "; find is for Optional";
					case "is", "exists", "has" -> BOOLEANS.contains(result) ? null : verb + " returns " + result;
					case "count", "search" -> null;
					default -> "'" + verb + "' is not a Reader verb";
				};
				events.add(new SimpleConditionEvent(method, problem == null,
					method.getFullName() + (problem == null ? " uses a Reader verb" : ": " + problem)));
			}
		};
	}

	private static ArchCondition<JavaClass> spellAbbreviationsAsWords() {
		return new ArchCondition<>("not have three capitals in a row in their names") {
			@Override
			public void check(JavaClass javaClass, ConditionEvents events) {
				if (!javaClass.isAnonymousClass()) {
					report(javaClass, javaClass.getSimpleName(), javaClass.getName(), events);
				}
				for (JavaMethod method : javaClass.getMethods()) {
					if (!method.getModifiers().contains(JavaModifier.SYNTHETIC) && !method.getName().contains("$")) {
						report(method, method.getName(), method.getFullName(), events);
					}
				}
				for (JavaField field : javaClass.getFields()) {
					boolean constant = field.getModifiers().containsAll(Set.of(JavaModifier.STATIC, JavaModifier.FINAL))
						&& (CONSTANT_NAME.matcher(field.getName()).matches() || isSerialVersionUid(field));
					if (!constant && !field.getModifiers().contains(JavaModifier.SYNTHETIC)
						&& !field.getName().contains("$")) {
						report(field, field.getName(), field.getFullName(), events);
					}
				}
			}

			private void report(Object item, String name, String description, ConditionEvents events) {
				if (CAPITALIZED_ABBREVIATION.matcher(name).find()) {
					events
						.add(SimpleConditionEvent.violated(item, description + " writes an abbreviation in capitals"));
				}
			}
		};
	}

	/**
	 * 라이브러리 클래스는 가져오지 않으므로(archunit.properties) 상위 클래스 사슬은 첫 라이브러리 타입에서 멈춤
	 * 예: RuntimeException, IllegalStateException, 이 타입은 테스트 클래스패스에서 읽음
	 * Error(AssertionError 등)는 예외가 아니어서 자기 이름 유지
	 */
	static DescribedPredicate<JavaClass> areExceptions() {
		return DescribedPredicate.describe("are exceptions", javaClass -> {
			Optional<JavaClass> superclass = javaClass.getRawSuperclass();
			while (superclass.isPresent() && superclass.get().isFullyImported()) {
				superclass = superclass.get().getRawSuperclass();
			}
			return superclass.map(library -> isException(library.getName())).orElse(false);
		});
	}

	private static boolean isException(String className) {
		try {
			return Exception.class
				.isAssignableFrom(Class.forName(className, false, NamingRulesTest.class.getClassLoader()));
		} catch (ClassNotFoundException notOnTheClasspath) {
			return false;
		}
	}

	/** Java 직렬화는 static final long serialVersionUID에서만 버전을 읽음 */
	private static boolean isSerialVersionUid(JavaField field) {
		return field.getName().equals("serialVersionUID") && field.getRawType().getName().equals("long");
	}

	private static DescribedPredicate<JavaClass> generatedQueryTypes() {
		return DescribedPredicate.describe("generated QueryDSL Q-types", ArchitectureSlices::isGeneratedQueryType);
	}

	static JavaClass topLevelOf(JavaClass javaClass) {
		JavaClass topLevel = javaClass;
		while (topLevel.getEnclosingClass().isPresent()) {
			topLevel = topLevel.getEnclosingClass().get();
		}
		return topLevel;
	}
}
