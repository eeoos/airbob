package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCache;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationAvailability;
import kr.kro.airbob.core.domain.reservation.inventory.AccommodationInventoryDayRepository;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationAvailabilityReader;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;

@ContainerDataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@Import({JpaAuditingConfiguration.class, QueryDslConfiguration.class, AccommodationQueryService.class,
	AccommodationReader.class, ReservationAvailabilityReader.class, ReservationInventoryManager.class,
	AccommodationInventoryDayRepository.class, BookingWindowProvider.class})
@DisplayName("예약 달력 명세 시나리오(MySQL)")
class AccommodationAvailabilityIntegrationTest {

	/** 서울 현지 오늘 */
	private static final LocalDate TODAY = LocalDate.of(2030, 1, 10);
	/** 서울 현지 2030-01-10 14:59:59, 체크인 15:00 직전 */
	private static final Instant BEFORE_CHECK_IN = Instant.parse("2030-01-10T05:59:59Z");
	/** 서울 현지 2030-01-10 15:00:00, 체크인 시각 */
	private static final Instant AT_CHECK_IN = Instant.parse("2030-01-10T06:00:00Z");

	@Autowired
	AccommodationQueryService service;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	EntityManager entityManager;
	@Autowired
	EntityManagerFactory entityManagerFactory;
	@MockitoSpyBean
	AccommodationInventoryDayRepository inventoryRepository;
	@MockitoBean
	Clock clock;
	@MockitoBean
	CursorPageInfoCreator cursorPageInfoCreator;
	@MockitoBean
	AccommodationDetailReader detailReader;
	@MockitoBean
	AccommodationDetailCache detailCache;

	private long accommodation;
	private long guest;

	@BeforeEach
	void setUp() {
		given(clock.getZone()).willReturn(ZoneOffset.UTC);
		jdbc.update("INSERT INTO member (email, nickname, role, status, created_at, updated_at, password) "
			+ "VALUES ('calendar-host@test.invalid', '호스트', 'MEMBER', 'ACTIVE', NOW(6), NOW(6), "
			+ "'synthetic-password-hash')");
		long host = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		jdbc.update("INSERT INTO member (email, nickname, role, status, created_at, updated_at, password) "
			+ "VALUES ('calendar-guest@test.invalid', '손님', 'MEMBER', 'ACTIVE', NOW(6), NOW(6), "
			+ "'synthetic-password-hash')");
		guest = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		jdbc.update("INSERT INTO address (country, state, city, district, street, postal_code, latitude, longitude, "
			+ "created_at, updated_at) VALUES ('대한민국', '서울특별시', '서울', '마포구', '양화로', '04000', 37.5665, "
			+ "126.978, NOW(6), NOW(6))");
		long address = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		jdbc.update("INSERT INTO occupancy_policy (max_occupancy, infant_occupancy, pet_occupancy, created_at, "
			+ "updated_at) VALUES (4, 0, 0, NOW(6), NOW(6))");
		long policy = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		jdbc.update("""
			INSERT INTO accommodation (member_id, accommodation_uid, name, description, type, base_price, currency,
				address_id, occupancy_policy_id, status, check_in_time, check_out_time, time_zone_id,
				created_at, updated_at)
			VALUES (?, UUID_TO_BIN(UUID()), '달력 숙소', '설명', 'HOUSE', 100000, 'KRW', ?, ?, 'PUBLISHED',
				'15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), NOW(6))
			""", host, address, policy);
		accommodation = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
	}

	@Test
	@DisplayName("숙소 현지 체크인 시각 직전에는 오늘 밤이 예약 가능하고, 체크인 시각부터는 오늘 하루가 예약 불가 구간이다")
	void closesTonightFromLocalCheckInTime() {
		seed(TODAY, TODAY.plusMonths(3));

		at(BEFORE_CHECK_IN);
		AccommodationAvailability before = service.getAccommodationAvailability(accommodation);
		at(AT_CHECK_IN);
		AccommodationAvailability after = service.getAccommodationAvailability(accommodation);

		assertThat(before.unavailableRanges()).isEmpty();
		assertThat(after.unavailableRanges())
			.containsExactly(new AccommodationAvailability.DateRange(TODAY, TODAY.plusDays(1)));
	}

