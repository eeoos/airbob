package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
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
	private static final byte[] EMPTY_SEARCH_RESPONSE = ("{\"took\":1,\"timed_out\":false,\"_shards\":{\"total\":1,"
		+ "\"successful\":1,\"skipped\":0,\"failed\":0},\"hits\":{\"total\":{\"value\":0,\"relation\":\"eq\"},"
		+ "\"hits\":[]}}").getBytes(StandardCharsets.UTF_8);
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
					Timeout.ofMilliseconds(300)),
				true)) {
			assertThatThrownBy(() -> restClient.performRequest(new Request("GET", "/")))
				.isInstanceOf(SocketTimeoutException.class);
		}
	}

	@Test
	@org.junit.jupiter.api.Timeout(value = 30, unit = TimeUnit.SECONDS)
	@DisplayName("검색 엔진이 응답하지 않으면 연결 풀이 찬 뒤의 검색까지 모두 10초 안에 503(SE001)이 된다")
	void failsSearchAsUnavailableWithinTenSecondsEvenWhenThePoolIsFull() throws Exception {
		// 경로당 연결 10개가 응답을 기다리는 동안 11·12번째 검색은 풀을 기다림
		InetAddress loopback = InetAddress.getByName("127.0.0.1");
		ExecutorService searches = Executors.newFixedThreadPool(12);
		try (ServerSocket silentServer = new ServerSocket(0, 100, loopback);
			ElasticsearchAsyncClient client = searchClient("http://127.0.0.1:" + silentServer.getLocalPort())) {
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

	@ParameterizedTest(name = "앞선 정상 검색 {0}번")
	@ValueSource(ints = {0, 1})
	@org.junit.jupiter.api.Timeout(value = 30, unit = TimeUnit.SECONDS)
	@DisplayName("검색 엔진이 응답을 조금씩 보내 응답 대기 제한에 걸리지 않아도 호출 10초에 503(SE001)이고, 앞선 검색이 있었어도 그 요청의 연결을 닫는다")
	void failsSearchAtTheDeadlineAndClosesTheConnectionWhenTheResponseTrickles(int earlierSearches)
		throws Exception {
		InetAddress loopback = InetAddress.getByName("127.0.0.1");
		CountDownLatch trickledConnectionClosed = new CountDownLatch(1);
		try (ServerSocket server = new ServerSocket(0, 10, loopback);
			ElasticsearchAsyncClient client = searchClient("http://127.0.0.1:" + server.getLocalPort())) {
			Thread.ofVirtual().start(() -> serve(server, earlierSearches, trickledConnectionClosed));
			AccommodationDocumentReader reader = new AccommodationDocumentReader(client);
			for (int search = 0; search < earlierSearches; search++) {
				assertThat(reader.search(SEOUL, StayTimeZones.NONE, 0).documents()).isEmpty();
			}

			Duration elapsed = failedAfter(reader, System.nanoTime());

			assertThat(elapsed).isBetween(SEARCH_DEADLINE, SEARCH_DEADLINE.plusSeconds(1));
			assertThat(trickledConnectionClosed.await(3, TimeUnit.SECONDS)).isTrue();
		}
	}

	// 처음 normalResponses개의 요청은 빈 검색 결과로 답하고, 그 뒤 요청은 응답 머리 뒤 본문을 2초마다 1바이트씩 보냄
	// 응답을 조금씩 보내 응답 대기 제한(6초)에는 걸리지 않음, 연결마다 가상 스레드 하나
	private static void serve(ServerSocket server, int normalResponses, CountDownLatch trickledConnectionClosed) {
		AtomicInteger requests = new AtomicInteger();
		try {
			while (true) {
				Socket socket = server.accept();
				Thread.ofVirtual()
					.start(() -> serveConnection(socket, normalResponses, requests, trickledConnectionClosed));
			}
		} catch (IOException serverClosed) {
			// 시험이 서버 소켓을 닫으면 끝남
		}
	}

	private static void serveConnection(Socket socket, int normalResponses, AtomicInteger requests,
		CountDownLatch trickledConnectionClosed) {
		try (socket) {
			InputStream in = socket.getInputStream();
			OutputStream out = socket.getOutputStream();
			while (true) {
				readRequest(in);
				if (requests.incrementAndGet() <= normalResponses) {
					writeHead(out, EMPTY_SEARCH_RESPONSE.length);
					out.write(EMPTY_SEARCH_RESPONSE);
					out.flush();
					continue;
				}
				Thread.ofVirtual().start(() -> notifyWhenClosed(in, trickledConnectionClosed));
				writeHead(out, 100);
				for (int second = 0; second < 40 && trickledConnectionClosed.getCount() > 0; second += 2) {
					Thread.sleep(2_000);
					out.write(' ');
					out.flush();
				}
				return;
			}
		} catch (IOException | InterruptedException ignored) {
			// 클라이언트가 연결을 닫으면 읽기·쓰기 실패로 끝남
		}
	}

	private static void writeHead(OutputStream out, int contentLength) throws IOException {
		out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nX-Elastic-Product: Elasticsearch\r\n"
			+ "Content-Length: " + contentLength + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
		out.flush();
	}

	// 요청 머리와 본문(검색 클라이언트는 청크로 보냄)을 읽음, 연결이 닫히면 IOException
	private static void readRequest(InputStream in) throws IOException {
		boolean chunked = false;
		int contentLength = 0;
		for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
			String header = line.toLowerCase(Locale.ROOT);
			chunked |= header.equals("transfer-encoding: chunked");
			if (header.startsWith("content-length:")) {
				contentLength = Integer.parseInt(header.substring("content-length:".length()).trim());
			}
		}
		if (!chunked) {
			in.readNBytes(contentLength);
			return;
		}
		for (int size = Integer.parseInt(readLine(in), 16); size > 0; size = Integer.parseInt(readLine(in), 16)) {
			in.readNBytes(size);
			readLine(in);
		}
		readLine(in);
	}

	private static String readLine(InputStream in) throws IOException {
		StringBuilder line = new StringBuilder();
		for (int next = in.read(); next != '\n'; next = in.read()) {
			if (next == -1) {
				throw new IOException("connection closed");
			}
			if (next != '\r') {
				line.append((char)next);
			}
		}
		return line.toString();
	}

	// 클라이언트가 연결을 닫을 때까지 받은 바이트를 버림, 입력 스트림을 닫으면 소켓도 닫혀 닫지 않음
	private static void notifyWhenClosed(InputStream in, CountDownLatch closed) {
		try {
			while (in.read() != -1) {
				// 버림
			}
		} catch (IOException ignored) {
			// 연결 재설정도 닫힘으로 봄
		}
		closed.countDown();
	}

	private static ElasticsearchAsyncClient searchClient(String url) {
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
