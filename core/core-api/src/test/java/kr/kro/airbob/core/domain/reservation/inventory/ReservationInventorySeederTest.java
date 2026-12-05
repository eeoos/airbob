package kr.kro.airbob.core.domain.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.InventorySeedTarget;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("ReservationInventorySeeder")
class ReservationInventorySeederTest {

	private static final Instant NOW = Instant.parse("2026-08-25T03:00:00Z");
	private static final LocalDate START = LocalDate.of(2026, 8, 25);
	private static final LocalDate END_WITH_BUFFER = LocalDate.of(2026, 11, 27);

	@Mock
	private AccommodationRepository accommodationRepository;
	@Mock
	private ReservationInventoryManager inventoryManager;
	@Mock
	private AccommodationInventoryDayRepository inventoryRepository;
	@Mock
	private AccommodationInventorySeedPolicy seedPolicy;

	private ReservationInventorySeeder service;

	@BeforeEach
	void setUp() {
		service = new ReservationInventorySeeder(
			new AccommodationReader(accommodationRepository),
			inventoryManager,
			inventoryRepository,
			seedPolicy,
			Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	@DisplayName("게시 전 숙소의 현재 horizon을 같은 트랜잭션에서 전부 seed한다")
	void seedsCurrentHorizonBeforePublish() {
		Accommodation accommodation = Accommodation.builder()
			.id(7L)
			.timeZoneId("Asia/Seoul")
			.status(AccommodationStatus.DRAFT)
			.build();
		given(seedPolicy.currentRange("Asia/Seoul", NOW))
			.willReturn(new AccommodationInventorySeedPolicy.SeedRange(START, END_WITH_BUFFER));

		service.seedCurrentHorizon(accommodation);

		then(inventoryManager).should().seed(7L, START, END_WITH_BUFFER);
	}

	@Test
	@DisplayName("rolling batch는 ID cursor 뒤의 게시 숙소만 제한된 크기로 seed한다")
	void seedsOneBoundedPublishedBatch() {
		InventorySeedTarget first = target(11L, "Asia/Seoul");
		InventorySeedTarget second = target(19L, "America/New_York");
		given(accommodationRepository.findInventorySeedTargets(
			AccommodationStatus.PUBLISHED, 10L, PageRequest.of(0, 2)))
			.willReturn(List.of(first, second));
		given(seedPolicy.currentRange("Asia/Seoul", NOW))
			.willReturn(new AccommodationInventorySeedPolicy.SeedRange(START, END_WITH_BUFFER));
		given(seedPolicy.currentRange("America/New_York", NOW))
			.willReturn(new AccommodationInventorySeedPolicy.SeedRange(
				START.minusDays(1), END_WITH_BUFFER.minusDays(1)));
		given(inventoryRepository.countSeedDays(List.of(11L), START, END_WITH_BUFFER))
			.willReturn(Map.of(11L, 94));
		given(inventoryRepository.countSeedDays(
			List.of(19L), START.minusDays(1), END_WITH_BUFFER.minusDays(1)))
			.willReturn(Map.of(19L, 94));

		ReservationInventorySeeder.SeedBatch batch = service.seedNextPublishedBatch(10L, 2);

		assertThat(batch.processed()).isEqualTo(2);
		assertThat(batch.lastAccommodationId()).isEqualTo(19L);
		assertThat(batch.expectedDays()).isEqualTo(188);
		assertThat(batch.missingDaysSubmitted()).isZero();
		assertThat(batch.insertStatements()).isZero();
		then(inventoryManager).shouldHaveNoInteractions();
		then(inventoryRepository).should().countSeedDays(List.of(11L), START, END_WITH_BUFFER);
		then(inventoryRepository).should().countSeedDays(
			List.of(19L), START.minusDays(1), END_WITH_BUFFER.minusDays(1));
		then(inventoryRepository).shouldHaveNoMoreInteractions();
	}

	@Test
	@DisplayName("rolling scan commits bounded insert statements while publication retains its business transaction")
	void keepsRollingScanOutsideABulkTransaction() throws NoSuchMethodException {
		Method batchMethod = ReservationInventorySeeder.class.getMethod(
			"seedNextPublishedBatch", long.class, int.class);
		Method accommodationSeedMethod = ReservationInventoryManager.class.getMethod(
			"seed", Long.class, LocalDate.class, LocalDate.class);

		assertThat(batchMethod.getAnnotation(Transactional.class)).isNull();
		assertThat(accommodationSeedMethod.getAnnotation(Transactional.class)).isNotNull();
	}

	@Test
	@DisplayName("a missing interior date is repaired and exact coverage is rechecked")
	void verifiesCoverageAfterRepair() {
		InventorySeedTarget target = target(11L, "Asia/Seoul");
		given(accommodationRepository.findInventorySeedTargets(
			AccommodationStatus.PUBLISHED, 0L, PageRequest.of(0, 1000)))
			.willReturn(List.of(target));
		given(seedPolicy.currentRange("Asia/Seoul", NOW))
			.willReturn(new AccommodationInventorySeedPolicy.SeedRange(START, START.plusDays(3)));
		given(inventoryRepository.countSeedDays(List.of(11L), START, START.plusDays(3)))
			.willReturn(Map.of(11L, 2), Map.of(11L, 3));
		given(inventoryRepository.findSeedDays(List.of(11L), START, START.plusDays(3)))
			.willReturn(List.of(new AccommodationInventoryDayRepository.SeedDay(11L, START),
				new AccommodationInventoryDayRepository.SeedDay(11L, START.plusDays(2))));

		ReservationInventorySeeder.SeedBatch batch = service.seedNextPublishedBatch(0L, 1000);

		assertThat(batch.missingDaysSubmitted()).isOne();
		assertThat(batch.insertStatements()).isOne();
		then(inventoryRepository).should().seedMissingDayBatch(
			List.of(new AccommodationInventoryDayRepository.SeedDay(11L, START.plusDays(1))));
	}

	@Test
	@DisplayName("failed post-insert coverage cannot be reported as a successful batch")
	void failsClosedWhenRepairDoesNotCompleteCoverage() {
		InventorySeedTarget target = target(11L, "Asia/Seoul");
		given(accommodationRepository.findInventorySeedTargets(
			AccommodationStatus.PUBLISHED, 0L, PageRequest.of(0, 1000)))
			.willReturn(List.of(target));
		given(seedPolicy.currentRange("Asia/Seoul", NOW))
			.willReturn(new AccommodationInventorySeedPolicy.SeedRange(START, START.plusDays(3)));

		assertThatThrownBy(() -> service.seedNextPublishedBatch(0L, 1000))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_INVENTORY_NOT_READY));
	}

	private InventorySeedTarget target(Long id, String timeZoneId) {
		InventorySeedTarget target = mock(InventorySeedTarget.class);
		given(target.getAccommodationId()).willReturn(id);
		given(target.getTimeZoneId()).willReturn(timeZoneId);
		return target;
	}
}
