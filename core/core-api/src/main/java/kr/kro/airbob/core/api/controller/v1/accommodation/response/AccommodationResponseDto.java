package kr.kro.airbob.core.api.controller.v1.accommodation.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;

import kr.kro.airbob.core.api.controller.v1.image.response.ImageResponseDto;
import kr.kro.airbob.core.api.controller.v1.member.response.MemberResponseDto;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationDetailSnapshot;
import kr.kro.airbob.core.domain.accommodation.AccommodationReviewSummary;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationDetail;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationDetailProjection;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationPage;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationProjection;
import kr.kro.airbob.core.domain.accommodation.PublicAccommodationDetail;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationAvailability;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AccommodationResponseDto {

	public record Create(
		long id) {
	}

	@Builder
	public record HostAccommodationInfo(
		Long id,
		String name,
		String thumbnailUrl,
		AccommodationStatus status,
		String type,
		AddressResponseDto.AddressSummaryInfo addressSummary,
		// Integer basePrice,
		// ReviewSummary reviewSummary,
		Instant createdAt) {
		public static HostAccommodationInfo from(HostAccommodationProjection accommodation) {
			return HostAccommodationInfo.builder()
				.id(accommodation.id())
				.name(accommodation.name())
				.thumbnailUrl(accommodation.thumbnailUrl())
				.status(accommodation.status())
				.type(accommodation.type())
				.addressSummary(new AddressResponseDto.AddressSummaryInfo(
					accommodation.country(), accommodation.state(), accommodation.city(), accommodation.district()))
				.createdAt(toUtcInstant(accommodation.createdAt()))
				.build();
		}
	}

	@Builder
	public record HostAccommodationInfos(
		List<HostAccommodationInfo> accommodations,
		CursorResponse.PageInfo pageInfo) {
		public static HostAccommodationInfos from(List<HostAccommodationInfo> accommodations,
			CursorResponse.PageInfo pageInfo) {
			return HostAccommodationInfos.builder()
				.accommodations(accommodations)
				.pageInfo(pageInfo)
				.build();
		}

		public static HostAccommodationInfos from(HostAccommodationPage page) {
			return from(page.accommodations().stream().map(HostAccommodationInfo::from).toList(), page.pageInfo());
		}
	}

	@Builder
	public record UnavailableDateRange(
		LocalDate startDate,
		LocalDate endDateExclusive) {
	}

	@Builder
	public record Availability(
		LocalDate bookingWindowStartInclusive,
		LocalDate bookingWindowEndExclusive,
		List<UnavailableDateRange> unavailableRanges) {
		public static Availability from(AccommodationAvailability availability) {
			return new Availability(
				availability.startInclusive(),
				availability.endExclusive(),
				availability.unavailableRanges().stream()
					.map(range -> new UnavailableDateRange(range.startInclusive(), range.endExclusive()))
					.toList());
		}
	}

	@Builder
	public record DetailInfo(
		long id,
		String name,
		String description,
		String type,
		Long basePrice,
		String currency,
		LocalTime checkInTime,
		LocalTime checkOutTime,
		String timeZoneId,

		Boolean isInWishlist,
		AddressResponseDto.AddressSummaryInfo addressSummary,
		AddressResponseDto.Coordinate coordinate,

		MemberResponseDto.MemberInfo host,

		PolicyResponseDto.PolicyInfo policy,

		List<AmenityResponseDto.AmenityInfo> amenities,

		List<ImageResponseDto.ImageInfo> images,

		ReviewSummary reviewSummary

	) {
		public static DetailInfo from(PublicAccommodationDetail detail) {
			return from(detail.detail(), detail.inWishlist());
		}

		public static DetailInfo from(AccommodationDetailSnapshot snapshot, Boolean isInWishlist) {
			return DetailInfo.builder()
				.id(snapshot.id())
				.name(snapshot.name())
				.description(snapshot.description())
				.type(snapshot.type())
				.basePrice(snapshot.basePrice())
				.currency(snapshot.currency())
				.checkInTime(snapshot.checkInTime())
				.checkOutTime(snapshot.checkOutTime())
				.timeZoneId(snapshot.timeZoneId())
				.isInWishlist(isInWishlist)
				.addressSummary(toAddressSummary(snapshot.addressSummary()))
				.coordinate(toCoordinate(snapshot.coordinate()))
				.host(toHost(snapshot.host()))
				.policy(toPolicy(snapshot.policy()))
				.amenities(snapshot.amenities().stream()
					.map(amenity -> new AmenityResponseDto.AmenityInfo(amenity.type(), amenity.count()))
					.toList())
				.images(snapshot.images().stream().map(ImageResponseDto.ImageInfo::from).toList())
				.reviewSummary(toReviewSummary(snapshot.reviewSummary()))
				.build();
		}

		private static AddressResponseDto.AddressSummaryInfo toAddressSummary(
			AccommodationDetailSnapshot.AddressSummary address) {
			return address == null ? null : new AddressResponseDto.AddressSummaryInfo(
				address.country(), address.state(), address.city(), address.district());
		}

		private static AddressResponseDto.Coordinate toCoordinate(AccommodationDetailSnapshot.Coordinate coordinate) {
			return coordinate == null ? null
				: new AddressResponseDto.Coordinate(coordinate.latitude(), coordinate.longitude());
		}

		private static MemberResponseDto.MemberInfo toHost(AccommodationDetailSnapshot.Host host) {
			return host == null ? null
				: new MemberResponseDto.MemberInfo(host.id(), host.nickname(), host.thumbnailImageUrl());
		}

		private static PolicyResponseDto.PolicyInfo toPolicy(AccommodationDetailSnapshot.Policy policy) {
			return policy == null ? null : new PolicyResponseDto.PolicyInfo(
				policy.maxOccupancy(), policy.infantOccupancy(), policy.petOccupancy());
		}

		private static ReviewSummary toReviewSummary(AccommodationDetailSnapshot.ReviewSummary summary) {
			return summary == null ? null : new ReviewSummary(summary.totalCount(), summary.averageRating());
		}

	}

	@Builder
	public record HostDetail(
		long id,
		String name,
		String description,
		String type,
		Long basePrice,
		String currency,
		LocalTime checkInTime,
		LocalTime checkOutTime,
		String timeZoneId,

		AddressResponseDto.AddressInfo address,

		PolicyResponseDto.PolicyInfo policy,

		List<AmenityResponseDto.AmenityInfo> amenities,

		List<ImageResponseDto.ImageInfo> images) {
		public static HostDetail from(HostAccommodationDetail detail) {
			return from(
				detail.accommodation(),
				detail.amenities().stream()
					.map(amenity -> new AmenityResponseDto.AmenityInfo(amenity.type(), amenity.count()))
					.toList(),
				detail.images().stream().map(ImageResponseDto.ImageInfo::from).toList());
		}

		public static HostDetail from(HostAccommodationDetailProjection accommodation,
			List<AmenityResponseDto.AmenityInfo> amenityInfos,
			List<ImageResponseDto.ImageInfo> imageInfos) {

			return HostDetail.builder()
				.id(accommodation.id())
				.name(accommodation.name())
				.description(accommodation.description())
				.type(accommodation.type())
				.basePrice(accommodation.basePrice())
				.currency(accommodation.currency())
				.checkInTime(accommodation.checkInTime())
				.checkOutTime(accommodation.checkOutTime())
				.timeZoneId(accommodation.timeZoneId())
				.address(new AddressResponseDto.AddressInfo(accommodation.country(), accommodation.state(),
					accommodation.city(),
					accommodation.district(), accommodation.street(), accommodation.addressDetail(),
					accommodation.postalCode()))
				.policy(new PolicyResponseDto.PolicyInfo(
					accommodation.maxOccupancy(), accommodation.infantOccupancy(), accommodation.petOccupancy()))
				.amenities(amenityInfos)
				.images(imageInfos)
				.build();
		}
	}

	/**
	 * 예약
	 */
	@Builder
	public record AccommodationBasicInfo(
		long id,
		String name,
		String thumbnailUrl) {
		public static AccommodationBasicInfo from(Accommodation accommodation) {
			return AccommodationBasicInfo.builder()
				.id(accommodation.getId())
				.name(accommodation.getName())
				.thumbnailUrl(accommodation.getThumbnailUrl())
				.build();
		}
	}

	/**
	 * 숙소의 리뷰 요약
	 * 숙소 상세·목록, 위시리스트, 검색 응답의 공용 타입
	 */
	@Builder
	public record ReviewSummary(
		Integer totalCount,
		BigDecimal averageRating) {
		public static ReviewSummary of(Integer totalCount, BigDecimal averageRating) {
			return new ReviewSummary(
				totalCount == null ? 0 : totalCount,
				averageRating == null ? BigDecimal.ZERO : averageRating);
		}

		public static ReviewSummary of(AccommodationReviewSummary summary) {
			if (summary == null) {
				return of(null, null);
			}
			return of(
				summary.getTotalReviewCount(),
				summary.getAverageRating());
		}

	}

	private static Instant toUtcInstant(LocalDateTime dateTime) {
		return dateTime == null ? null : dateTime.toInstant(ZoneOffset.UTC);
	}
}
