package kr.kro.airbob.client.toss;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 토스페이먼츠 코어 API(승인, 취소, 결제 조회)의 HTTP 전송
 *
 * <p>결과는 해석하지 않고 호출자가 분류
 * <ul>
 *   <li>4xx/5xx: 상태와 결제사 오류 코드({@code code}, 없으면 {@code failure.code},
 *   없으면 {@link TossPaymentsApiException#UNKNOWN_ERROR})를 담은 {@link TossPaymentsApiException}</li>
 *   <li>읽을 수 없거나 형식이 틀린 오류 본문: {@link TossPaymentsResponseParsingException}</li>
 *   <li>전송 실패와 읽을 수 없는 성공 본문: 원래 원인 사슬(예: {@link java.net.ConnectException})을 유지한
 *   Spring의 {@link org.springframework.web.client.RestClientException}</li>
 * </ul>
 */
public class TossPaymentsClient {

	private static final Logger log = LoggerFactory.getLogger(TossPaymentsClient.class);

	static final String CONFIRM_PATH = "/v1/payments/confirm";
	static final String CANCEL_PATH = "/v1/payments/{paymentKey}/cancel";
	static final String PAYMENT_PATH = "/v1/payments/{paymentKey}";
	static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
	private static final String BASIC_DELIMITER = ":";
	private static final String AUTH_HEADER_PREFIX = "Basic ";

	private final RestClient restClient;
	private final ObjectMapper objectMapper;

	public TossPaymentsClient(RestClient restClient, ObjectMapper objectMapper) {
		this.restClient = restClient;
		this.objectMapper = objectMapper;
	}

	public static TossPaymentsClient create(
		String baseUrl,
		String secretKey,
		Duration connectTimeout,
		Duration readTimeout) {
		HttpClient httpClient = HttpClient.newBuilder()
			.connectTimeout(connectTimeout)
			.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(readTimeout);

		RestClient restClient = RestClient.builder()
			.requestFactory(requestFactory)
			// 외부 API 본문은 Jackson 2 기본값과 같게 읽고 씀(원시형 null은 기본값, 모르는 필드는 무시)
			.configureMessageConverters(converters -> converters.registerDefaults()
				.withJsonConverter(new JacksonJsonHttpMessageConverter(JsonMapper.builderWithJackson2Defaults()
					.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES))))
			.baseUrl(baseUrl)
			.defaultHeader(HttpHeaders.AUTHORIZATION, basicAuth(secretKey))
			.defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
			.build();
		return new TossPaymentsClient(restClient, JsonMapper.builderWithJackson2Defaults().build());
	}

	public TossPaymentResponse confirm(String paymentKey, String orderId, long amount, String idempotencyKey) {
		Map<String, Object> payload = new HashMap<>();
		payload.put("paymentKey", paymentKey);
		payload.put("orderId", orderId);
		payload.put("amount", amount);

		return restClient.post()
			.uri(CONFIRM_PATH)
			.header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
			.body(payload)
			.retrieve()
			.onStatus(HttpStatusCode::isError, (request, response) -> {
				throw apiException(response);
			})
			.body(TossPaymentResponse.class);
	}

	public TossPaymentResponse cancel(
		String paymentKey,
		String cancelReason,
		long cancelAmount,
		String idempotencyKey) {
		Map<String, Object> payload = new HashMap<>();
		payload.put("cancelReason", cancelReason);
		payload.put("cancelAmount", cancelAmount);

		return restClient.post()
			.uri(CANCEL_PATH, paymentKey)
			.header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
			.body(payload)
			.retrieve()
			.onStatus(HttpStatusCode::isError, (request, response) -> {
				throw apiException(response);
			})
			.body(TossPaymentResponse.class);
	}

	public TossPaymentResponse getPayment(String paymentKey) {
		return restClient.get()
			.uri(PAYMENT_PATH, paymentKey)
			.retrieve()
			.onStatus(HttpStatusCode::isError, (request, response) -> {
				throw apiException(response);
			})
			.body(TossPaymentResponse.class);
	}

	private TossPaymentsApiException apiException(ClientHttpResponse response) throws IOException {
		return new TossPaymentsApiException(response.getStatusCode().value(), readErrorCode(response));
	}

	private String readErrorCode(ClientHttpResponse response) {
		String body;
		try {
			body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			log.error("토스페이먼츠 에러 응답 읽기 실패: type={}", e.getClass().getSimpleName());
			throw new TossPaymentsResponseParsingException();
		}
		try {
			JsonNode root = objectMapper.readTree(body);
			String topLevelCode = root.path("code").asString(null);
			if (topLevelCode != null) {
				return topLevelCode;
			}
			return root.path("failure").path("code").asString(TossPaymentsApiException.UNKNOWN_ERROR);
		} catch (JacksonException e) {
			log.error("토스페이먼츠 에러 응답 파싱 실패: type={}", e.getClass().getSimpleName());
			throw new TossPaymentsResponseParsingException();
		}
	}

	private static String basicAuth(String secretKey) {
		String encoded = Base64.getEncoder()
			.encodeToString((secretKey + BASIC_DELIMITER).getBytes(StandardCharsets.UTF_8));
		return AUTH_HEADER_PREFIX + encoded;
	}
}
