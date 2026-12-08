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

	@Bean
	public ElasticsearchClient elasticsearchClient(ObjectMapper objectMapper,
		@Value("${spring.elasticsearch.uris}")
		String elasticsearchUrl,
		@Value("${spring.elasticsearch.username:}")
		String username,
		@Value("${spring.elasticsearch.password:}")
		String password) {
		BasicCredentialsProvider credentialsProvider = new BasicCredentialsProvider();
		credentialsProvider.setCredentials(new AuthScope(null, -1),
			new UsernamePasswordCredentials(username, password.toCharArray()));

		// 타임아웃은 클라이언트 단위로만 지정(요청별 RequestOptions 없음)
		// 연결 10초, 소켓 30초는 HttpClient 4 RestClient 때와 같은 값
		Rest5Client restClient = Rest5Client.builder(URI.create(elasticsearchUrl))
			.setHttpClientConfigCallback(httpClientBuilder -> httpClientBuilder
				.setDefaultCredentialsProvider(credentialsProvider))
			.setConnectionConfigCallback(connectionConfig -> connectionConfig
				.setConnectTimeout(Timeout.ofMilliseconds(10000))
				.setSocketTimeout(Timeout.ofMilliseconds(30000)))
			.build();

		ElasticsearchTransport transport = new Rest5ClientTransport(
			restClient, new JacksonJsonpMapper(objectMapper));

		return new ElasticsearchClient(transport);
	}
}
