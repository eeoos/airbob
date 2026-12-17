package kr.kro.airbob.core.domain.accommodation;

import java.time.LocalTime;

public record AccommodationBookingProjection(
	String timeZoneId,
	LocalTime checkInTime) {
}
