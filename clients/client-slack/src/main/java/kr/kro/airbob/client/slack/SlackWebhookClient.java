package kr.kro.airbob.client.slack;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Slack 수신 웹훅으로 일반 텍스트 메시지 전송
 * 2xx 응답만 전달 완료, 리다이렉트·오류 상태·전송 실패는 {@link SlackWebhookException}
 * 웹훅 URL은 비밀이라 실패에 노출하지 않음
 */
public class SlackWebhookClient {

	private final RestClient restClient;

	public SlackWebhookClient(RestClient restClient) {
		this.restClient = restClient;
	}

	public static SlackWebhookClient create(Duration connectTimeout, Duration readTimeout) {
		HttpClient httpClient = HttpClient.newBuilder()
			.connectTimeout(connectTimeout)
			.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(readTimeout);

		return new SlackWebhookClient(RestClient.builder()
			.requestFactory(requestFactory)
			// 외부 API 본문은 Jackson 2 기본값과 같게 읽고 씀(원시형 null은 기본값, 모르는 필드는 무시)
			.configureMessageConverters(converters -> converters.registerDefaults()
				.withJsonConverter(new JacksonJsonHttpMessageConverter(JsonMapper.builderWithJackson2Defaults()
					.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES))))
			.defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
			.build());
	}

	public void send(String webhookUrl, String text) {
		try {
			restClient.post()
				.uri(webhookUrl)
				.body(Map.of("text", text))
				.retrieve()
				.onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
					throw new SlackWebhookException();
				})
				.toBodilessEntity();
		} catch (RuntimeException failure) {
			throw new SlackWebhookException();
		}
	}
}
