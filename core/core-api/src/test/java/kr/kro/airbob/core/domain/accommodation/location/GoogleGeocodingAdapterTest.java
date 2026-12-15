package kr.kro.airbob.core.domain.accommodation.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.client.ResourceAccessException;

import kr.kro.airbob.client.google.GoogleGeocodeResponse;
import kr.kro.airbob.client.google.GoogleGeocodingClient;

@ExtendWith(OutputCaptureExtension.class)
class GoogleGeocodingAdapterTest {

	private final GoogleGeocodingClient client = mock(GoogleGeocodingClient.class);

	@Test
	void disabledServiceReturnsFailureBeforeTouchingGoogle() {
		GoogleGeocodingAdapter disabledService = new GoogleGeocodingAdapter(
			client,
			false);

		GeocodeResult result = disabledService.getCoordinates("서울");

		assertThat(result.success()).isFalse();
		then(client).shouldHaveNoInteractions();
	}

	@Test
	void okResponseMapsTheFirstResultCoordinates() {
		GoogleGeocodeResponse response = response("OK", List.of(
			result(37.5665, 126.978),
			result(35.1796, 129.0756)));
		given(client.geocode("서울")).willReturn(response);

		GeocodeResult result = new GoogleGeocodingAdapter(client, true).getCoordinates("서울");

		assertThat(result.success()).isTrue();
		assertThat(result.latitude()).isEqualTo(37.5665);
		assertThat(result.longitude()).isEqualTo(126.978);
	}

	@Test
	void nonOkStatusOrEmptyResultsReturnFailure() {
		GoogleGeocodeResponse zeroResults = response("ZERO_RESULTS", List.of());
		GoogleGeocodeResponse okWithoutResults = response("OK", List.of());
		given(client.geocode("없는 주소")).willReturn(zeroResults);
		given(client.geocode("빈 결과")).willReturn(okWithoutResults);
		GoogleGeocodingAdapter adapter = new GoogleGeocodingAdapter(client, true);

		assertThat(adapter.getCoordinates("없는 주소").success()).isFalse();
		assertThat(adapter.getCoordinates("빈 결과").success()).isFalse();
	}

	@Test
	void transportFailureReturnsFailure() {
		given(client.geocode("서울")).willThrow(new ResourceAccessException("connection refused"));

		GeocodeResult result = new GoogleGeocodingAdapter(client, true).getCoordinates("서울");

		assertThat(result.success()).isFalse();
	}

	@Test
	@DisplayName("좌표를 찾지 못하거나 호출이 실패해도 주소를 로그에 남기지 않아 주소의 줄바꿈이 가짜 로그 줄을 만들지 않는다")
	void omitsAddressFromFailureLogs(CapturedOutput output) {
		String notFound = "없는 주소\nFORGED-LINE";
		String unreachable = "서울\nFORGED-LINE";
		GoogleGeocodeResponse zeroResults = response("ZERO_RESULTS", List.of());
		given(client.geocode(notFound)).willReturn(zeroResults);
		given(client.geocode(unreachable)).willThrow(new ResourceAccessException("connection refused"));
		GoogleGeocodingAdapter adapter = new GoogleGeocodingAdapter(client, true);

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
