package kr.kro.airbob.core.domain.accommodation.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import kr.kro.airbob.client.google.GoogleGeocodeResponse;
import kr.kro.airbob.client.google.GoogleGeocodingClient;

@DisplayName("Google 좌표 변환 응답의 해석")
@ExtendWith(OutputCaptureExtension.class)
class GoogleGeocodingAdapterTest {

	private final GoogleGeocodingClient client = mock(GoogleGeocodingClient.class);
	private final GoogleGeocodingAdapter adapter = new GoogleGeocodingAdapter(client, true);

	@Test
	@DisplayName("사용을 끈 설정이면 Google을 부르지 않고 쓸 수 없음으로 답한다")
	void reportsUnavailableWhenDisabled() {
		GeocodeResult result = new GoogleGeocodingAdapter(client, false).getCoordinates("서울");

		assertThat(result).isInstanceOf(GeocodeResult.Unavailable.class);
		then(client).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("OK 응답은 첫 결과의 좌표로 답한다")
	void mapsTheFirstResultCoordinates() {
		GoogleGeocodeResponse ok = response("OK", List.of(result(37.5665, 126.978), result(35.1796, 129.0756)));
		given(client.geocode("서울")).willReturn(ok);

		assertThat(adapter.getCoordinates("서울")).isEqualTo(new GeocodeResult.Found(37.5665, 126.978));
	}

	@Test
	@DisplayName("결과 없음(ZERO_RESULTS), 잘못된 주소(INVALID_REQUEST), 결과가 빈 OK는 주소를 찾지 못함으로 답한다")
	void reportsNotFoundForTheAddress() {
		GoogleGeocodeResponse zeroResults = response("ZERO_RESULTS", List.of());
		GoogleGeocodeResponse invalidRequest = response("INVALID_REQUEST", List.of());
		GoogleGeocodeResponse okWithoutResults = response("OK", List.of());
		given(client.geocode("없는 주소")).willReturn(zeroResults);
		given(client.geocode("잘못된 주소")).willReturn(invalidRequest);
		given(client.geocode("빈 결과")).willReturn(okWithoutResults);

		assertThat(adapter.getCoordinates("없는 주소")).isInstanceOf(GeocodeResult.NotFound.class);
		assertThat(adapter.getCoordinates("잘못된 주소")).isInstanceOf(GeocodeResult.NotFound.class);
		assertThat(adapter.getCoordinates("빈 결과")).isInstanceOf(GeocodeResult.NotFound.class);
	}

	@ParameterizedTest
	@ValueSource(strings = {"OVER_QUERY_LIMIT", "OVER_DAILY_LIMIT", "REQUEST_DENIED", "UNKNOWN_ERROR", "NEW_STATUS"})
	@DisplayName("한도 초과·인증 거절·일시 오류처럼 주소와 무관한 상태는 쓸 수 없음으로 답한다")
	void reportsUnavailableForServiceStatus(String status) {
		GoogleGeocodeResponse response = response(status, List.of());
		given(client.geocode("서울")).willReturn(response);

		assertThat(adapter.getCoordinates("서울")).isInstanceOf(GeocodeResult.Unavailable.class);
	}

	@Test
	@DisplayName("본문이 없거나 상태가 없는 응답은 쓸 수 없음으로 답한다")
	void reportsUnavailableForMissingBody() {
		given(client.geocode("본문 없음")).willReturn(null);
		GoogleGeocodeResponse withoutStatus = response(null, null);
		given(client.geocode("상태 없음")).willReturn(withoutStatus);

		assertThat(adapter.getCoordinates("본문 없음")).isInstanceOf(GeocodeResult.Unavailable.class);
		assertThat(adapter.getCoordinates("상태 없음")).isInstanceOf(GeocodeResult.Unavailable.class);
	}

	@Test
	@DisplayName("연결 실패·시간 초과·5xx·읽을 수 없는 본문은 쓸 수 없음으로 답한다")
	void reportsUnavailableForTransportFailure() {
		given(client.geocode("연결 실패")).willThrow(new ResourceAccessException("connection refused"));
		given(client.geocode("5xx")).willThrow(HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "bad gateway",
			null, null, null));
		given(client.geocode("읽을 수 없음")).willThrow(new RestClientException("unreadable body"));

		assertThat(adapter.getCoordinates("연결 실패")).isInstanceOf(GeocodeResult.Unavailable.class);
		assertThat(adapter.getCoordinates("5xx")).isInstanceOf(GeocodeResult.Unavailable.class);
		assertThat(adapter.getCoordinates("읽을 수 없음")).isInstanceOf(GeocodeResult.Unavailable.class);
	}

	@Test
	@DisplayName("좌표를 찾지 못하거나 호출이 실패해도 주소를 로그에 남기지 않아 주소의 줄바꿈이 가짜 로그 줄을 만들지 않는다")
	void omitsAddressFromFailureLogs(CapturedOutput output) {
		String notFound = "없는 주소\nFORGED-LINE";
		String unreachable = "서울\nFORGED-LINE";
		GoogleGeocodeResponse zeroResults = response("ZERO_RESULTS", List.of());
		given(client.geocode(notFound)).willReturn(zeroResults);
		given(client.geocode(unreachable)).willThrow(new ResourceAccessException("connection refused"));

		adapter.getCoordinates(notFound);
		adapter.getCoordinates(unreachable);

		assertThat(output).contains("status=ZERO_RESULTS", "connection refused").doesNotContain("FORGED-LINE");
	}

	private static GoogleGeocodeResponse response(String status, List<GoogleGeocodeResponse.Result> results) {
		GoogleGeocodeResponse response = mock(GoogleGeocodeResponse.class);
		given(response.getStatus()).willReturn(status);
		given(response.getResults()).willReturn(results);
		return response;
	}

	private static GoogleGeocodeResponse.Result result(double lat, double lng) {
		return new GoogleGeocodeResponse.Result(
			new GoogleGeocodeResponse.Geometry(new GoogleGeocodeResponse.Geometry.Location(lat, lng), null));
	}
}
