package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.v1.accommodation.request.AccommodationRequestDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.request.PolicyRequestDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.PolicyResponseDto;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.accommodation.location.GeocodingGateway;
import kr.kro.airbob.core.domain.accommodation.location.TimeZoneResolver;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.accommodation.repository.OccupancyPolicyRepository;
import kr.kro.airbob.core.domain.commoncode.CommonCodeReader;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventorySeeder;
import kr.kro.airbob.core.domain.search.messaging.AccommodationSearchRefreshPublisher;

@Tag("context")
@DataJpaTest
@Testcontainers
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	AccommodationCommandService.class,
	MemberReader.class, ReservationReader.class,
	AccommodationReader.class, AccommodationWriter.class, AccommodationValidator.class,
	AccommodationLocationResolver.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("숙소 정책 저장 후 호스트 조회 MySQL 계약")
class AccommodationPolicyIntegrationTest {

	@Container
	private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.11")
		.withDatabaseName("airbobdb_accommodation_policy");

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
		registry.add("spring.datasource.username", MYSQL::getUsername);
		registry.add("spring.datasource.password", MYSQL::getPassword);
		registry.add("spring.flyway.url", MYSQL::getJdbcUrl);
		registry.add("spring.flyway.user", MYSQL::getUsername);
		registry.add("spring.flyway.password", MYSQL::getPassword);
	}

	@Autowired
	private AccommodationCommandService commandService;
	@Autowired
	private AccommodationRepository accommodationRepository;
	@Autowired
	private OccupancyPolicyRepository policyRepository;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@MockitoBean
	private CommonCodeReader commonCodeReader;
	@MockitoBean
	private GeocodingGateway geocodingService;
	@MockitoBean
	private TimeZoneResolver timeZoneResolver;
	@MockitoBean
	private AccommodationSearchRefreshPublisher searchRefreshPublisher;
	@MockitoBean
	private AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;
	@MockitoBean
	private ReservationInventorySeeder inventorySeeder;

	@Test
	@DisplayName("정책이 없는 초안에 기본값을 저장하고 다시 수정해도 같은 정책 행을 사용한다")
	void createsMissingPolicyAndUpdatesItInPlace() {
		Fixture fixture = createAccommodation(null);
		assertThat(readPolicy(fixture)).isEqualTo(new PolicyResponseDto.PolicyInfo(null, null, null));
		long beforeCount = policyRepository.count();

		updatePolicy(fixture, 1, 0, 0);
		assertThat(readPolicy(fixture)).isEqualTo(new PolicyResponseDto.PolicyInfo(1, 0, 0));
		long policyId = policyId(fixture);

		updatePolicy(fixture, 6, 2, 3);
		assertThat(readPolicy(fixture)).isEqualTo(new PolicyResponseDto.PolicyInfo(6, 2, 3));
		assertThat(policyId(fixture)).isEqualTo(policyId);
		assertThat(policyRepository.count()).isEqualTo(beforeCount + 1);
	}

	@Test
	@DisplayName("일부 누락 정책을 보완하고 정책이 생략된 후속 PATCH는 기존 값을 보존한다")
	void completesPartialPolicyAndPreservesOmittedPolicy() {
		Fixture fixture = createAccommodation(OccupancyPolicy.builder()
			.maxOccupancy(4).petOccupancy(2).build());
		long policyId = policyId(fixture);
		assertThat(readPolicy(fixture)).isEqualTo(new PolicyResponseDto.PolicyInfo(4, null, 2));

		updatePolicy(fixture, 4, 0, 2);
		commandService.updateAccommodation(fixture.id(),
			AccommodationRequestDto.Update.builder().name("수정된 이름").build().toUpdate(), fixture.hostId());

		assertThat(readPolicy(fixture)).isEqualTo(new PolicyResponseDto.PolicyInfo(4, 0, 2));
		assertThat(policyId(fixture)).isEqualTo(policyId);
	}

	@Test
	@DisplayName("정책 수정 트랜잭션이 롤백되면 기존 정책이 다시 조회된다")
	void rollbackPreservesStoredPolicy() {
		Fixture fixture = createAccommodation(OccupancyPolicy.builder()
			.maxOccupancy(4).infantOccupancy(1).petOccupancy(0).build());
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			updatePolicy(fixture, 6, 2, 3);
			accommodationRepository.flush();
			status.setRollbackOnly();
		});

		assertThat(readPolicy(fixture)).isEqualTo(new PolicyResponseDto.PolicyInfo(4, 1, 0));
	}

	private void updatePolicy(Fixture fixture, int max, int infant, int pet) {
		commandService.updateAccommodation(fixture.id(), AccommodationRequestDto.Update.builder()
			.occupancyPolicyInfo(new PolicyRequestDto.OccupancyPolicyInfo(max, infant, pet)).build().toUpdate(),
			fixture.hostId());
	}

	private PolicyResponseDto.PolicyInfo readPolicy(Fixture fixture) {
		return new TransactionTemplate(transactionManager).execute(status -> AccommodationResponseDto.HostDetail.from(
			accommodationRepository.findWithDetailsByIdAndHostId(fixture.id(), fixture.hostId()).orElseThrow(),
			List.of(), List.of()).policy());
	}

	private long policyId(Fixture fixture) {
		return new TransactionTemplate(transactionManager).execute(status -> accommodationRepository
			.findById(fixture.id()).orElseThrow().getOccupancyPolicy().getId());
	}

	private Fixture createAccommodation(OccupancyPolicy policy) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			Member host = memberRepository.save(Member.builder()
				.email(UUID.randomUUID() + "@example.test").nickname("policy-host").build());
			Accommodation accommodation = Accommodation.createAccommodation(host);
			accommodation.updateOccupancyPolicy(policy);
			Accommodation saved = accommodationRepository.save(accommodation);
			return new Fixture(saved.getId(), host.getId());
		});
	}

	private record Fixture(long id, long hostId) {
	}
}
