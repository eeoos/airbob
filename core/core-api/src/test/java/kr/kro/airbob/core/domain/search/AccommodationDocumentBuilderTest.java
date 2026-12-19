package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationAmenityReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReviewSummary;
import kr.kro.airbob.core.domain.accommodation.AccommodationReviewSummaryReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.Address;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationAmenityRepository;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationReviewSummaryRepository;
import kr.kro.airbob.core.domain.reservation.ReservationDateRange;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.reservation.policy.ReservationIndexingWindow;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;

@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 검색 문서 빌더 단위 테스트")
class AccommodationDocumentBuilderTest {

	@Mock
	private AccommodationRepository accommodationRepository;

	@Mock
	private AccommodationAmenityRepository amenityRepository;

	@Mock
	private ReservationRepository reservationRepository;

	@Mock
	private AccommodationReviewSummaryRepository reviewSummaryRepository;

	@Mock
	private BookingWindowProvider bookingWindowProvider;

	private AccommodationDocumentBuilder documentBuilder;

	@BeforeEach
	void setUp() {
		documentBuilder = new AccommodationDocumentBuilder(new AccommodationReader(accommodationRepository),
			new AccommodationAmenityReader(amenityRepository),
			new ReservationReader(reservationRepository), new AccommodationReviewSummaryReader(reviewSummaryRepository),
			bookingWindowProvider);
	}

