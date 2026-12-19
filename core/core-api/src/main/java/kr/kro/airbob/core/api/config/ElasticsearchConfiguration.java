package kr.kro.airbob.core.api.config;

import java.net.URI;
import java.util.Optional;

import org.apache.hc.client5.http.auth.AuthScope;
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials;
import org.apache.hc.client5.http.impl.auth.BasicCredentialsProvider;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.Jackson3JsonpMapper;
import co.elastic.clients.transport.ElasticsearchTransport;
import co.elastic.clients.transport.rest5_client.Rest5ClientTransport;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import kr.kro.airbob.core.domain.search.AccommodationDocumentReader;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class ElasticsearchConfiguration {

	// Rest5Client 기본 풀 대기 30초, HttpClient 4 RestClient 때와 같은 연결 10초·응답 대기 30초, 교환 기한 없음
	static final ClientTimeouts DEFAULT_TIMEOUTS = new ClientTimeouts(Timeout.ofSeconds(30), Timeout.ofSeconds(10),
		Timeout.ofSeconds(30), Optional.empty());
	// 검색 조회의 풀 대기·연결·응답 대기, 흔한 장애(무응답·연결 실패)를 호출 기한(AccommodationDocumentReader 10초)보다 먼저 끝냄
	// 교환 기한은 호출 기한과 같아, 호출자가 503으로 답한 교환의 연결을 버림
	static final ClientTimeouts SEARCH_TIMEOUTS = new ClientTimeouts(Timeout.ofSeconds(2), Timeout.ofSeconds(2),
		Timeout.ofSeconds(6), Optional.of(Timeout.of(AccommodationDocumentReader.SEARCH_DEADLINE)));

	@Bean
	public ElasticsearchClient elasticsearchClient(JsonMapper jsonMapper,
		@Value("${spring.elasticsearch.uris}")
		String elasticsearchUrl,
		@Value("${spring.elasticsearch.username:}")
		String username,
		@Value("${spring.elasticsearch.password:}")
		String password) {
		ElasticsearchTransport transport = new Rest5ClientTransport(
			createRestClient(elasticsearchUrl, username, password, DEFAULT_TIMEOUTS),
			new Jackson3JsonpMapper(jsonMapper));

		return new ElasticsearchClient(transport);
	}

	// 검색 조회 전용 비동기 클라이언트, 호출 기한이 지나면 호출자가 기다림을 끝내고 요청을 취소하려고 비동기로 둠
	// 취소는 요청에 전달되지 않을 때가 있어 기한이 지난 교환의 연결은 교환 기한(ExchangeDeadlineInterceptor)이 버림
	// 타입으로 주입받는 곳의 후보가 아님
	@Bean(name = AccommodationDocumentReader.SEARCH_CLIENT, defaultCandidate = false)
	public ElasticsearchAsyncClient accommodationSearchClient(JsonMapper jsonMapper,
		@Value("${spring.elasticsearch.uris}")
		String elasticsearchUrl,
		@Value("${spring.elasticsearch.username:}")
		String username,
		@Value("${spring.elasticsearch.password:}")
		String password) {
		return new ElasticsearchAsyncClient(new Rest5ClientTransport(
			createRestClient(elasticsearchUrl, username, password, SEARCH_TIMEOUTS),
			new Jackson3JsonpMapper(jsonMapper)));
	}

	// 타임아웃은 클라이언트 단위로만 지정(요청별 RequestOptions 없음)
	// Rest5Client는 요청을 보낼 때 요청 설정의 응답 타임아웃(빌더 기본 0, 무제한)으로 소켓 타임아웃을 덮어 응답 타임아웃도 지정
	static Rest5Client createRestClient(String url, String username, String password, ClientTimeouts timeouts) {
		BasicCredentialsProvider credentialsProvider = new BasicCredentialsProvider();
		credentialsProvider.setCredentials(new AuthScope(null, -1),
			new UsernamePasswordCredentials(username, password.toCharArray()));

		return Rest5Client.builder(URI.create(url))
			.setHttpClientConfigCallback(httpClientBuilder -> {
				httpClientBuilder.setDefaultCredentialsProvider(credentialsProvider);
				// 기한을 넘긴 자동 재시도(429·503)가 다른 교환이 반환한 연결을 빌려 버리지 않게 재시도 없음
				timeouts.exchange().ifPresent(exchange -> httpClientBuilder
					.disableAutomaticRetries()
					.addExecInterceptorFirst("exchange-deadline", new ExchangeDeadlineInterceptor(exchange)));
			})
			.setConnectionConfigCallback(connectionConfig -> connectionConfig
				.setConnectTimeout(timeouts.connect())
				.setSocketTimeout(timeouts.response()))
			.setRequestConfigCallback(requestConfig -> requestConfig
				.setConnectionRequestTimeout(timeouts.connectionRequest())
				.setResponseTimeout(timeouts.response()))
			.build();
	}

	/** 연결 풀 대기, 연결, 응답 대기 타임아웃과 교환 전체 기한(없으면 제한 없음, 있으면 자동 재시도 없음) */
	record ClientTimeouts(
		Timeout connectionRequest,
		Timeout connect,
		Timeout response,
		Optional<Timeout> exchange) {
	}
}
