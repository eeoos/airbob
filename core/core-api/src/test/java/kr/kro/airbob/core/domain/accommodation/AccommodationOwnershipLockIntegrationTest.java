package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.accommodation.location.GeocodingGateway;
import kr.kro.airbob.core.domain.accommodation.location.TimeZoneResolver;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.commoncode.CommonCodeReader;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventorySeeder;
import kr.kro.airbob.core.domain.search.messaging.AccommodationSearchRefreshPublisher;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;

@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	AccommodationCommandService.class,
	MemberReader.class, ReservationReader.class,
	AccommodationReader.class, AccommodationWriter.class, AccommodationValidator.class,
	AccommodationLocationResolver.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("숙소 관리 요청의 소유 확인과 숙소 행 잠금 MySQL 계약")
class AccommodationOwnershipLockIntegrationTest {

	@Autowired
	private AccommodationCommandService commandService;

	@Autowired
	private AccommodationRepository accommodationRepository;

	@Autowired
	private MemberRepository memberRepository;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private JdbcTemplate jdbc;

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
	@DisplayName("다른 호스트의 숙소 관리 요청은 숙소 행을 잠그기 전에 거절해, 거절한 트랜잭션이 끝나기 전에도 체크아웃의 공유 잠금이 바로 잡힌다")
	void rejectsOtherHostBeforeLockingAccommodation() throws Exception {
		long accommodationId = createAccommodation();
		long otherHostId = createMember();

		try (var executor = Executors.newSingleThreadExecutor()) {
			new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
				assertThatThrownBy(() -> commandService.deleteAccommodation(accommodationId, otherHostId))
					.isInstanceOfSatisfying(CoreException.class,
						exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));
				try {
					assertThat(executor.submit(() -> lockForShareWithoutWaiting(accommodationId))
						.get(20, TimeUnit.SECONDS))
						.as("거절된 요청이 숙소 행 잠금을 쥐고 있지 않음")
						.isTrue();
				} catch (Exception exception) {
					throw new AssertionError(exception);
				}
				transaction.setRollbackOnly();
			});
		}
	}

	private boolean lockForShareWithoutWaiting(long accommodationId) {
		return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(transaction -> {
			try {
				jdbc.queryForObject("SELECT id FROM accommodation WHERE id = ? FOR SHARE NOWAIT", Long.class,
					accommodationId);
				return true;
			} catch (DataAccessException exception) {
				return false;
			}
		}));
	}

	private long createAccommodation() {
		return new TransactionTemplate(transactionManager).execute(status -> {
			Member host = memberRepository.save(Member.builder()
				.email(UUID.randomUUID() + "@example.test").nickname("lock-host").build());
			return accommodationRepository.save(Accommodation.createAccommodation(host)).getId();
		});
	}

	private long createMember() {
		return new TransactionTemplate(transactionManager).execute(status -> memberRepository.save(Member.builder()
			.email(UUID.randomUUID() + "@example.test").nickname("other-host").build()).getId());
	}
}
