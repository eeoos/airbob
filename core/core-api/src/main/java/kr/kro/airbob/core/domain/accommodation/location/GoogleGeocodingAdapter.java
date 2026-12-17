package kr.kro.airbob.core.domain.accommodation.location;

import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import kr.kro.airbob.client.google.GoogleGeocodeResponse;
import kr.kro.airbob.client.google.GoogleGeocodingClient;
import lombok.extern.slf4j.Slf4j;

/**
 * HTTP 전송은 {@link GoogleGeocodingClient}(clients:client-google-geocoding) 담당
 * 이 어댑터는 사용 여부 설정과 Google 응답을 {@link GeocodeResult}로 바꾸는 일 담당
 * 주소 때문에 실패한 응답(ZERO_RESULTS, INVALID_REQUEST, 결과가 빈 OK)은 {@link GeocodeResult.NotFound}
 * 그 밖의 상태, 본문 없음, 전송 실패, 사용 꺼짐은 같은 요청을 다시 보내면 성공할 수 있어 {@link GeocodeResult.Unavailable}
 */
@Component
@Slf4j
public class GoogleGeocodingAdapter implements GeocodingGateway {

	private static final String OK = "OK";
	private static final Set<String> ADDRESS_FAILURE_STATUSES = Set.of("ZERO_RESULTS", "INVALID_REQUEST");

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
			log.warn("Geocoding is disabled by google.api.enabled");
			return new GeocodeResult.Unavailable();
		}

		try {
			return toResult(googleGeocodingClient.geocode(address));
		} catch (RuntimeException e) {
			// 전송 실패·시간 초과·읽을 수 없는 본문(RestClientException), 좌표가 빠진 결과
			// 주소는 호스트 입력이라 로그에서 제외, 주소의 줄바꿈이 가짜 로그 줄을 만들 수 있음
			log.warn("Geocoding API call failed", e);
			return new GeocodeResult.Unavailable();
		}
	}

	private static GeocodeResult toResult(GoogleGeocodeResponse response) {
		String status = response == null ? null : response.getStatus();
		if (OK.equals(status) && response.getResults() != null && !response.getResults().isEmpty()) {
			GoogleGeocodeResponse.Geometry.Location location = response.getResults().getFirst().geometry().location();
			return new GeocodeResult.Found(location.lat(), location.lng());
		}
		log.warn("Geocoding failed: status={}", status);
		if (OK.equals(status) || ADDRESS_FAILURE_STATUSES.contains(status)) {
			return new GeocodeResult.NotFound();
		}
		return new GeocodeResult.Unavailable();
	}
}
