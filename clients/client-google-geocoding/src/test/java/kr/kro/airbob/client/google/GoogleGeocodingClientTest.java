package kr.kro.airbob.client.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.http.HttpClient;
import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@DisplayName("Google Geocoding client")
class GoogleGeocodingClientTest {

	private final RestClient.Builder builder = RestClient.builder();
	private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
	private final GoogleGeocodingClient client = new GoogleGeocodingClient(builder.build(), "test-key");

	@Test
	void geocodeSendsTheEncodedAddressWithKeyAndKoreanLanguage() {
		server.expect(requestTo(
			"https://maps.googleapis.com/maps/api/geocode/json"
				+ "?address=%EC%84%9C%EC%9A%B8%20%EC%A4%91%EA%B5%AC&key=test-key&language=ko"))
			.andExpect(method(HttpMethod.GET))
			.andRespond(withSuccess("""
				{"status":"OK","results":[{
				  "formatted_address":"대한민국 서울특별시 중구","place_id":"place-1","types":["locality"],
				  "geometry":{"location":{"lat":37.5638,"lng":126.9975},"location_type":"APPROXIMATE",
				    "viewport":{"northeast":{"lat":37.57,"lng":127.0},"southwest":{"lat":37.55,"lng":126.98}}}}]}
				""", MediaType.APPLICATION_JSON));

		GoogleGeocodeResponse response = client.geocode("서울 중구");

		assertThat(response.getStatus()).isEqualTo("OK");
		GoogleGeocodeResponse.Geometry geometry = response.getResults().getFirst().geometry();
		assertThat(geometry.location().lat()).isEqualTo(37.5638);
		assertThat(geometry.location().lng()).isEqualTo(126.9975);
		assertThat(geometry.viewport().northeast().lat()).isEqualTo(37.57);
		server.verify();
	}

	@Test
	@DisplayName("주소에 든 &·#·+·{}·줄바꿈도 인코딩해 주소 전체를 한 값으로 보낸다")
	void encodesReservedCharactersInAddress() {
		server.expect(requestTo("https://maps.googleapis.com/maps/api/geocode/json"
			+ "?address=A%26key%3DB%20%23%2B%7Bx%7D%0AC&key=test-key&language=ko"))
			.andRespond(withSuccess("{\"status\":\"ZERO_RESULTS\",\"results\":[]}", MediaType.APPLICATION_JSON));

		client.geocode("A&key=B #+{x}\nC");

		server.verify();
	}

	@Test
	void nonOkStatusIsReturnedForTheCallerToInterpret() {
		server.expect(requestTo(
			"https://maps.googleapis.com/maps/api/geocode/json?address=nowhere&key=test-key&language=ko"))
			.andRespond(withSuccess("{\"status\":\"ZERO_RESULTS\",\"results\":[]}", MediaType.APPLICATION_JSON));

		GoogleGeocodeResponse response = client.geocode("nowhere");

		assertThat(response.getStatus()).isEqualTo("ZERO_RESULTS");
		assertThat(response.getResults()).isEmpty();
		server.verify();
	}

	@Test
	void serverErrorSurfacesAsRestClientException() {
		server.expect(requestTo(
			"https://maps.googleapis.com/maps/api/geocode/json?address=seoul&key=test-key&language=ko"))
			.andRespond(withServerError());

		assertThatThrownBy(() -> client.geocode("seoul")).isInstanceOf(RestClientException.class);
		server.verify();
	}

	@Test
	@DisplayName("create는 받은 연결·읽기 시간 제한으로 요청한다")
	void createUsesTheGivenConnectAndReadTimeouts() {
		GoogleGeocodingClient created = GoogleGeocodingClient.create("test-key", Duration.ofMillis(750),
			Duration.ofSeconds(3));

		Object restClient = ReflectionTestUtils.getField(created, "restClient");
		Object requestFactory = ReflectionTestUtils.getField(restClient, "clientRequestFactory");
		assertThat(requestFactory).isInstanceOf(JdkClientHttpRequestFactory.class);
		HttpClient httpClient = (HttpClient)ReflectionTestUtils.getField(requestFactory, "httpClient");
		assertThat(httpClient.connectTimeout()).contains(Duration.ofMillis(750));
		assertThat(ReflectionTestUtils.getField(requestFactory, "readTimeout")).isEqualTo(Duration.ofSeconds(3));
	}

	@Test
	@DisplayName("create로 만든 클라이언트는 응답의 모르는 필드를 무시하고 읽는다")
	void createdClientIgnoresUnknownFields() {
		GoogleGeocodingClient created = GoogleGeocodingClient.create("test-key", Duration.ofSeconds(1),
			Duration.ofSeconds(1));
		RestClient.Builder createdBuilder = ((RestClient)ReflectionTestUtils.getField(created, "restClient")).mutate();
		MockRestServiceServer createdServer = MockRestServiceServer.bindTo(createdBuilder).build();
		createdServer.expect(requestTo(
			"https://maps.googleapis.com/maps/api/geocode/json?address=seoul&key=test-key&language=ko"))
			.andRespond(withSuccess("""
				{"status":"OK","unknown":1,"results":[{"place_id":"place-1",
				  "geometry":{"location":{"lat":37.5,"lng":127.0},"location_type":"APPROXIMATE"}}]}
				""", MediaType.APPLICATION_JSON));

		GoogleGeocodeResponse response = new GoogleGeocodingClient(createdBuilder.build(), "test-key")
			.geocode("seoul");

		assertThat(response.getResults().getFirst().geometry().location().lat()).isEqualTo(37.5);
		createdServer.verify();
	}
}
