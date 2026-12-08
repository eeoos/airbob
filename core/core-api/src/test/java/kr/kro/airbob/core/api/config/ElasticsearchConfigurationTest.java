package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.concurrent.TimeUnit;

import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import co.elastic.clients.transport.rest5_client.low_level.Request;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;

@DisplayName("Elasticsearch 연결 설정 테스트")
class ElasticsearchConfigurationTest {

	@Test
	@org.junit.jupiter.api.Timeout(value = 10, unit = TimeUnit.SECONDS)
	@DisplayName("Elasticsearch가 연결만 받고 응답하지 않으면 응답 타임아웃에서 실패한다")
	void failsAtResponseTimeoutWhenServerNeverResponds() throws IOException {
		// accept하지 않아도 연결은 백로그에서 성립하고 요청에는 응답이 없음
		try (ServerSocket silentServer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
			Rest5Client restClient = ElasticsearchConfiguration.restClient(
				"http://127.0.0.1:" + silentServer.getLocalPort(), "", "",
				Timeout.ofMilliseconds(300))) {
			assertThatThrownBy(() -> restClient.performRequest(new Request("GET", "/")))
				.isInstanceOf(IOException.class);
		}
	}

	@Test
	@DisplayName("운영 클라이언트는 연결 10초, 응답 30초 타임아웃을 쓴다")
	void usesTheSameDeadlinesAsTheHttpClient4RestClient() {
		assertThat(ElasticsearchConfiguration.CONNECT_TIMEOUT).isEqualTo(Timeout.ofSeconds(10));
		assertThat(ElasticsearchConfiguration.RESPONSE_TIMEOUT).isEqualTo(Timeout.ofSeconds(30));
	}
}
