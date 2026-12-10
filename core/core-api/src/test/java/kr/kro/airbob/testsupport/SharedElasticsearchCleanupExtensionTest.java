package kr.kro.airbob.testsupport;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.mock;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;

import com.sun.net.httpserver.HttpServer;

/**
 * 공유 ES를 띄우지 않는 정리 확장 시험(목 객체와 JDK 내장 HTTP 서버만 사용)
 * 중첩 클래스만 참조해 SharedElasticsearch 초기화가 일어나지 않음
 */
@DisplayName("공유 Elasticsearch 정리 확장은 인덱스를 지우기 전에 실행 조건과 조회 결과를 확인한다")
class SharedElasticsearchCleanupExtensionTest {

	@Test
	@DisplayName("JUnit 병렬 실행이 켜져 있으면 다른 클래스의 인덱스를 지울 수 있어 컨테이너를 쓰기 전에 실패한다")
	void rejectsParallelExecution() {
		ExtensionContext context = mock(ExtensionContext.class);
		given(context.getConfigurationParameter("junit.jupiter.execution.parallel.enabled"))
			.willReturn(Optional.of("true"));

		assertThatThrownBy(() -> new SharedElasticsearch.CleanupExtension().beforeAll(context))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("parallel");
	}

	@Test
	@DisplayName("인덱스 조회가 실패하면 삭제 요청 없이 응답 상태와 본문을 담아 실패한다")
	void failsWithoutDeletingWhenListingFails() throws IOException {
		List<String> methods = new CopyOnWriteArrayList<>();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			methods.add(exchange.getRequestMethod());
			byte[] body = "{\"error\":\"unavailable\",\"status\":503}".getBytes(UTF_8);
			exchange.sendResponseHeaders(503, body.length);
			try (OutputStream response = exchange.getResponseBody()) {
				response.write(body);
			}
		});
		server.start();
		try {
			String baseUri = "http://127.0.0.1:" + server.getAddress().getPort();

			assertThatThrownBy(() -> SharedElasticsearch.CleanupExtension.deleteAccommodationIndices(
				HttpClient.newHttpClient(), baseUri))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("503")
				.hasMessageContaining("unavailable");
			assertThat(methods).containsExactly("GET");
		} finally {
			server.stop(0);
		}
	}
}
