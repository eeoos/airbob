package kr.kro.airbob.core.domain.reservation.policy;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

public final class ReservationStayPricePolicy {

	private ReservationStayPricePolicy() {}

	public static StayPrice calculate(long nightlyPrice, LocalDate checkInDate, LocalDate checkOutDate) {
		long nights = ChronoUnit.DAYS.between(checkInDate, checkOutDate);
		if (nights <= 0) {
			throw new CoreException(ErrorType.INVALID_RESERVATION_DATE);
		}
		return new StayPrice(
			nightlyPrice,
			nights,
			Math.multiplyExact(nightlyPrice, nights));
	}

	public record StayPrice(
		long nightlyPrice,
		long nights,
		long subtotal) {
	}
}
