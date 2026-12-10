package kr.kro.airbob.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.mock;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.Jackson3JsonpMapper;
import co.elastic.clients.transport.rest5_client.Rest5ClientTransport;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import kr.kro.airbob.core.domain.search.infrastructure.elasticsearch.ElasticsearchAccommodationIndexAliasBootstrap;
import tools.jackson.databind.json.JsonMapper;

@Tag("context")
// 실제 JUnit 컨텍스트로도 정리 확장을 거쳐 병렬 실행을 거부, 메서드에서는 정리 전후를 보려고 직접 호출
@ExtendWith(SharedElasticsearch.CleanupExtension.class)
@DisplayName("공유 Elasticsearch는 클래스 시작 전 숙소 인덱스를 지운다")
class SharedElasticsearchTest {

	/** 정리 대상이 아닌 대조용 인덱스 */
	private static final String OTHER_INDEX = "shared-elasticsearch-test-other";

	private static Rest5ClientTransport transport;
	private static ElasticsearchAccommodationIndexAliasBootstrap bootstrap;

	@BeforeAll
	static void connect() {
		transport = new Rest5ClientTransport(Rest5Client.builder(URI.create(SharedElasticsearch.uri())).build(),
			new Jackson3JsonpMapper(JsonMapper.builderWithJackson2Defaults().build()));
		bootstrap = new ElasticsearchAccommodationIndexAliasBootstrap(new ElasticsearchClient(transport));
	}

	@AfterAll
	static void disconnect() throws IOException {
		transport.close();
	}

	@Test
	@DisplayName("앞 클래스가 만든 숙소 인덱스와 별칭을 모두 지워 다음 클래스의 bootstrap이 다시 만들 수 있고 다른 인덱스는 남긴다")
	void deletesAccommodationIndicesSoBootstrapCanCreateThemAgain() throws Exception {
		bootstrap.ensureReady();
		send("PUT", "/accommodations-v2");
		send("PUT", "/" + OTHER_INDEX);
		try {
			assertThat(readAccommodationIndices()).containsExactlyInAnyOrder("accommodations-vbootstrap",
				"accommodations-v2");

			new SharedElasticsearch.CleanupExtension().beforeAll(mock(ExtensionContext.class));

			assertThat(readAccommodationIndices()).isEmpty();
			assertThat(send("HEAD", "/" + OTHER_INDEX)).isEqualTo(200);
			bootstrap.ensureReady();
			assertThat(readAccommodationIndices()).containsExactly("accommodations-vbootstrap");
		} finally {
			send("DELETE", "/" + OTHER_INDEX);
		}
	}

	@Test
	@DisplayName("지울 인덱스가 없어도 실패하지 않는다")
	void succeedsWithoutIndices() throws Exception {
		ExtensionContext context = mock(ExtensionContext.class);
		new SharedElasticsearch.CleanupExtension().beforeAll(context);

		new SharedElasticsearch.CleanupExtension().beforeAll(context);

		assertThat(readAccommodationIndices()).isEmpty();
	}

	private static int send(String method, String path) throws IOException, InterruptedException {
		return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(SharedElasticsearch.uri() + path))
			.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding())
			.statusCode();
	}

	private static List<String> readAccommodationIndices() throws IOException, InterruptedException {
		HttpResponse<String> response = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create(SharedElasticsearch.uri() + "/accommodations*")).GET().build(),
			HttpResponse.BodyHandlers.ofString());
		return List.copyOf(JsonMapper.builder().build().readTree(response.body()).propertyNames());
	}
}
