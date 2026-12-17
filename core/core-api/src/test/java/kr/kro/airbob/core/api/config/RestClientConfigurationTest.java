package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import kr.kro.airbob.client.google.GoogleGeocodingClient;
import kr.kro.airbob.client.slack.SlackWebhookClient;
import kr.kro.airbob.client.toss.TossPaymentResponse;
import kr.kro.airbob.client.toss.TossPaymentsClient;
import kr.kro.airbob.core.domain.accommodation.location.config.GoogleGeocodingConfiguration;
import kr.kro.airbob.core.domain.payment.config.PaymentOperationConfiguration;
import kr.kro.airbob.core.domain.payment.config.TossPaymentClientProperties;
import tools.jackson.databind.json.JsonMapper;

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
	@DisplayName("Google 좌표 변환의 기본 시간 제한은 연결 2초, 읽기 10초다")
	void applicationDefaultsBoundGoogleGeocodingDeadlines() throws Exception {
		List<PropertySource<?>> sources = new YamlPropertySourceLoader()
			.load("application", new ClassPathResource("application.yaml"));
		MockEnvironment environment = new MockEnvironment();
		sources.forEach(environment.getPropertySources()::addLast);

		assertThat(DurationStyle.detectAndParse(environment.getProperty("google.api.connect-timeout")))
			.isEqualTo(Duration.ofSeconds(2));
		assertThat(DurationStyle.detectAndParse(environment.getProperty("google.api.read-timeout")))
			.isEqualTo(Duration.ofSeconds(10));
	}

	@Test
	@DisplayName("Google 좌표 변환 클라이언트는 설정한 연결·읽기 시간 제한으로 요청한다")
	void googleGeocodingClientUsesConfiguredDeadlines() {
		GoogleGeocodingClient client = new GoogleGeocodingConfiguration().googleGeocodingClient("test-key",
			Duration.ofSeconds(2), Duration.ofSeconds(10));
		RestClient restClient = (RestClient)ReflectionTestUtils.getField(client, "restClient");

		Object requestFactory = ReflectionTestUtils.getField(restClient, "clientRequestFactory");
		assertThat(requestFactory).isInstanceOf(JdkClientHttpRequestFactory.class);
		HttpClient httpClient = (HttpClient)ReflectionTestUtils.getField(requestFactory, "httpClient");
		assertThat(httpClient.connectTimeout()).contains(Duration.ofSeconds(2));
		assertThat(ReflectionTestUtils.getField(requestFactory, "readTimeout")).isEqualTo(Duration.ofSeconds(10));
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
	@DisplayName("외부 API 클라이언트는 JSON을 Jackson 3 변환기로 읽고 쓴다")
	void usesJackson3JsonConverterForExternalRestClients() {
		List<RestClient> restClients = List.of(
			(RestClient)ReflectionTestUtils.getField(
				GoogleGeocodingClient.create("test-key", Duration.ofSeconds(1), Duration.ofSeconds(1)), "restClient"),
			(RestClient)ReflectionTestUtils.getField(
				new PaymentOperationConfiguration().tossPaymentsClient(tossProperties()), "restClient"),
			(RestClient)ReflectionTestUtils.getField(
				SlackWebhookClient.create(Duration.ofSeconds(1), Duration.ofSeconds(1)), "restClient"));

		for (RestClient restClient : restClients) {
			@SuppressWarnings("unchecked") List<HttpMessageConverter<?>> converters = (List<HttpMessageConverter<?>>)ReflectionTestUtils
				.getField(restClient, "messageConverters");
			assertThat(converters).hasAtLeastOneElementOfType(JacksonJsonHttpMessageConverter.class);
			assertThat(converters)
				.noneMatch(
					converter -> converter.getClass().getSimpleName().equals("MappingJackson2HttpMessageConverter"));
		}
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

		TossPaymentResponse response = new TossPaymentsClient(builder.build(),
			JsonMapper.builderWithJackson2Defaults().build())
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