	@Test
	@DisplayName("검색 대상이 아닌 숙소는 부가 필드/연관 projection 없이 상태만 반환한다")
	void skipsFullProjectionForUnpublishedAccommodation() {
		UUID accommodationUid = UUID.fromString(
			"89122b09-3d6f-482d-9a44-76948db7a7c7");
		Accommodation unpublished = Accommodation.builder()
			.accommodationUid(accommodationUid)
			.status(AccommodationStatus.UNPUBLISHED)
			.build();
		given(accommodationRepository.findWithDetailsByAccommodationUid(accommodationUid))
			.willReturn(Optional.of(unpublished));

		AccommodationDocument document = documentBuilder.buildAccommodationDocument(accommodationUid);

		assertThat(document.id()).isEqualTo(accommodationUid.toString());
		assertThat(document.status()).isEqualTo(AccommodationStatus.UNPUBLISHED.name());
		then(amenityRepository).shouldHaveNoInteractions();
		then(reservationRepository).shouldHaveNoInteractions();
		then(reviewSummaryRepository).shouldHaveNoInteractions();
		then(bookingWindowProvider).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("예약 범위는 숙소 UID로 조회하고 병합, 중복 제거, 정렬 없이 날짜 범위로, 리뷰 집계는 건수와 평균으로 변환한다")
	void preserveEachReservationRangeFromUidProjection() {
		UUID accommodationUid = UUID.fromString("8df7d116-42d1-44f4-87f5-ab87295caf23");
		ReservationIndexingWindow window = new ReservationIndexingWindow(
			LocalDate.of(2026, 8, 11), LocalDate.of(2026, 11, 13));
		Accommodation accommodation = Accommodation.builder()
			.id(41L)
			.accommodationUid(accommodationUid)
			.name("Range House")
			.description("Reservation range test fixture")
			.basePrice(150_000L)
			.currency("KRW")
			.type("HOUSE")
			.status(AccommodationStatus.PUBLISHED)
			.timeZoneId("Asia/Seoul")
			.checkInTime(LocalTime.of(14, 30))
			.thumbnailUrl("https://cdn.example.com/41.png")
			.createdAt(LocalDateTime.of(2026, 8, 1, 9, 0))
			.address(Address.builder()
				.country("KR")
				.state("Seoul")
				.city("Seoul")
				.district("Jongno")
				.street("Sejong-daero")
				.detail("110")
				.postalCode("03172")
				.latitude(37.5665)
				.longitude(126.9780)
				.build())
			.occupancyPolicy(OccupancyPolicy.builder()
				.maxOccupancy(4)
				.infantOccupancy(1)
				.petOccupancy(0)
				.build())
			.build();
		List<ReservationDateRange> projectedRanges = List.of(
			new ReservationDateRange(
				LocalDate.of(2026, 8, 12),
				LocalDate.of(2026, 8, 15)),
			new ReservationDateRange(
				LocalDate.of(2026, 8, 12),
				LocalDate.of(2026, 8, 15)),
			new ReservationDateRange(
				LocalDate.of(2026, 8, 10),
				LocalDate.of(2026, 8, 13)));
		given(accommodationRepository.findWithDetailsByAccommodationUid(accommodationUid))
			.willReturn(Optional.of(accommodation));
		given(bookingWindowProvider.currentIndexingWindow()).willReturn(window);
		given(reservationRepository
			.findActiveReservationRangesByAccommodationId(
				accommodation.getId(), window.startInclusive(), window.endExclusive()))
			.willReturn(projectedRanges);
		given(reviewSummaryRepository.findByAccommodationAccommodationUid(accommodationUid))
			.willReturn(Optional.of(AccommodationReviewSummary.builder()
				.totalReviewCount(3).averageRating(new BigDecimal("4.33")).build()));

		AccommodationDocument document = documentBuilder.buildAccommodationDocument(accommodationUid);

		assertThat(document.reservationRanges()).containsExactly(
			new AccommodationDocument.DateRange(
				LocalDate.of(2026, 8, 12), LocalDate.of(2026, 8, 15)),
			new AccommodationDocument.DateRange(
				LocalDate.of(2026, 8, 12), LocalDate.of(2026, 8, 15)),
			new AccommodationDocument.DateRange(
				LocalDate.of(2026, 8, 10), LocalDate.of(2026, 8, 13)));
		assertThat(document.createdAt()).isEqualTo(Instant.parse("2026-08-01T09:00:00Z"));
		assertThat(document.timeZoneId()).isEqualTo("Asia/Seoul");
		assertThat(document.checkInTime()).isEqualTo(LocalTime.of(14, 30));
		// 유형 코드는 공통 코드의 활성 여부와 관계없이 저장된 값 그대로
		assertThat(document).extracting(AccommodationDocument::id, AccommodationDocument::accommodationId,
			AccommodationDocument::name, AccommodationDocument::thumbnailUrl, AccommodationDocument::type,
			AccommodationDocument::basePrice, AccommodationDocument::currency, AccommodationDocument::status)
			.containsExactly(accommodationUid.toString(), 41L, "Range House", "https://cdn.example.com/41.png",
				"HOUSE", 150_000L, "KRW", "PUBLISHED");
		assertThat(document).extracting(AccommodationDocument::country, AccommodationDocument::state,
			AccommodationDocument::city, AccommodationDocument::district, AccommodationDocument::street,
			AccommodationDocument::addressDetail, AccommodationDocument::postalCode)
			.containsExactly("KR", "Seoul", "Seoul", "Jongno", "Sejong-daero", "110", "03172");
		assertThat(document.location()).isEqualTo(new AccommodationDocument.Location(37.5665, 126.9780));
		assertThat(document).extracting(AccommodationDocument::maxGuests, AccommodationDocument::maxInfants,
			AccommodationDocument::maxPets).containsExactly(4, 1, 0);
		assertThat(document.reviewCount()).isEqualTo(3);
		assertThat(document.averageRating()).isEqualTo(4.33);
		then(reservationRepository).should()
			.findActiveReservationRangesByAccommodationId(
				accommodation.getId(), window.startInclusive(), window.endExclusive());
	}

	@Test
	@DisplayName("리뷰 집계가 없는 숙소는 리뷰 0건·평점 0으로 만든다")
	void writesZeroReviewSummaryWithoutAggregate() {
		UUID accommodationUid = UUID.fromString("2c1d0f5e-8b7a-4c3d-9e2f-1a0b9c8d7e6f");
		Accommodation accommodation = Accommodation.builder()
			.id(42L)
			.accommodationUid(accommodationUid)
			.status(AccommodationStatus.PUBLISHED)
			.createdAt(LocalDateTime.of(2026, 8, 1, 9, 0))
			.address(Address.builder().latitude(37.5).longitude(127.0).build())
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(2).infantOccupancy(0).petOccupancy(0).build())
			.build();
		given(accommodationRepository.findWithDetailsByAccommodationUid(accommodationUid))
			.willReturn(Optional.of(accommodation));
		given(bookingWindowProvider.currentIndexingWindow())
			.willReturn(new ReservationIndexingWindow(LocalDate.of(2026, 8, 11), LocalDate.of(2026, 11, 13)));
		given(reviewSummaryRepository.findByAccommodationAccommodationUid(accommodationUid))
			.willReturn(Optional.empty());

		AccommodationDocument document = documentBuilder.buildAccommodationDocument(accommodationUid);

		assertThat(document.reviewCount()).isZero();
		assertThat(document.averageRating()).isZero();
	}
}