	@Test
	@DisplayName("서머타임 시작으로 오늘의 체크인 시각이 없으면 견적처럼 오늘 밤은 하루 종일 예약 불가 구간이다")
	void closesTonightWhenCheckInTimeFallsInDaylightSavingGap() {
		// 뉴욕 2026-03-08 02:00 → 03:00 전환, 체크아웃은 체크인보다 늦을 수 없어 02:00
		LocalDate gapDay = LocalDate.of(2026, 3, 8);
		jdbc.update("UPDATE accommodation SET time_zone_id = 'America/New_York', check_in_time = '02:30:00', "
			+ "check_out_time = '02:00:00' WHERE id = ?", accommodation);
		seed(gapDay, gapDay.plusMonths(3));
		// 현지 2026-03-08 00:00(EST)
		at(Instant.parse("2026-03-08T05:00:00Z"));

		AccommodationAvailability availability = service.getAccommodationAvailability(accommodation);

		assertThat(availability.startInclusive()).isEqualTo(gapDay);
		assertThat(availability.unavailableRanges())
			.containsExactly(new AccommodationAvailability.DateRange(gapDay, gapDay.plusDays(1)));
	}

	@Test
	@DisplayName("서머타임 종료로 체크인 시각이 두 번 있으면 견적처럼 앞선 시각부터 오늘 밤이 예약 불가 구간이다")
	void closesTonightFromFirstOccurrenceOfRepeatedCheckInTime() {
		// 뉴욕 2026-11-01 02:00(EDT) → 01:00(EST) 전환, 01:30은 05:30Z(EDT)와 06:30Z(EST) 두 번
		LocalDate overlapDay = LocalDate.of(2026, 11, 1);
		jdbc.update("UPDATE accommodation SET time_zone_id = 'America/New_York', check_in_time = '01:30:00', "
			+ "check_out_time = '01:00:00' WHERE id = ?", accommodation);
		seed(overlapDay, overlapDay.plusMonths(3));

		at(Instant.parse("2026-11-01T05:29:59Z"));
		AccommodationAvailability beforeFirst = service.getAccommodationAvailability(accommodation);
		// 현지 01:00(EST), 두 번째 01:30보다 앞이지만 첫 번째 01:30(EDT) 뒤
		at(Instant.parse("2026-11-01T06:00:00Z"));
		AccommodationAvailability betweenOccurrences = service.getAccommodationAvailability(accommodation);

		assertThat(beforeFirst.unavailableRanges()).isEmpty();
		assertThat(betweenOccurrences.unavailableRanges())
			.containsExactly(new AccommodationAvailability.DateRange(overlapDay, overlapDay.plusDays(1)));
	}

	@Test
	@DisplayName("체크인 시각이 지난 오늘 밤과 이어진 예약 불가 밤은 한 구간으로 합친다")
	void mergesClosedTonightWithFollowingUnavailableNights() {
		seed(TODAY, TODAY.plusMonths(3));
		occupy(TODAY.plusDays(1), TODAY.plusDays(3));
		at(AT_CHECK_IN);

		AccommodationAvailability availability = service.getAccommodationAvailability(accommodation);

		assertThat(availability.unavailableRanges())
			.containsExactly(new AccommodationAvailability.DateRange(TODAY, TODAY.plusDays(3)));
	}

	@Test
	@DisplayName("현지 자정 직후에는 새 오늘부터 3개월 구간이고 새 오늘 밤은 체크인 전이라 예약 가능하다")
	void startsNewWindowAtLocalMidnight() {
		LocalDate tomorrow = TODAY.plusDays(1);
		seed(tomorrow, tomorrow.plusMonths(3));
		at(Instant.parse("2030-01-10T15:00:00Z"));

		AccommodationAvailability availability = service.getAccommodationAvailability(accommodation);

		assertThat(availability.startInclusive()).isEqualTo(tomorrow);
		assertThat(availability.endExclusive()).isEqualTo(tomorrow.plusMonths(3));
		assertThat(availability.unavailableRanges()).isEmpty();
	}

	@Test
	@DisplayName("3개월 뒤에 같은 날짜가 없으면 그 달의 마지막 날을 끝 경계로 쓴다")
	void usesLastDayOfMonthWhenTheSameDayDoesNotExist() {
		LocalDate today = LocalDate.of(2027, 11, 30);
		seed(today, LocalDate.of(2028, 2, 29));
		at(Instant.parse("2027-11-30T01:00:00Z"));

		AccommodationAvailability availability = service.getAccommodationAvailability(accommodation);

		assertThat(availability.startInclusive()).isEqualTo(today);
		assertThat(availability.endExclusive()).isEqualTo(LocalDate.of(2028, 2, 29));
	}

	@Test
	@DisplayName("만료 전 HOLD의 밤은 예약 불가이고 만료 시각 정각부터 예약 가능하다")
	void opensHeldNightAtHoldExpiry() {
		seed(TODAY, TODAY.plusMonths(3));
		Instant expiresAt = Instant.parse("2030-01-10T03:00:00Z");
		hold(TODAY.plusDays(5), TODAY.plusDays(6), expiresAt);

		at(expiresAt.minusSeconds(1));
		AccommodationAvailability before = service.getAccommodationAvailability(accommodation);
		at(expiresAt);
		AccommodationAvailability after = service.getAccommodationAvailability(accommodation);

		assertThat(before.unavailableRanges())
			.containsExactly(new AccommodationAvailability.DateRange(TODAY.plusDays(5), TODAY.plusDays(6)));
		assertThat(after.unavailableRanges()).isEmpty();
	}

