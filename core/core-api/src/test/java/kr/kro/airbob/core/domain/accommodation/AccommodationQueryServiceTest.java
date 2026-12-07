package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCache;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.accommodation.repository.projection.AccommodationBookingProjection;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationAvailabilityReader;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindow;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 조회 서비스 단위 테스트")
class AccommodationQueryServiceTest {
	private static final String DEFAULT_TIME_ZONE_ID = "Asia/Seoul";
	private static final Instant AVAILABILITY_QUERIED_AT = Instant.parse("2026-08-12T00:00:00Z");
	private static final LocalDate BOOKING_WINDOW_START = LocalDate.of(2026, 8, 12);
	private static final BookingWindow BOOKING_WINDOW = BookingWindow.startingOn(BOOKING_WINDOW_START);

	@Mock
	private AccommodationRepository accommodationRepository;
	@Mock
	private ReservationInventoryManager inventoryManager;
	@Mock
	private CursorPageInfoCreator cursorPageInfoCreator;
	@Mock
	private BookingWindowProvider bookingWindowProvider;
	@Mock
	private AccommodationDetailReader accommodationDetailReader;
	@Mock
	private AccommodationDetailCache accommodationDetailCache;
	@Mock
	private Clock clock;

	private AccommodationQueryService accommodationQueryService;

	@BeforeEach
	void setUp() {
		accommodationQueryService = new AccommodationQueryService(new AccommodationReader(accommodationRepository),
			new ReservationAvailabilityReader(bookingWindowProvider, inventoryManager, clock), cursorPageInfoCreator,
			accommodationDetailReader, accommodationDetailCache);
	}

	@Test
	@DisplayName("비로그인 숙소 상세 조회는 찜 여부를 조회하지 않고 false를 반환한다")
	void anonymousAccommodationDetailSkipsWishlistLookup() {
		givenCachedAccommodation(1L);

		AccommodationResponseDto.DetailInfo response = AccommodationResponseDto.DetailInfo
			.from(accommodationQueryService.getAccommodation(1L, null));

		assertThat(response.isInWishlist()).isFalse();
		then(accommodationDetailReader).should(never()).isInWishlist(anyLong(), anyLong());
	}

	@Test
	@DisplayName("로그인 숙소 상세 조회는 현재 회원과 숙소 ID로 찜 여부를 조회한다")
	void authenticatedAccommodationDetailUsesViewerIdForWishlistLookup() {
		givenCachedAccommodation(1L);
		given(accommodationDetailReader.isInWishlist(1L, 7L)).willReturn(true);

		AccommodationResponseDto.DetailInfo response = AccommodationResponseDto.DetailInfo
			.from(accommodationQueryService.getAccommodation(1L, 7L));

		assertThat(response.isInWishlist()).isTrue();
		then(accommodationDetailReader).should().isInWishlist(1L, 7L);
	}

	@Test
	@DisplayName("숙소 예약 가능 조회는 숙소 현지 시간대의 예약 가능 기간을 반환한다")
	void accommodationAvailabilityUsesBookingWindowForAccommodationTimeZone() {
		BookingWindow newYorkWindow = BookingWindow.startingOn(LocalDate.of(2026, 8, 11));
		givenPublishedAccommodationAvailability(1L, "America/New_York", newYorkWindow);

		AccommodationResponseDto.Availability response = AccommodationResponseDto.Availability
			.from(accommodationQueryService.getAccommodationAvailability(1L));

		assertThat(response.bookingWindowStartInclusive()).isEqualTo(LocalDate.of(2026, 8, 11));
		assertThat(response.bookingWindowEndExclusive()).isEqualTo(LocalDate.of(2026, 11, 11));
		then(bookingWindowProvider).should().currentFor("America/New_York");
	}

