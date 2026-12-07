package kr.kro.airbob.core.api.controller.v1.reservation.request;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.reservation.NewReservationQuote;
import kr.kro.airbob.core.domain.reservation.ReservationCheckout;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ReservationRequestDto {

	public record Quote(
		@NotNull @Positive Long accommodationId,

		@NotNull LocalDate checkInDate,

		@NotNull LocalDate checkOutDate,

		@NotNull @Positive Integer guestCount,

		@Positive Long couponId) {
		public NewReservationQuote toNewQuote() {
			return new NewReservationQuote(accommodationId, checkInDate, checkOutDate, guestCount, couponId);
		}
	}

	public record Checkout(
		@NotNull UUID quoteUid,

		@Size(max = 255) String requestMessage) {
		public ReservationCheckout toCheckout() {
			return new ReservationCheckout(quoteUid, requestMessage);
		}
	}
}
