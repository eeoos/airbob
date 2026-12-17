package kr.kro.airbob.client.google;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Google Geocoding API의 HTTP 전송
 *
 * 결과는 해석하지 않으며 {@code OK}가 아닌 상태와 빈 결과의 뜻은 호출하는 쪽이 결정
 * 전송 실패, 시간 초과, 읽을 수 없는 본문은 Spring의 {@link org.springframework.web.client.RestClientException}으로 전달
 */
public class GoogleGeocodingClient {

	static final String GEOCODING_API_URL = "https://maps.googleapis.com/maps/api/geocode/json";

	private final RestClient restClient;
	private final String apiKey;

	public GoogleGeocodingClient(RestClient restClient, String apiKey) {
		this.restClient = restClient;
		this.apiKey = apiKey;
	}

	public static GoogleGeocodingClient create(String apiKey, Duration connectTimeout, Duration readTimeout) {
		HttpClient httpClient = HttpClient.newBuilder()
			.connectTimeout(connectTimeout)
			.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(readTimeout);

		return new GoogleGeocodingClient(RestClient.builder()
			.requestFactory(requestFactory)
			// 외부 API 본문은 Jackson 2 기본값과 같게 읽음(원시형 null은 기본값, 모르는 필드는 무시)
			.configureMessageConverters(converters -> converters.registerDefaults()
				.withJsonConverter(new JacksonJsonHttpMessageConverter(JsonMapper.builderWithJackson2Defaults()
					.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES))))
			.build(), apiKey);
	}

	public GoogleGeocodeResponse geocode(String address) {
		// 주소를 URI 변수로 넘겨 전부 인코딩, 문자열로 이어 붙이면 &·# 뒤가 잘리고 {}는 URI 변수로 읽혀 예외
		return restClient.get()
			.uri(GEOCODING_API_URL + "?address={address}&key={key}&language=ko", address, apiKey)
			.retrieve()
			.body(GoogleGeocodeResponse.class);
	}
}
