package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import kr.kro.airbob.client.google.GoogleGeocodeResponse;
import kr.kro.airbob.client.google.GoogleGeocodingClient;
import kr.kro.airbob.client.slack.SlackWebhookClient;
import kr.kro.airbob.client.toss.TossPaymentResponse;
import kr.kro.airbob.client.toss.TossPaymentsClient;
import kr.kro.airbob.core.domain.payment.config.PaymentOperationConfiguration;
import kr.kro.airbob.core.domain.payment.config.TossPaymentClientProperties;

class RestClientConfigurationTest {

	@Test
	void applicationDefaultsBoundTossDeadlines() throws Exception {
		List<PropertySource<?>> sources = new YamlPropertySourceLoader()
			.load("application", new ClassPathResource("application.yaml"));
		MockEnvironment environment = new MockEnvironment();
		sources.forEach(environment.getPropertySources()::addLast);

		assertThat(DurationStyle.detectAndParse(environment.getProperty("payment.toss.connect-timeout")))
			.isEqualTo(Duration.ofSeconds(2));
		assertThat(DurationStyle.detectAndParse(environment.getProperty("payment.toss.read-timeout")))
			.isEqualTo(Duration.ofSeconds(10));
	}

	@Test
	void tossRestClientUsesConfiguredConnectAndReadDeadlines() {
		TossPaymentClientProperties properties = new TossPaymentClientProperties(
			"test-secret",
			"https://api.example.com",
			Duration.ofSeconds(2),
			Duration.ofSeconds(10));
		TossPaymentsClient tossPaymentsClient = new PaymentOperationConfiguration().tossPaymentsClient(properties);
		RestClient restClient = (RestClient)ReflectionTestUtils.getField(tossPaymentsClient, "restClient");

		Object requestFactory = ReflectionTestUtils.getField(restClient, "clientRequestFactory");
		assertThat(requestFactory).isInstanceOf(JdkClientHttpRequestFactory.class);

		HttpClient httpClient = (HttpClient)ReflectionTestUtils.getField(requestFactory, "httpClient");
		Duration readTimeout = (Duration)ReflectionTestUtils.getField(requestFactory, "readTimeout");
		assertThat(httpClient.connectTimeout()).contains(Duration.ofSeconds(2));
		assertThat(readTimeout).isEqualTo(Duration.ofSeconds(10));
	}

	@Test
	@DisplayName("외부 API 클라이언트는 Jackson 3이 함께 있어도 JSON을 Jackson 2 변환기로 읽고 쓴다")
	void usesJackson2JsonConverterForExternalRestClients() {
		List<RestClient> restClients = List.of(
			new RestClientConfiguration().generalRestClient(),
			(RestClient)ReflectionTestUtils.getField(
				new PaymentOperationConfiguration().tossPaymentsClient(tossProperties()), "restClient"),
			(RestClient)ReflectionTestUtils.getField(
				SlackWebhookClient.create(Duration.ofSeconds(1), Duration.ofSeconds(1)), "restClient"));

		for (RestClient restClient : restClients) {
			@SuppressWarnings("unchecked") List<HttpMessageConverter<?>> converters = (List<HttpMessageConverter<?>>)ReflectionTestUtils
				.getField(restClient, "messageConverters");
			assertThat(converters).hasAtLeastOneElementOfType(MappingJackson2HttpMessageConverter.class);
			assertThat(converters).noneMatch(converter -> converter.getClass().getName().startsWith("tools.jackson")
				|| converter.getClass().getSimpleName().equals("JacksonJsonHttpMessageConverter"));
		}
	}

	@Test
	@DisplayName("지오코딩 응답은 Jackson 2 기본값대로 모르는 필드를 무시하고 읽는다")
	void ignoresUnknownFieldsInGeocodingResponse() {
		RestClient.Builder builder = new RestClientConfiguration().generalRestClient().mutate();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		server.expect(requestTo(startsWith("https://maps.googleapis.com/maps/api/geocode/json")))
			.andRespond(withSuccess("""
				{"status":"OK","results":[{"place_id":"place-1",
				  "geometry":{"location":{"lat":37.5,"lng":127.0},"location_type":"APPROXIMATE"}}]}
				""", MediaType.APPLICATION_JSON));

		GoogleGeocodeResponse response = new GoogleGeocodingClient(builder.build(), "test-key").geocode("서울");

		assertThat(response.getResults().getFirst().geometry().location().lat()).isEqualTo(37.5);
		server.verify();
	}

	@Test
	@DisplayName("토스 응답은 Jackson 2 기본값대로 원시형 필드의 null을 기본값으로 읽는다")
	void readsNullPrimitiveInTossResponseAsDefault() {
		TossPaymentsClient created = new PaymentOperationConfiguration().tossPaymentsClient(tossProperties());
		RestClient.Builder builder = ((RestClient)ReflectionTestUtils.getField(created, "restClient")).mutate();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		server.expect(requestTo("https://api.example.com/v1/payments/pk_test"))
			.andRespond(withSuccess("""
				{"paymentKey":"pk_test","status":"WAITING_FOR_DEPOSIT","virtualAccount":{"expired":null}}
				""", MediaType.APPLICATION_JSON));

		TossPaymentResponse response = new TossPaymentsClient(builder.build(), new ObjectMapper())
			.getPayment("pk_test");

		assertThat(response.getVirtualAccount().isExpired()).isFalse();
		server.verify();
	}

	private static TossPaymentClientProperties tossProperties() {
		return new TossPaymentClientProperties(
			"test-secret",
			"https://api.example.com",
			Duration.ofSeconds(2),
			Duration.ofSeconds(10));
	}
}