	@Test
	@DisplayName("숙소 상세 조회는 예약 정보를 조회하지 않는다")
	void accommodationDetailSkipsAvailabilityLookup() {
		givenCachedAccommodation(1L);

		AccommodationResponseDto.DetailInfo.from(accommodationQueryService.getAccommodation(1L, null));

		then(accommodationDetailCache).should().getOrLoad(eq(1L), any());
		then(bookingWindowProvider).shouldHaveNoInteractions();
		then(inventoryManager).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("숙소 예약 가능 조회는 3개월 inventory snapshot을 숙소 ID와 조회 시각으로 조회한다")
	void accommodationAvailabilityUsesAccommodationIdForInventory() {
		givenPublishedAccommodationAvailability(1L);

		AccommodationResponseDto.Availability response = AccommodationResponseDto.Availability
			.from(accommodationQueryService.getAccommodationAvailability(1L));
		ArgumentCaptor<LocalDate> windowStartCaptor = ArgumentCaptor.forClass(LocalDate.class);
		ArgumentCaptor<LocalDate> windowEndCaptor = ArgumentCaptor.forClass(LocalDate.class);

		then(inventoryManager).should().findUnavailableRangesSnapshot(
			eq(1L), windowStartCaptor.capture(), windowEndCaptor.capture(),
			eq(AVAILABILITY_QUERIED_AT));
		assertThat(windowEndCaptor.getValue()).isEqualTo(windowStartCaptor.getValue().plusMonths(3));
		assertThat(response.bookingWindowStartInclusive())
			.isEqualTo(windowStartCaptor.getValue());
		assertThat(response.bookingWindowEndExclusive())
			.isEqualTo(windowEndCaptor.getValue());
	}

	@Test
	@DisplayName("숙소 예약 가능 조회는 숙박일을 펼치지 않고 checkout 제외 구간으로 반환한다")
	void accommodationAvailabilityReturnsRangeWithoutExpandingDates() {
		Long accommodationId = 1L;
		LocalDate today = BOOKING_WINDOW_START;
		givenPublishedAccommodationAvailability(accommodationId);
		given(inventoryManager.findUnavailableRangesSnapshot(
			eq(accommodationId), any(LocalDate.class), any(LocalDate.class), any(Instant.class)))
			.willReturn(List.of(new ReservationInventoryManager.UnavailableRange(
				today.plusDays(1),
				today.plusDays(4))));

		AccommodationResponseDto.Availability response = AccommodationResponseDto.Availability
			.from(accommodationQueryService.getAccommodationAvailability(accommodationId));

		assertThat(response.bookingWindowEndExclusive()).isEqualTo(today.plusMonths(3));
		assertThat(response.unavailableRanges()).containsExactly(
			new AccommodationResponseDto.UnavailableDateRange(today.plusDays(1), today.plusDays(4)));
	}

	@Test
	@DisplayName("inventory snapshot이 반환한 연속 점유 구간을 API 불가 구간으로 매핑한다")
	void accommodationAvailabilityMapsInventoryUnavailableRanges() {
		Long accommodationId = 1L;
		LocalDate windowStart = BOOKING_WINDOW_START;
		LocalDate windowEndExclusive = windowStart.plusMonths(3);
		givenPublishedAccommodationAvailability(accommodationId);
		given(inventoryManager.findUnavailableRangesSnapshot(
			eq(accommodationId), any(LocalDate.class), any(LocalDate.class), any(Instant.class)))
			.willReturn(List.of(
				new ReservationInventoryManager.UnavailableRange(
					windowStart,
					windowStart.plusDays(6)),
				new ReservationInventoryManager.UnavailableRange(
					windowEndExclusive.minusDays(1),
					windowEndExclusive)));

		AccommodationResponseDto.Availability response = AccommodationResponseDto.Availability
			.from(accommodationQueryService.getAccommodationAvailability(accommodationId));

		assertThat(response.unavailableRanges()).containsExactly(
			new AccommodationResponseDto.UnavailableDateRange(windowStart, windowStart.plusDays(6)),
			new AccommodationResponseDto.UnavailableDateRange(
				windowEndExclusive.minusDays(1), windowEndExclusive));
	}

	@Test
	@DisplayName("게시되지 않은 숙소의 예약 가능 정보는 조회할 수 없다")
	void accommodationAvailabilityRequiresPublishedAccommodation() {
		given(accommodationRepository.findBookingProjectionByIdAndStatus(
			1L, AccommodationStatus.PUBLISHED)).willReturn(Optional.empty());

		assertThatThrownBy(
			() -> AccommodationResponseDto.Availability
				.from(accommodationQueryService.getAccommodationAvailability(1L)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));
		then(bookingWindowProvider).shouldHaveNoInteractions();
		then(inventoryManager).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("호스트 숙소 상세 조회는 이미지를 숙소 ID로 조회한다")
	void hostAccommodationDetailUsesAccommodationIdForImages() {
		HostAccommodationDetailProjection accommodation = mock(HostAccommodationDetailProjection.class);
		given(accommodationRepository.findWithDetailsByIdAndHostId(1L, 7L))
			.willReturn(Optional.of(accommodation));
		given(accommodationDetailReader.readAmenities(1L)).willReturn(List.of());
		given(accommodationDetailReader.readImages(1L)).willReturn(List.of());

		AccommodationResponseDto.HostDetail.from(accommodationQueryService.getHostAccommodationDetail(1L, 7L));

		then(accommodationDetailReader).should().readImages(1L);
	}

	private void givenCachedAccommodation(Long accommodationId) {
		AccommodationDetailSnapshot snapshot = new AccommodationDetailSnapshot(
			accommodationId, "숙소", null, null, null, null, null, null,
			DEFAULT_TIME_ZONE_ID, null, null, null, null, List.of(), List.of(), null);
		given(accommodationDetailCache.getOrLoad(eq(accommodationId), any())).willReturn(snapshot);
	}

	private void givenPublishedAccommodationAvailability(Long accommodationId) {
		givenPublishedAccommodationAvailability(accommodationId, DEFAULT_TIME_ZONE_ID, BOOKING_WINDOW);
	}

	private void givenPublishedAccommodationAvailability(
		Long accommodationId,
		String timeZoneId,
		BookingWindow bookingWindow) {
		given(accommodationRepository.findBookingProjectionByIdAndStatus(
			accommodationId, AccommodationStatus.PUBLISHED))
			.willReturn(Optional.of(new AccommodationBookingProjection(timeZoneId)));
		given(bookingWindowProvider.currentFor(timeZoneId)).willReturn(bookingWindow);
		given(clock.instant()).willReturn(AVAILABILITY_QUERIED_AT);
	}
}
