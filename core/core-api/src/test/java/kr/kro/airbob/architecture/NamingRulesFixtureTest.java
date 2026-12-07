package kr.kro.airbob.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.lang.ArchRule;

import kr.kro.airbob.architecture.fixture.api.controller.v1.request.PartnerRequest;
import kr.kro.airbob.architecture.fixture.api.controller.v1.response.PartnerResponse;
import kr.kro.airbob.core.api.controller.v1.accommodation.request.AddressRequestDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AddressResponseDto;
import kr.kro.airbob.core.support.messaging.event.IntegrationEvent;

/**
 * 자체 조건을 가진 이름 규칙이 잡아야 할 이름을 잡고 허용할 이름은 통과시키는지 확인
 * 패키지 범위를 가진 규칙은 이 패키지에서 실행
 * 아래 픽스처는 일부러 규칙을 어기므로 {@link TestNamingRulesTest}는 이 클래스를 제외
 * Spring의 테스트 스캔은 테스트 클래스 안에 중첩된 클래스를 건너뜀
 */
class NamingRulesFixtureTest {

	private static final String FIXTURE_PACKAGE = "kr.kro.airbob.architecture..";

	@Test
	void readerRuleReportsVerbsThatDoNotMatchTheResult() {
		ArchRule rule = NamingRulesTest.readerMethodsIn(FIXTURE_PACKAGE);

		assertThat(hasViolation(rule, ListFindingReader.class)).isTrue();
		assertThat(hasViolation(rule, OptionalReadingReader.class)).isTrue();
		assertThat(hasViolation(rule, FetchingReader.class)).isTrue();
		assertThat(hasViolation(rule, TextCheckingReader.class)).isTrue();
		assertThat(hasViolation(rule, VoidReadingReader.class)).isTrue();
		assertThat(hasViolation(rule, LoadingReader.class, LoadingReaderCaller.class)).isTrue();
	}

	@Test
	void readerRuleAllowsMatchingVerbsAndMethodsUsedOnlyInsideTheReader() {
		ArchRule rule = NamingRulesTest.readerMethodsIn(FIXTURE_PACKAGE);

		assertThat(hasViolation(rule, WellNamedReader.class, WellNamedReaderCaller.class)).isFalse();
	}

	@Test
	void queryRuleReportsQueryVerbsOtherThanGet() {
		ArchRule rule = NamingRulesTest.queriesUseGetIn(FIXTURE_PACKAGE);

		assertThat(hasViolation(rule, FindingService.class)).isTrue();
		assertThat(hasViolation(rule, SearchingController.class)).isTrue();
		assertThat(hasViolation(rule, ListingController.class)).isTrue();
		assertThat(hasViolation(rule, GettingService.class)).isFalse();
	}

	@Test
	void getEndpointRuleRequiresGet() {
		assertThat(hasViolation(NamingRulesTest.getEndpointsStartWithGet, PaymentsEndpoint.class)).isTrue();
		assertThat(hasViolation(NamingRulesTest.getEndpointsStartWithGet, GettingEndpoint.class)).isFalse();
	}

	@Test
	void componentRuleReportsVagueSuffixes() {
		ArchRule rule = NamingRulesTest.componentsHaveSpecificNamesIn(FIXTURE_PACKAGE);

		assertThat(hasViolation(rule, AccommodationHelper.class)).isTrue();
		assertThat(hasViolation(rule, AccommodationValidator.class)).isFalse();
	}

	@Test
	void configurationRuleReportsConfigSuffix() {
		assertThat(hasViolation(NamingRulesTest.configurationNaming, RedisConfig.class)).isTrue();
		assertThat(hasViolation(NamingRulesTest.configurationNaming, RedisConfiguration.class)).isFalse();
	}

	@Test
	void entryPointRulesReadMethodAnnotations() {
		assertThat(hasViolation(NamingRulesTest.schedulerNaming, CleanupJob.class)).isTrue();
		assertThat(hasViolation(NamingRulesTest.listenerNaming, PaymentConsumer.class)).isTrue();
		assertThat(hasViolation(NamingRulesTest.schedulerNaming, RepeatedJob.class)).isTrue();
		assertThat(hasViolation(NamingRulesTest.listenerNaming, RepeatedConsumer.class)).isTrue();
	}

	@Test
	void exceptionRuleFollowsTheSuperclassesToTheJdk() {
		assertThat(hasViolation(NamingRulesTest.exceptionNaming, PaymentFailure.class)).isTrue();
		assertThat(hasViolation(NamingRulesTest.exceptionNaming, PaymentFailedException.class, PaymentFault.class))
			.isFalse();
	}

