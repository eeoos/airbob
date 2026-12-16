package kr.kro.airbob.core.domain.accommodation.location;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import kr.kro.airbob.client.google.GoogleGeocodeResponse;
import kr.kro.airbob.client.google.GoogleGeocodingClient;
import lombok.extern.slf4j.Slf4j;

/**
 * HTTP 전송은 {@link GoogleGeocodingClient}(clients:client-google-geocoding) 담당
 * 이 어댑터는 사용 여부 설정, {@code OK} 상태 확인, 실패를 {@link GeocodeResult#fail()}로 바꾸는 일 담당
 */
@Component
@Slf4j
public class GoogleGeocodingAdapter implements GeocodingGateway {

	public static final String OK = "OK";
	private final GoogleGeocodingClient googleGeocodingClient;
	private final boolean enabled;

	public GoogleGeocodingAdapter(GoogleGeocodingClient googleGeocodingClient,
		@Value("${google.api.enabled:true}")
		boolean enabled) {
		this.googleGeocodingClient = googleGeocodingClient;
		this.enabled = enabled;
	}

	@Override
	public GeocodeResult getCoordinates(String address) {
		if (!enabled) {
			return GeocodeResult.fail();
		}

		try {
			GoogleGeocodeResponse response = googleGeocodingClient.geocode(address);

			if (response != null && OK.equals(response.getStatus()) && !response.getResults().isEmpty()) {
				GoogleGeocodeResponse.Result result = response.getResults().getFirst();

				return buildGeocodeResult(result);
			} else {
				// 주소는 호스트 입력이라 로그에서 제외, 주소의 줄바꿈이 가짜 로그 줄을 만들 수 있음
				log.warn("Geocoding failed: status={}", response != null ? response.getStatus() : "null");
				return GeocodeResult.fail();
			}
		} catch (Exception e) {
			log.error("Geocoding API call failed", e);
			return GeocodeResult.fail();
		}
	}

	private GeocodeResult buildGeocodeResult(GoogleGeocodeResponse.Result result) {
		GoogleGeocodeResponse.Geometry.Location location = result.geometry().location();

		return GeocodeResult.success(
			location.lat(),
			location.lng());
	}

}