	@Test
	@DisplayName("조회 중에 시각이 흘러도 구간·체크인 마감·HOLD 만료를 처음 읽은 한 시각으로 판단한다")
	void judgesWholeCalendarAtOneInstant() {
		seed(TODAY, TODAY.plusMonths(3));
		hold(TODAY.plusDays(2), TODAY.plusDays(3), AT_CHECK_IN);
		given(clock.instant()).willReturn(BEFORE_CHECK_IN, AT_CHECK_IN);

		AccommodationAvailability availability = service.getAccommodationAvailability(accommodation);

		assertThat(availability.unavailableRanges())
			.containsExactly(new AccommodationAvailability.DateRange(TODAY.plusDays(2), TODAY.plusDays(3)));
	}

	@Test
	@DisplayName("구간 안에 준비되지 않은 재고가 있으면 503/R026이다")
	void rejectsWindowWithMissingInventory() {
		seed(TODAY, TODAY.plusMonths(3));
		jdbc.update("DELETE FROM accommodation_inventory_day WHERE accommodation_id = ? AND stay_date = ?",
			accommodation, TODAY.plusDays(10));
		at(BEFORE_CHECK_IN);

		assertThatThrownBy(() -> service.getAccommodationAvailability(accommodation))
			.isInstanceOfSatisfying(CoreException.class, exception -> assertThat(exception.getErrorType())
				.isEqualTo(ErrorType.RESERVATION_INVENTORY_NOT_READY));
	}

	@Test
	@DisplayName("달력은 숙소 JPA 조회 한 번과 재고 JDBC 조회 한 번으로 만든다")
	void readsAccommodationOnceAndInventoryOnce() {
		seed(TODAY, TODAY.plusMonths(3));
		at(AT_CHECK_IN);
		entityManager.flush();
		entityManager.clear();
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();

		service.getAccommodationAvailability(accommodation);

		assertThat(statistics.getPrepareStatementCount()).isOne();
		then(inventoryRepository).should().findSnapshot(anyLong(), any(), any());
	}

	private void at(Instant instant) {
		given(clock.instant()).willReturn(instant);
	}

	private void seed(LocalDate startInclusive, LocalDate endExclusive) {
		inventoryRepository.seedMissingDays(accommodation, startInclusive.datesUntil(endExclusive).toList());
	}

	private void occupy(LocalDate checkIn, LocalDate checkOut) {
		// 확정 예약의 만료 시각은 결제 전 HOLD 때의 값이라 이미 지남
		long reservation = reservation(checkIn, checkOut, "CONFIRMED", BEFORE_CHECK_IN.minusSeconds(3600));
		jdbc.update("UPDATE accommodation_inventory_day SET state = 'OCCUPIED', reservation_id = ? "
			+ "WHERE accommodation_id = ? AND stay_date >= ? AND stay_date < ?", reservation, accommodation, checkIn,
			checkOut);
	}

	private void hold(LocalDate checkIn, LocalDate checkOut, Instant expiresAt) {
		long reservation = reservation(checkIn, checkOut, "PAYMENT_PENDING", expiresAt);
		jdbc.update("UPDATE accommodation_inventory_day SET state = 'HOLD', reservation_id = ?, hold_expires_at = ? "
			+ "WHERE accommodation_id = ? AND stay_date >= ? AND stay_date < ?", reservation, utc(expiresAt),
			accommodation, checkIn, checkOut);
	}

	private long reservation(LocalDate checkIn, LocalDate checkOut, String status, Instant expiresAt) {
		jdbc.update("""
			INSERT INTO reservation (reservation_uid, reservation_code, accommodation_id, guest_id,
				check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id,
				guest_count, total_price, discount_amount, currency, status, expires_at, created_at, updated_at)
			VALUES (UUID_TO_BIN(UUID()), ?, ?, ?, ?, ?, ?, ?, 'Asia/Seoul', 2, 200000, 0, 'KRW', ?, ?, NOW(6), NOW(6))
			""", UUID.randomUUID().toString().substring(0, 10), accommodation, guest, checkIn, checkOut,
			checkIn.atTime(6, 0), checkOut.atTime(2, 0), status, utc(expiresAt));
		return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
	}

	private static LocalDateTime utc(Instant instant) {
		return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
	}
}