	/** 애플리케이션 import처럼 가져온 인터페이스의 구현을 대상으로 삼음 */
	@Test
	void integrationEventRuleRequiresAVersion() {
		ArchRule rule = NamingRulesTest.integrationEventNaming;

		assertThat(hasViolation(rule, PaymentCompleted.class, IntegrationEvent.class)).isTrue();
		assertThat(hasViolation(rule, PaymentCompletedV1.class, IntegrationEvent.class)).isFalse();
	}

	/** 대상이 없는 규칙은 실패하므로 실제 컨트롤러 DTO를 함께 넘김 */
	@Test
	@DisplayName("컨트롤러 DTO 이름 규칙은 core.api.controller 밖의 같은 경로를 대상으로 삼지 않는다")
	void controllerDtoRulesLeaveOutTheSamePathOutsideTheCoreController() {
		assertThat(hasViolation(NamingRulesTest.requestNaming, PartnerRequest.class, AddressRequestDto.class))
			.isFalse();
		assertThat(hasViolation(NamingRulesTest.responseNaming, PartnerResponse.class, AddressResponseDto.class))
			.isFalse();
		assertThat(hasViolation(NamingRulesTest.otherResponseNaming, PartnerResponse.class)).isFalse();
	}

	@Test
	void abbreviationRuleReportsCapitalizedAbbreviations() {
		ArchRule rule = NamingRulesTest.abbreviationsIn(DescribedPredicate.alwaysTrue());

		assertThat(hasViolation(rule, HTTPClientFixture.class)).isTrue();
		assertThat(hasViolation(rule, UrlField.class)).isTrue();
		assertThat(hasViolation(rule, UrlMethod.class)).isTrue();
		assertThat(hasViolation(rule, UrlContainerField.class)).isTrue();
		assertThat(hasViolation(rule, CapitalizedField.class)).isTrue();
		assertThat(hasViolation(rule, MutableSerialVersion.class)).isTrue();
		assertThat(hasViolation(rule, BoxedSerialVersion.class)).isTrue();
		assertThat(hasViolation(rule, WellSpelledNames.class, StatusCode.class)).isFalse();
	}

	@Test
	void testClassRuleReportsTestClassesWithoutTheSuffix() {
		ArchRule rule = TestNamingRulesTest.testClassNamingIn(DescribedPredicate.alwaysTrue());

		assertThat(hasViolation(rule, ChecksWithoutSuffix.class)).isTrue();
		assertThat(hasViolation(rule, PaymentArchitectureRules.class)).isTrue();
		assertThat(hasViolation(rule, ComposedArchitectureRules.class, AnalyzeFixturePackage.class)).isTrue();
		assertThat(hasViolation(rule, ComposedRulesTest.class, AnalyzeFixturePackage.class)).isFalse();
		assertThat(
			hasViolation(rule, ChecksTest.class, AbstractArchitectureRules.class, ArchitectureRules.class))
			.isFalse();
		assertThat(hasViolation(rule, PaymentCases.AcceptedTest.class, PaymentCases.class)).isTrue();
		assertThat(hasViolation(rule, InheritedCases.ApprovedTest.class, InheritedCases.class, AcceptanceChecks.class))
			.isTrue();
		assertThat(hasViolation(rule, StandaloneHolder.StandaloneTest.class, StandaloneHolder.class)).isFalse();
		assertThat(hasViolation(rule, ChecksTest.class)).isFalse();
	}

	private static boolean hasViolation(ArchRule rule, Class<?>... fixtures) {
		return rule.evaluate(new ClassFileImporter().importClasses(fixtures)).hasViolation();
	}

	static class ListFindingReader {
		public List<String> findNames() {
			return List.of();
		}
	}

	static class OptionalReadingReader {
		public Optional<String> readName() {
			return Optional.empty();
		}
	}

	static class FetchingReader {
		public String fetchName() {
			return "";
		}
	}

	static class TextCheckingReader {
		public String hasName() {
			return "";
		}
	}

	static class VoidReadingReader {
		public void readPayment() {}
	}

	static class LoadingReader {
		List<String> loadNames() {
			return List.of();
		}
	}

	static class LoadingReaderCaller {
		List<String> names(LoadingReader reader) {
			return reader.loadNames();
		}
	}

	static class WellNamedReader {
		static WellNamedReader withTicker() {
			return new WellNamedReader();
		}

		public String read() {
			return buildQuery();
		}

		public List<String> readAll() {
			return List.of();
		}

		public Optional<String> find() {
			return Optional.empty();
		}

		public boolean exists() {
			return false;
		}

		public long count() {
			return 0;
		}

		String buildQuery() {
			return "";
		}
	}

	static class WellNamedReaderCaller {
		String name(WellNamedReader reader) {
			return reader.read();
		}
	}

