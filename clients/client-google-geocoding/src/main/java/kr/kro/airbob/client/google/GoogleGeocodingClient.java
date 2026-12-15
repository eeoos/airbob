package kr.kro.airbob.client.google;

import org.springframework.web.client.RestClient;

/**
 * Google Geocoding API의 HTTP 전송
 *
 * 결과는 해석하지 않으며 {@code OK}가 아닌 상태와 빈 결과의 뜻은 호출하는 쪽이 결정
 * 전송 실패와 읽을 수 없는 본문은 Spring의 {@link org.springframework.web.client.RestClientException}으로 전달
 */
public class GoogleGeocodingClient {

	static final String GEOCODING_API_URL = "https://maps.googleapis.com/maps/api/geocode/json";

	private final RestClient restClient;
	private final String apiKey;

	public GoogleGeocodingClient(RestClient restClient, String apiKey) {
		this.restClient = restClient;
		this.apiKey = apiKey;
	}

	public GoogleGeocodeResponse geocode(String address) {
		// 주소를 URI 변수로 넘겨 전부 인코딩, 문자열로 이어 붙이면 &·# 뒤가 잘리고 {}는 URI 변수로 읽혀 예외
		return restClient.get()
			.uri(GEOCODING_API_URL + "?address={address}&key={key}&language=ko", address, apiKey)
			.retrieve()
			.body(GoogleGeocodeResponse.class);
	}
}
