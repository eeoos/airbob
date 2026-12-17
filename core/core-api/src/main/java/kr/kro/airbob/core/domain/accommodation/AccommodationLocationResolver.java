package kr.kro.airbob.core.domain.accommodation;

import java.time.ZoneId;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.location.GeocodeResult;
import kr.kro.airbob.core.domain.accommodation.location.GeocodingGateway;
import kr.kro.airbob.core.domain.accommodation.location.TimeZoneResolver;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 숙소 주소를 좌표와 시간대로 바꾸는 구성 요소 */
@Component
@RequiredArgsConstructor
public class AccommodationLocationResolver {

	private final GeocodingGateway geocodingGateway;
	private final TimeZoneResolver timeZoneResolver;

	/**
	 * 새 주소의 좌표와 시간대를 찾아야 하는지 판단
	 * 새 주소가 있고, 지금 주소와 다르거나 저장된 시간대가 없으면 true
	 */
	public boolean needsResolution(Accommodation accommodation, NewAddress newAddress) {
		if (newAddress == null) {
			return false;
		}
		Address currentAddress = accommodation.getAddress();
		return currentAddress == null
			|| currentAddress.isChanged(newAddress)
			|| accommodation.getTimeZoneId() == null;
	}

	/**
	 * 새 주소의 좌표와 시간대
	 * 외부 좌표 변환 서비스를 부르므로 트랜잭션과 숙소 행 잠금 밖에서 호출
	 * 좌표나 시간대를 찾지 못하면 ACCOMMODATION_LOCATION_RESOLUTION_FAILED
	 * 좌표 변환 서비스를 쓸 수 없으면 ACCOMMODATION_LOCATION_SERVICE_UNAVAILABLE
	 */
	public ResolvedLocation resolve(NewAddress newAddress) {
		GeocodeResult result = geocodingGateway.getCoordinates(Address.buildAddressStringForGeocoding(newAddress));
		if (result instanceof GeocodeResult.Unavailable) {
			throw new CoreException(ErrorType.ACCOMMODATION_LOCATION_SERVICE_UNAVAILABLE);
		}
		if (!(result instanceof GeocodeResult.Found found)) {
			throw new CoreException(ErrorType.ACCOMMODATION_LOCATION_RESOLUTION_FAILED);
		}

		ZoneId timeZone = timeZoneResolver.resolve(found.latitude(), found.longitude())
			.orElseThrow(() -> new CoreException(ErrorType.ACCOMMODATION_LOCATION_RESOLUTION_FAILED));
		return new ResolvedLocation(Address.createAddress(newAddress, found.latitude(), found.longitude()), timeZone);
	}

	/** 아직 저장하지 않은 주소와 그 시간대 */
	public record ResolvedLocation(Address address, ZoneId timeZone) {
	}
}