	@Service
	static class FindingService {
		public String findName() {
			return "";
		}
	}

	@RestController
	static class SearchingController {
		public String searchNames() {
			return "";
		}
	}

	@RestController
	static class ListingController {
		public String listPayments() {
			return "";
		}
	}

	static class PaymentsEndpoint {
		@GetMapping("/payments")
		public String payments() {
			return "";
		}
	}

	static class GettingEndpoint {
		@GetMapping("/payments")
		public String getPayments() {
			return "";
		}
	}

	@Service
	static class GettingService {
		public String getName() {
			return findCachedName();
		}

		public void createName() {}

		private String findCachedName() {
			return "";
		}
	}

	@Component
	static class AccommodationHelper {}

	@Component
	static class AccommodationValidator {}

	@Configuration(proxyBeanMethods = false)
	static class RedisConfig {}

	@Configuration(proxyBeanMethods = false)
	static class RedisConfiguration {}

	static class CleanupJob {
		@Scheduled(fixedDelay = 1000)
		void run() {}
	}

	static class PaymentConsumer {
		@KafkaListener(topics = "fixture")
		void consume(String message) {}
	}

	static class RepeatedJob {
		@Scheduled(cron = "0 0 * * * *")
		@Scheduled(cron = "0 30 * * * *")
		void run() {}
	}

	static class RepeatedConsumer {
		@KafkaListener(topics = "first")
		@KafkaListener(topics = "second")
		void consume(String message) {}
	}

	static class PaymentFailure extends RuntimeException {}

	static class PaymentFailedException extends IllegalStateException {}

	static class PaymentFault extends AssertionError {}

	abstract static class PaymentCompleted implements IntegrationEvent {}

	abstract static class PaymentCompletedV1 implements IntegrationEvent {}

	static class HTTPClientFixture {}

	static class UrlField {
		String httpURL;
	}

	static class UrlContainerField {
		private static final Object sharedURL = new Object();
	}

	static class MutableSerialVersion {
		private long serialVersionUID = 1L;
	}

	static class BoxedSerialVersion {
		private static final Long serialVersionUID = 1L;
	}

	static class CapitalizedField {
		String URL;
	}

	static class UrlMethod {
		String toURL() {
			return "";
		}
	}

	static class WellSpelledNames {
		private static final long serialVersionUID = 1L;
		static final String MAX_URL_LENGTH = "2048";
		String httpUrl;

		String toUrl() {
			return httpUrl;
		}
	}

	enum StatusCode {
		NOT_FOUND
	}

	/** @ArchTest 멤버가 없어 ArchUnit 엔진이 실행할 것이 없는 ArchUnit 테스트 클래스 */
	@AnalyzeClasses(packages = "kr.kro.airbob.architecture.fixture.none")
	private static class PaymentArchitectureRules {}

	/** @AnalyzeClasses로 합성한 어노테이션은 테스트 클래스가 아니고, 그것을 붙인 클래스가 테스트 클래스 */
	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@AnalyzeClasses(packages = "kr.kro.airbob.architecture.fixture.none")
	@interface AnalyzeFixturePackage{}

	@AnalyzeFixturePackage
	private static class ComposedArchitectureRules {}

	@AnalyzeFixturePackage
	private static class ComposedRulesTest {}

	/** 추상 클래스와 인터페이스는 @AnalyzeClasses가 있어도 실행되지 않음 */
	@AnalyzeClasses(packages = "kr.kro.airbob.architecture.fixture.none")
	private abstract static class AbstractArchitectureRules {}

	@AnalyzeClasses(packages = "kr.kro.airbob.architecture.fixture.none")
	private interface ArchitectureRules {}

	/** private이라 JUnit이 실행하지 않음 */
	private static class ChecksWithoutSuffix {
		@Test
		void checks() {}
	}

	private static class ChecksTest {
		@Test
		void checks() {}
	}

	/** @Nested 클래스만 테스트 메서드를 선언, 감싸는 클래스에는 접미사 없음 */
	private static class PaymentCases {
		@Nested
		class AcceptedTest {
			@Test
			void accepts() {}
		}
	}

	/** @Nested 클래스가 물려받은 테스트 메서드를 실행, 감싸는 클래스에는 접미사 없음 */
	private static class InheritedCases {
		@Nested
		class ApprovedTest implements AcceptanceChecks {}
	}

	interface AcceptanceChecks {
		@Test
		default void accepts() {}
	}

	/** 정적 중첩 테스트 클래스는 따로 실행되므로 감싸는 클래스는 테스트 클래스가 아님 */
	private static class StandaloneHolder {
		private static class StandaloneTest {
			@Test
			void passes() {}
		}
	}
}
