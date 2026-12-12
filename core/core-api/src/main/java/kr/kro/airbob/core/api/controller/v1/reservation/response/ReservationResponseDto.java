package kr.kro.airbob.core.api.controller.v1.reservation.response;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AddressResponseDto;
import kr.kro.airbob.core.api.controller.v1.member.response.MemberResponseDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentResponseDto;
import kr.kro.airbob.core.domain.reservation.GuestReservationDetail;
import kr.kro.airbob.core.domain.reservation.GuestReservationDetailProjection;
import kr.kro.airbob.core.domain.reservation.GuestReservationListProjection;
import kr.kro.airbob.core.domain.reservation.GuestReservationPage;
import kr.kro.airbob.core.domain.reservation.HostReservationDetailProjection;
import kr.kro.airbob.core.domain.reservation.HostReservationListProjection;
import kr.kro.airbob.core.domain.reservation.HostReservationPage;
import kr.kro.airbob.core.domain.reservation.ReservationHoldRelease;
import kr.kro.airbob.core.domain.reservation.ReservationPaymentAttempt;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteDetail;
import kr.kro.airbob.core.domain.reservation.ReservationReady;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ReservationResponseDto {

	@Builder
	public record Quote(
		UUID quoteUid,
		Long accommodationId,
		String orderName,
		LocalDate checkIn,
		LocalDate checkOut,
		Integer guestCount,
		Long nightlyPrice,
		Long nights,
		Long subtotal,
		Long discountAmount,
		Long amount,
		String currency,
		boolean paymentRequired,
		boolean inventoryHeld,
		Instant serverTime) {
		public static Quote from(ReservationQuoteDetail quote) {
			return Quote.builder()
				.quoteUid(quote.quoteUid())
				.accommodationId(quote.accommodationId())
				.orderName(quote.orderName())
				.checkIn(quote.checkIn())
				.checkOut(quote.checkOut())
				.guestCount(quote.guestCount())
				.nightlyPrice(quote.nightlyPrice())
				.nights(quote.nights())
				.subtotal(quote.subtotal())
				.discountAmount(quote.discountAmount())
				.amount(quote.amount())
				.currency(quote.currency())
				.paymentRequired(quote.paymentRequired())
				.inventoryHeld(false)
				.serverTime(quote.serverTime())
				.build();
		}
	}

	@Builder
	public record Ready(
		String reservationUid,
		String orderName,
		LocalDate checkIn,
		LocalDate checkOut,
		Integer guestCount,
		Long subtotal,
		Long discountAmount,
		Long amount,
		String currency,
		ReservationStatus status,
		boolean paymentRequired,
		boolean paymentAllowed,
		Instant holdExpiresAt,
		Instant serverTime,
		String customerEmail,
		String customerName) {
		public static Ready from(ReservationReady ready) {
			return Ready.builder()
				.reservationUid(ready.reservationUid().toString())
				.orderName(ready.orderName())
				.checkIn(ready.checkIn())
				.checkOut(ready.checkOut())
				.guestCount(ready.guestCount())
				.subtotal(ready.subtotal())
				.discountAmount(ready.discountAmount())
				.amount(ready.amount())
				.currency(ready.currency())
				.status(ready.status())
				.paymentRequired(ready.paymentRequired())
				.paymentAllowed(ready.paymentAllowed())
				.holdExpiresAt(ready.holdExpiresAt())
				.serverTime(ready.serverTime())
				.customerEmail(ready.customerEmail())
				.customerName(ready.customerName())
				.build();
		}
	}

	public record HoldRelease(
		String reservationUid,
		ReservationStatus status,
		boolean releasedNow,
		Instant serverTime) {
		public static HoldRelease from(ReservationHoldRelease release) {
			return new HoldRelease(
				release.reservationUid().toString(),
				release.status(),
				release.releasedNow(),
				release.serverTime());
		}
	}

	public record PaymentAttemptReady(
		UUID paymentAttemptId,
		String orderId,
		long amount,
		String currency,
		Instant holdExpiresAt,
		long remainingSeconds,
		Instant serverTime) {
		public static PaymentAttemptReady from(ReservationPaymentAttempt attempt) {
			return new PaymentAttemptReady(
				attempt.paymentAttemptId(),
				attempt.reservationUid().toString(),
				attempt.amount(),
				attempt.currency(),
				attempt.holdExpiresAt(),
				attempt.remainingSeconds(),
				attempt.serverTime());
		}
	}

	@Builder
	public record GuestReservationInfo(
		long reservationId,
		String reservationUid,
		LocalDate checkInDate,
		LocalDate checkOutDate,
		String timeZoneId,
		ReservationStatus status,
		Instant createdAt,
		AccommodationResponseDto.AccommodationBasicInfo accommodation) {
		public static GuestReservationInfo from(GuestReservationPage.Item item) {
			GuestReservationListProjection reservation = item.reservation();
			return GuestReservationInfo.builder()
				.reservationId(reservation.id())
				.reservationUid(reservation.reservationUid().toString())
				.checkInDate(reservation.checkInDate())
				.checkOutDate(reservation.checkOutDate())
				.timeZoneId(reservation.timeZoneId())
				.status(item.status())
				.createdAt(toUtcInstant(reservation.createdAt()))
				.accommodation(new AccommodationResponseDto.AccommodationBasicInfo(
					reservation.accommodationId(), reservation.accommodationName(),
					reservation.accommodationThumbnailUrl()))
				.build();
		}
	}

	@Builder
	public record GuestReservationInfos(
		List<GuestReservationInfo> reservations,
		CursorResponse.PageInfo pageInfo) {
		public static GuestReservationInfos from(GuestReservationPage page) {
			return GuestReservationInfos.builder()
				.reservations(page.reservations().stream().map(GuestReservationInfo::from).toList())
				.pageInfo(page.pageInfo())
				.build();
		}
	}

	@Builder
	public record GuestDetail(
		String reservationUid,
		String reservationCode,
		ReservationStatus status,
		boolean paymentAllowed,
		Instant holdExpiresAt,
		Instant serverTime,
		Instant createdAt,
		Integer guestCount,
		LocalDateTime checkInDateTime,
		LocalDateTime checkOutDateTime,
		String timeZoneId,
		LocalTime checkInTime,
		LocalTime checkOutTime,
		String requestMessage,
		Boolean canWriteReview,
		AccommodationResponseDto.AccommodationBasicInfo accommodation,
		AddressResponseDto.AddressInfo address,
		AddressResponseDto.Coordinate coordinate,
		MemberResponseDto.MemberInfo host,
		PaymentResponseDto.GuestPaymentInfo payment) {
		public static GuestDetail from(GuestReservationDetail guestDetail) {
			GuestReservationDetailProjection detail = guestDetail.detail();
			ZoneId timeZone = ZoneId.of(detail.timeZoneId());
			LocalDateTime checkInDateTime = LocalDateTime.ofInstant(detail.checkInAt(), timeZone);
			LocalDateTime checkOutDateTime = LocalDateTime.ofInstant(detail.checkOutAt(), timeZone);
			boolean fullAddressVisible = guestDetail.fullAddressVisible();

			return GuestDetail.builder()
				.reservationUid(detail.reservationUid().toString())
				.reservationCode(detail.reservationCode())
				.status(guestDetail.status())
				.paymentAllowed(guestDetail.paymentAllowed())
				.holdExpiresAt(detail.status() == ReservationStatus.PAYMENT_PENDING ? detail.expiresAt() : null)
				.serverTime(guestDetail.serverTime())
				.createdAt(toUtcInstant(detail.createdAt()))
				.guestCount(detail.guestCount())
				.checkInDateTime(checkInDateTime)
				.checkOutDateTime(checkOutDateTime)
				.timeZoneId(detail.timeZoneId())
				.checkInTime(checkInDateTime.toLocalTime())
				.checkOutTime(checkOutDateTime.toLocalTime())
				.requestMessage(detail.requestMessage())
				.canWriteReview(guestDetail.canWriteReview())
				.accommodation(new AccommodationResponseDto.AccommodationBasicInfo(
					detail.accommodationId(), detail.accommodationName(), detail.accommodationThumbnailUrl()))
				.address(new AddressResponseDto.AddressInfo(detail.country(), detail.state(), detail.city(),
					detail.district(), fullAddressVisible ? detail.street() : null,
					fullAddressVisible ? detail.addressDetail() : null,
					fullAddressVisible ? detail.postalCode() : null))
				.coordinate(fullAddressVisible
					? new AddressResponseDto.Coordinate(detail.latitude(), detail.longitude())
					: new AddressResponseDto.Coordinate(null, null))
				.host(new MemberResponseDto.MemberInfo(detail.hostNickname(),
					detail.hostThumbnailImageUrl()))
				.payment(detail.paymentId() == null ? null : new PaymentResponseDto.GuestPaymentInfo(
					detail.paymentMethod().getDescription(), detail.paymentAmount(),
					detail.paymentStatus(), detail.paymentApprovedAt()))
				.build();
		}
	}

	@Builder
	public record HostReservationInfo(
		String reservationUid,
		String reservationCode,
		Long totalPrice,
		String currency,
		int guestCount,
		LocalDate checkInDate,
		LocalDate checkOutDate,
		String timeZoneId,
		ReservationStatus status,
		Instant createdAt,
		MemberResponseDto.MemberInfo guest,
		AccommodationResponseDto.AccommodationBasicInfo accommodation) {
		public static HostReservationInfo from(HostReservationListProjection reservation) {
			return HostReservationInfo.builder()
				.reservationUid(reservation.reservationUid().toString())
				.reservationCode(reservation.reservationCode())
				.totalPrice(reservation.totalPrice())
				.currency(reservation.currency())
				.guestCount(reservation.guestCount())
				.checkInDate(reservation.checkInDate())
				.checkOutDate(reservation.checkOutDate())
				.timeZoneId(reservation.timeZoneId())
				.status(reservation.status())
				.createdAt(toUtcInstant(reservation.createdAt()))
				.guest(new MemberResponseDto.MemberInfo(
					reservation.guestNickname(), reservation.guestThumbnailImageUrl()))
				.accommodation(new AccommodationResponseDto.AccommodationBasicInfo(
					reservation.accommodationId(), reservation.accommodationName(),
					reservation.accommodationThumbnailUrl()))
				.build();
		}
	}

	@Builder
	public record HostReservationInfos(
		List<HostReservationInfo> reservations,
		CursorResponse.PageInfo pageInfo) {
		public static HostReservationInfos from(HostReservationPage page) {
			return HostReservationInfos.builder()
				.reservations(page.reservations().stream().map(HostReservationInfo::from).toList())
				.pageInfo(page.pageInfo())
				.build();
		}
	}

	@Builder
	public record HostDetail(
		String reservationUid,
		String reservationCode,
		ReservationStatus status,
		Instant createdAt,
		Integer guestCount,
		LocalDateTime checkInDateTime,
		LocalDateTime checkOutDateTime,
		String timeZoneId,
		String requestMessage,
		AccommodationResponseDto.AccommodationBasicInfo accommodation,
		AddressResponseDto.AddressInfo address,
		MemberResponseDto.MemberInfo guest,
		PaymentResponseDto.HostPaymentInfo payment) {
		public static HostDetail from(HostReservationDetailProjection detail) {
			ZoneId timeZone = ZoneId.of(detail.timeZoneId());
			return HostDetail.builder()
				.reservationUid(detail.reservationUid().toString())
				.reservationCode(detail.reservationCode())
				.status(detail.status())
				.createdAt(toUtcInstant(detail.createdAt()))
				.guestCount(detail.guestCount())
				.checkInDateTime(LocalDateTime.ofInstant(detail.checkInAt(), timeZone))
				.checkOutDateTime(LocalDateTime.ofInstant(detail.checkOutAt(), timeZone))
				.timeZoneId(detail.timeZoneId())
				.requestMessage(detail.requestMessage())
				.accommodation(new AccommodationResponseDto.AccommodationBasicInfo(
					detail.accommodationId(), detail.accommodationName(), detail.accommodationThumbnailUrl()))
				.address(new AddressResponseDto.AddressInfo(detail.country(), detail.state(), detail.city(),
					detail.district(), detail.street(), detail.addressDetail(), detail.postalCode()))
				.guest(new MemberResponseDto.MemberInfo(
					detail.guestNickname(), detail.guestThumbnailImageUrl()))
				.payment(
					detail.paymentAmount() == null ? null
						: new PaymentResponseDto.HostPaymentInfo(detail.paymentAmount()))
				.build();
		}
	}

	private static Instant toUtcInstant(LocalDateTime dateTime) {
		return dateTime == null ? null : dateTime.toInstant(ZoneOffset.UTC);
	}
}
