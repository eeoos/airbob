package kr.kro.airbob.core.api.config;

import java.net.URI;

import org.apache.hc.client5.http.auth.AuthScope;
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials;
import org.apache.hc.client5.http.impl.auth.BasicCredentialsProvider;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.elasticsearch.repository.config.EnableElasticsearchRepositories;

import com.fasterxml.jackson.databind.ObjectMapper;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.ElasticsearchTransport;
import co.elastic.clients.transport.rest5_client.Rest5ClientTransport;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;

@Configuration
@EnableElasticsearchRepositories
public class ElasticsearchConfiguration {

	// HttpClient 4 RestClient 때와 같은 연결 10초, 응답 대기 30초
	static final Timeout CONNECT_TIMEOUT = Timeout.ofSeconds(10);
	static final Timeout RESPONSE_TIMEOUT = Timeout.ofSeconds(30);

	@Bean
	public ElasticsearchClient elasticsearchClient(ObjectMapper objectMapper,
		@Value("${spring.elasticsearch.uris}")
		String elasticsearchUrl,
		@Value("${spring.elasticsearch.username:}")
		String username,
		@Value("${spring.elasticsearch.password:}")
		String password) {
		ElasticsearchTransport transport = new Rest5ClientTransport(
			createRestClient(elasticsearchUrl, username, password, RESPONSE_TIMEOUT),
			new JacksonJsonpMapper(objectMapper));

		return new ElasticsearchClient(transport);
	}

	// 타임아웃은 클라이언트 단위로만 지정(요청별 RequestOptions 없음)
	// Rest5Client는 요청을 보낼 때 요청 설정의 응답 타임아웃(빌더 기본 0, 무제한)으로 소켓 타임아웃을 덮어 응답 타임아웃도 지정
	static Rest5Client createRestClient(String url, String username, String password, Timeout responseTimeout) {
		BasicCredentialsProvider credentialsProvider = new BasicCredentialsProvider();
		credentialsProvider.setCredentials(new AuthScope(null, -1),
			new UsernamePasswordCredentials(username, password.toCharArray()));

		return Rest5Client.builder(URI.create(url))
			.setHttpClientConfigCallback(httpClientBuilder -> httpClientBuilder
				.setDefaultCredentialsProvider(credentialsProvider))
			.setConnectionConfigCallback(connectionConfig -> connectionConfig
				.setConnectTimeout(CONNECT_TIMEOUT)
				.setSocketTimeout(responseTimeout))
			.setRequestConfigCallback(requestConfig -> requestConfig
				.setResponseTimeout(responseTimeout))
			.build();
	}
}
