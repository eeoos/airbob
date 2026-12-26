package kr.kro.airbob.core.domain.operatoralert.infrastructure.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import kr.kro.airbob.client.slack.SlackWebhookClient;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertKind;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertRequestedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSummaryCode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("Slack operator alert gateway")
class SlackOperatorAlertGatewayTest {

	private static final String WEBHOOK = "https://hooks.slack.test/services/safe";

	@Test
	@DisplayName("출처가 있는 알림은 머리글, 닫힌 값, 식별자, 출처 좌표만 본문 전체로 보낸다")
	void postsTheWholeAllowlistedBodyWithSource() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		SlackOperatorAlertGateway gateway = new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), enabledProperties());
		OperatorAlertRequestedV1 alert = event();
		server.expect(requestTo(WEBHOOK))
			.andExpect(method(HttpMethod.POST))
			.andExpect(content().contentType(MediaType.APPLICATION_JSON))
			.andExpect(content().json(slackBody("""
				[Airbob operator alert]
				kind=PAYMENT_OPERATION_QUARANTINED
				summary_code=MESSAGE_PROCESSING_FAILED
				alert_uid=%s
				subject_uid=768bb2d9-318c-42eb-a126-f930c2da3c44
				source_topic=PAYMENT_OPERATION.events
				source_partition=0
				source_offset=19""".formatted(alert.alertUid())), JsonCompareMode.STRICT))
			.andRespond(withSuccess());

		gateway.deliver(alert);
		server.verify();
	}

	@Test
	@DisplayName("출처가 없는 알림은 출처 줄 없이 본문 전체를 보낸다")
	void postsTheWholeAllowlistedBodyWithoutSource() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		SlackOperatorAlertGateway gateway = new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), enabledProperties());
		OperatorAlertRequestedV1 alert = OperatorAlertRequestedV1.create(
			OperatorAlertKind.PAYMENT_MANUAL_REVIEW,
			UUID.fromString("768bb2d9-318c-42eb-a126-f930c2da3c44"),
			OperatorAlertSummaryCode.PROVIDER_RESULT_UNKNOWN,
			OperatorAlertSourcePosition.none(),
			null, null, UUID.fromString("81b49546-cee2-4995-bf4a-ff2cf154fdcf"));
		server.expect(requestTo(WEBHOOK))
			.andExpect(content().json(slackBody("""
				[Airbob operator alert]
				kind=PAYMENT_MANUAL_REVIEW
				summary_code=PROVIDER_RESULT_UNKNOWN
				alert_uid=%s
				subject_uid=768bb2d9-318c-42eb-a126-f930c2da3c44""".formatted(alert.alertUid())),
				JsonCompareMode.STRICT))
			.andRespond(withSuccess());

		gateway.deliver(alert);
		server.verify();
	}

	@Test
	@DisplayName("회차 준비 실패 알림은 이벤트 ID와 이벤트 날짜를 본문에 더한다")
	void postsPromotionAndEventDate() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		SlackOperatorAlertGateway gateway = new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), enabledProperties());
		OperatorAlertRequestedV1 alert = OperatorAlertRequestedV1.create(
			OperatorAlertKind.DAILY_COUPON_NOT_PREPARED,
			UUID.fromString("768bb2d9-318c-42eb-a126-f930c2da3c44"),
			OperatorAlertSummaryCode.DAILY_COUPON_NOT_PREPARED,
			OperatorAlertSourcePosition.none(),
			7L, LocalDate.of(2026, 12, 28), UUID.fromString("81b49546-cee2-4995-bf4a-ff2cf154fdcf"));
		server.expect(requestTo(WEBHOOK))
			.andExpect(content().json(slackBody("""
				[Airbob operator alert]
				kind=DAILY_COUPON_NOT_PREPARED
				summary_code=DAILY_COUPON_NOT_PREPARED
				alert_uid=%s
				subject_uid=768bb2d9-318c-42eb-a126-f930c2da3c44
				promotion_id=7
				event_date=2026-12-28""".formatted(alert.alertUid())), JsonCompareMode.STRICT))
			.andRespond(withSuccess());

		gateway.deliver(alert);
		server.verify();
	}

	@ParameterizedTest
	@ValueSource(ints = {404, 429})
	@DisplayName("Slack이 404나 429로 답해도 전달 실패로 보고 Kafka가 재시도하게 한다")
	void treatsClientErrorsAsDeliveryFailures(int status) {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		SlackOperatorAlertGateway gateway = new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), enabledProperties());
		server.expect(requestTo(WEBHOOK)).andRespond(withStatus(HttpStatus.valueOf(status)));

		Throwable failure = org.assertj.core.api.Assertions.catchThrowable(
			() -> gateway.deliver(event()));
		assertThat(failure)
			.isInstanceOf(OperatorAlertDeliveryException.class)
			.hasMessage("Operator alert delivery failed.")
			.hasNoCause();
		assertThat(failure.toString()).doesNotContain(WEBHOOK);
	}

	@Test
	void propagatesNon2xxSoKafkaCanRetry() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		SlackOperatorAlertGateway gateway = new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), enabledProperties());
		server.expect(requestTo(WEBHOOK)).andRespond(withServerError());

		Throwable failure = org.assertj.core.api.Assertions.catchThrowable(
			() -> gateway.deliver(event()));
		assertThat(failure)
			.isInstanceOf(OperatorAlertDeliveryException.class)
			.hasMessage("Operator alert delivery failed.")
			.hasNoCause();
		assertThat(failure.toString()).doesNotContain(WEBHOOK);
	}

	@Test
	void rejectsRedirectsSoKafkaDoesNotAcknowledgeAnUndeliveredAlert() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		SlackOperatorAlertGateway gateway = new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), enabledProperties());
		server.expect(requestTo(WEBHOOK)).andRespond(withStatus(HttpStatus.FOUND));

		assertThatThrownBy(() -> gateway.deliver(event()))
			.isInstanceOf(OperatorAlertDeliveryException.class)
			.hasMessage("Operator alert delivery failed.")
			.hasNoCause();
	}

	@Test
	void propagatesTransportFailureSoKafkaCanRetry() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		SlackOperatorAlertGateway gateway = new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), enabledProperties());
		server.expect(requestTo(WEBHOOK)).andRespond(request -> {
			throw new java.net.SocketTimeoutException("read timed out");
		});

		Throwable failure = org.assertj.core.api.Assertions.catchThrowable(
			() -> gateway.deliver(event()));
		assertThat(failure)
			.isInstanceOf(OperatorAlertDeliveryException.class)
			.hasMessage("Operator alert delivery failed.")
			.hasNoCause();
		assertThat(failure.toString()).doesNotContain(WEBHOOK);
	}

	@Test
	void disabledOrMissingWebhookFailsWithoutMakingARequest() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

		assertThatThrownBy(() -> new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), properties(false, WEBHOOK)).deliver(event()))
			.isInstanceOf(OperatorAlertDeliveryNotConfiguredException.class)
			.hasNoCause();
		assertThatThrownBy(() -> new SlackOperatorAlertGateway(
			new SlackWebhookClient(builder.build()), properties(true, "")).deliver(event()))
			.isInstanceOf(OperatorAlertDeliveryNotConfiguredException.class)
			.hasNoCause();
		server.verify();
	}

	@Test
	void configurationUsesExplicitConnectAndReadTimeouts() {
		OperatorAlertSlackConfiguration configuration = new OperatorAlertSlackConfiguration(enabledProperties());

		SlackWebhookClient slackWebhookClient = configuration.operatorAlertSlackWebhookClient();
		RestClient client = (RestClient)org.springframework.test.util.ReflectionTestUtils
			.getField(slackWebhookClient, "restClient");
		Object requestFactory = org.springframework.test.util.ReflectionTestUtils
			.getField(client, "clientRequestFactory");
		assertThat(requestFactory)
			.isInstanceOf(org.springframework.http.client.JdkClientHttpRequestFactory.class);
		java.net.http.HttpClient httpClient = (java.net.http.HttpClient)org.springframework.test.util.ReflectionTestUtils
			.getField(requestFactory, "httpClient");
		Duration readTimeout = (Duration)org.springframework.test.util.ReflectionTestUtils
			.getField(requestFactory, "readTimeout");
		assertThat(httpClient.connectTimeout()).contains(Duration.ofMillis(750));
		assertThat(readTimeout).isEqualTo(Duration.ofSeconds(3));
	}

	private OperatorAlertRequestedV1 event() {
		return OperatorAlertRequestedV1.create(
			OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED,
			UUID.fromString("768bb2d9-318c-42eb-a126-f930c2da3c44"),
			OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED,
			new OperatorAlertSourcePosition("PAYMENT_OPERATION.events", 0, 19L),
			null, null, UUID.fromString("81b49546-cee2-4995-bf4a-ff2cf154fdcf"));
	}

	private String slackBody(String text) {
		return JsonMapper.builder().build().writeValueAsString(Map.of("text", text));
	}

	private OperatorAlertSlackProperties enabledProperties() {
		return properties(true, WEBHOOK);
	}

	private OperatorAlertSlackProperties properties(boolean enabled, String webhook) {
		return new OperatorAlertSlackProperties(
			enabled, webhook, Duration.ofMillis(750), Duration.ofSeconds(3));
	}
}
