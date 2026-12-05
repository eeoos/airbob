package kr.kro.airbob.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.GeneralCodingRules.ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.GeneralCodingRules.THROW_GENERIC_EXCEPTIONS;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget.CodeUnitAccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaConstructorReference;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.CacheMode;
import com.tngtech.archunit.lang.ArchRule;

import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import kr.kro.airbob.core.api.config.ClockConfiguration;

/**
 * 애플리케이션 코드의 코딩 규칙
 * 규칙 원문은 docs/development/coding-convention.md의 "코드 규칙"
 * 규칙마다 잡아야 할 위반을 보고하는지는 {@link CodingRulesFixtureTest}가 확인
 * 라이브러리 조건은 직접 호출만 보므로 아래 사용자 정의 조건은 접근을 검사해
 * {@code Instant::now}, {@code RuntimeException::new} 같은 메서드·생성자 참조까지 포함
 */
@AnalyzeClasses(packages = ArchitectureSlices.ROOT_PACKAGE, importOptions = ImportOption.DoNotIncludeTests.class,
	// 이 클래스가 끝나면 가져온 클래스 해제
	// 기본값은 테스트 JVM이 끝날 때까지 유지
	cacheMode = CacheMode.PER_CLASS)
class CodingRulesTest {

	/** 클래스 리터럴로 이름을 얻어, 오타가 나면 컴파일에서 드러나게 한다. */
	private static final String ENTITY = Entity.class.getName();
	private static final String MAPPED_SUPERCLASS = MappedSuperclass.class.getName();
	private static final Set<String> GENERIC_EXCEPTIONS = Set.of(
		"java.lang.Throwable", "java.lang.Exception", "java.lang.RuntimeException");
	/** 시스템 시각으로 시계를 만드는 Clock·InstantSource의 정적 메서드 */
	private static final Set<String> SYSTEM_CLOCK_FACTORIES = Set.of(
		"system", "systemUTC", "systemDefaultZone", "tickSeconds", "tickMinutes", "tickMillis");

	/** @Autowired·@Inject·@Resource 필드와 함께 @Value 필드도 대상 */
	@ArchTest
	static final ArchRule noFieldInjection = NO_CLASSES_SHOULD_USE_FIELD_INJECTION
		.because("dependencies and configuration values should be constructor parameters");

	/** 라이브러리 조건이 놓치는, IllegalStateException 같은 하위 클래스를 거친 printStackTrace() 호출까지 검사 */
	@ArchTest
	static final ArchRule noStandardStreams = noClasses()
		.should(ACCESS_STANDARD_STREAMS)
		.orShould().accessTargetWhere(printsAStackTrace())
		.because("output should go through the logger");

	@ArchTest
	static final ArchRule noGenericExceptions = noClasses()
		.should(THROW_GENERIC_EXCEPTIONS)
		.orShould().accessTargetWhere(referencesAGenericExceptionConstructor())
		.because("errors should use a specific exception type, usually a BaseException with an ErrorType");

	/** 라이브러리 규칙은 java.util.logging 타입 필드만 보고하고 Logger.getGlobal().info(...)는 놓침 */
	@ArchTest
	static final ArchRule noJavaUtilLogging = noClasses()
		.should().dependOnClassesThat().resideInAPackage("java.util.logging..")
		.because("logging goes through SLF4J");

	@ArchTest
	static final ArchRule currentTimeComesFromClock = noClasses()
		.should().accessTargetWhere(readsTheSystemClock())
		.because("tests replace the Clock bean to control time; System.nanoTime() for elapsed time is allowed");

	/**
	 * 엔티티의 상태는 바뀌는 뜻을 이름에 담은 메서드로 바꾼다(예: Reservation.confirm()). Lombok이 만든 setter도 잡는다.
	 * 엔티티가 물려받는 @MappedSuperclass의 메서드도 보고, 인자가 없어도 set으로 시작하는 상태 변경 메서드는 막는다.
	 */
	@ArchTest
	static final ArchRule entitiesHaveNoPublicSetters = banPublicSettersInClassesAnnotatedWith(ENTITY,
		MAPPED_SUPERCLASS);

	/** 픽스처가 실제 JPA 어노테이션 대신 자기 어노테이션을 쓸 수 있도록 대상 어노테이션을 인자로 받는다. */
	static ArchRule banPublicSettersInClassesAnnotatedWith(String... annotations) {
		return noMethods()
			.that().areDeclaredInClassesThat(DescribedPredicate.describe("annotated with " + List.of(annotations),
				javaClass -> Arrays.stream(annotations).anyMatch(javaClass::isAnnotatedWith)))
			.and().arePublic()
			.should().haveNameMatching("set[A-Z].*")
			.because("entities change state through methods that name the change, such as Reservation.confirm()");
	}

	private static DescribedPredicate<JavaAccess<?>> printsAStackTrace() {
		return DescribedPredicate.describe("print a stack trace",
			access -> access.getTarget() instanceof CodeUnitAccessTarget target
				&& target.getName().equals("printStackTrace") && target.getRawParameterTypes().isEmpty());
	}

	/** 생성자 호출은 하위 클래스의 super(...)를 허용하는 THROW_GENERIC_EXCEPTIONS가 검사 */
	private static DescribedPredicate<JavaAccess<?>> referencesAGenericExceptionConstructor() {
		return DescribedPredicate.describe("reference a generic exception constructor",
			access -> access instanceof JavaConstructorReference
				&& GENERIC_EXCEPTIONS.contains(access.getTargetOwner().getName()));
	}

	/**
	 * java.time의 {@code now()}·{@code now(ZoneId)}, {@code System.currentTimeMillis()},
	 * Clock 빈을 정의하는 ClockConfiguration 밖에서 만든 시스템 Clock·InstantSource
	 */
	private static DescribedPredicate<JavaAccess<?>> readsTheSystemClock() {
		return DescribedPredicate.describe("read the current time without the Clock bean", access -> {
			if (!(access.getTarget() instanceof CodeUnitAccessTarget target)) {
				return false;
			}
			String owner = target.getOwner().getName();
			if (owner.equals("java.time.Clock") || owner.equals("java.time.InstantSource")) {
				return SYSTEM_CLOCK_FACTORIES.contains(target.getName())
					&& !access.getOriginOwner().getName().equals(ClockConfiguration.class.getName());
			}
			if (owner.equals("java.lang.System")) {
				return target.getName().equals("currentTimeMillis");
			}
			List<String> parameters = target.getRawParameterTypes().stream().map(JavaClass::getName).toList();
			return target.getOwner().getPackageName().equals("java.time") && target.getName().equals("now")
				&& !parameters.equals(List.of("java.time.Clock"));
		});
	}
}
