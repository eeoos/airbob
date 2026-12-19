package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.transport.rest5_client.low_level.Request;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import kr.kro.airbob.core.domain.reservation.policy.StayTimeZones;
import kr.kro.airbob.core.domain.search.AccommodationDocumentReader;
import kr.kro.airbob.core.domain.search.AccommodationSearchCondition;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("Elasticsearch 연결 설정 테스트")
class ElasticsearchConfigurationTest {

	// 웹 서버 한도(60초)보다 짧은, 검색 조회의 응답 한도
	private static final Duration SEARCH_DEADLINE = Duration.ofSeconds(10);
	private static final AccommodationSearchCondition SEOUL = new AccommodationSearchCondition("서울", null, null,
		null, null, 1, null, null, null, null);

	@Test
	@org.junit.jupiter.api.Timeout(value = 10, unit = TimeUnit.SECONDS)
	@DisplayName("Elasticsearch가 연결만 받고 응답하지 않으면 응답 타임아웃에서 실패한다")
	void failsAtResponseTimeoutWhenServerNeverResponds() throws IOException {
		// accept하지 않아도 연결은 백로그에서 성립하고 요청에는 응답이 없음
		// 서버와 클라이언트가 같은 주소를 써야 연결 거부가 아닌 응답 대기에서 실패
		InetAddress loopback = InetAddress.getByName("127.0.0.1");
		try (ServerSocket silentServer = new ServerSocket(0, 1, loopback);
			Rest5Client restClient = ElasticsearchConfiguration.createRestClient(
				"http://127.0.0.1:" + silentServer.getLocalPort(), "", "",
				new ElasticsearchConfiguration.ClientTimeouts(Timeout.ofSeconds(1), Timeout.ofSeconds(1),
					Timeout.ofMilliseconds(300)))) {
			assertThatThrownBy(() -> restClient.performRequest(new Request("GET", "/")))
				.isInstanceOf(SocketTimeoutException.class);
		}
	}

	@Test
	@org.junit.jupiter.api.Timeout(value = 30, unit = TimeUnit.SECONDS)
	@DisplayName("검색 엔진이 응답하지 않으면 연결 풀이 찬 뒤의 검색까지 모두 10초 안에 503(SE001)이 된다")
	void searchFailsAsUnavailableWithinTenSecondsEvenWhenThePoolIsFull() throws Exception {
		// 경로당 연결 10개가 응답을 기다리는 동안 11·12번째 검색은 풀을 기다림
		InetAddress loopback = InetAddress.getByName("127.0.0.1");
		ExecutorService searches = Executors.newFixedThreadPool(12);
		try (ServerSocket silentServer = new ServerSocket(0, 100, loopback);
			ElasticsearchClient client = searchClient("http://127.0.0.1:" + silentServer.getLocalPort())) {
			AccommodationDocumentReader reader = new AccommodationDocumentReader(client);
			long startedAt = System.nanoTime();

			List<CompletableFuture<Duration>> results = IntStream.range(0, 12)
				.mapToObj(index -> CompletableFuture.supplyAsync(() -> failedAfter(reader, startedAt), searches))
				.toList();

			assertThat(results).allSatisfy(result -> assertThat(result.get()).isLessThan(SEARCH_DEADLINE));
		} finally {
			searches.shutdownNow();
		}
	}

	private static ElasticsearchClient searchClient(String url) {
		return new ElasticsearchConfiguration().accommodationSearchClient(JsonMapper.builder().build(), url, "", "");
	}

	// 검색이 503(SE001)로 실패하기까지 걸린 시간
	private static Duration failedAfter(AccommodationDocumentReader reader, long startedAt) {
		assertThatThrownBy(() -> reader.search(SEOUL, StayTimeZones.NONE, 0))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE));
		return Duration.ofNanos(System.nanoTime() - startedAt);
	}
}
