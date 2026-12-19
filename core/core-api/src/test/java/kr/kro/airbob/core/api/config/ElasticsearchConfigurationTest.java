package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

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
import java.util.Optional;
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
					Timeout.ofMilliseconds(300), Optional.empty()))) {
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

	@Test
	@DisplayName("색인·별칭·Spring Data가 쓰는 기본 클라이언트는 풀 대기 30초, 연결 10초, 응답 대기 30초를 쓰고 교환 기한은 없다")
	void usesTheHttpClient4DeadlinesForTheDefaultClient() {
		assertThat(ElasticsearchConfiguration.DEFAULT_TIMEOUTS).isEqualTo(new ElasticsearchConfiguration.ClientTimeouts(
			Timeout.ofSeconds(30), Timeout.ofSeconds(10), Timeout.ofSeconds(30), Optional.empty()));
	}

	@Test
	@org.junit.jupiter.api.Timeout(value = 30, unit = TimeUnit.SECONDS)
	@DisplayName("검색 엔진이 응답을 조금씩 보내 응답 대기 제한에 걸리지 않아도 호출 10초에 503(SE001)이고, 응답 상태·재시도·인증 요구·응답 머리·압축·연결 재사용에 관계없이 그 연결을 닫는다")
	void failsSearchAtTheDeadlineAndClosesTheConnectionWhenTheResponseTrickles() throws Exception {
		// 여러 경우를 동시에 돌려 기다림은 한 번(10초)
		List<TrickleCase> cases = List.of(new TrickleCase(TrickledResponse.OK_BODY, 0),
			new TrickleCase(TrickledResponse.OK_BODY, 1), new TrickleCase(TrickledResponse.ERROR_BODY, 0),
			new TrickleCase(TrickledResponse.ERROR_BODY, 1), new TrickleCase(TrickledResponse.RETRIED_BODY, 0),
			new TrickleCase(TrickledResponse.AUTH_CHALLENGE_BODY, 0), new TrickleCase(TrickledResponse.HEAD, 1),
			new TrickleCase(TrickledResponse.GZIP_BODY, 0));
		try (ExecutorService searches = Executors.newVirtualThreadPerTaskExecutor()) {
			List<CompletableFuture<TrickleOutcome>> outcomes = cases.stream()
				.map(trickleCase -> CompletableFuture.supplyAsync(() -> searchTricklingServer(trickleCase), searches))
				.toList();

			assertThat(outcomes).allSatisfy(pending -> {
				TrickleOutcome outcome = pending.get();
				assertThat(outcome.elapsed()).as(outcome.trickleCase().toString())
					.isBetween(SEARCH_DEADLINE, SEARCH_DEADLINE.plusSeconds(1));
				assertThat(outcome.connectionClosed()).as(outcome.trickleCase().toString()).isTrue();
				// 앞선 정상 검색이 있으면 그 연결을 재사용한 요청
				assertThat(outcome.trickledSocket()).as(outcome.trickleCase().toString()).isEqualTo(1);
			});
		}
	}

	@Test
	@org.junit.jupiter.api.Timeout(value = 30, unit = TimeUnit.SECONDS)
	@DisplayName("검색 엔진이 Retry-After와 함께 503으로 답하면 HTTP 클라이언트가 다시 보내지 않고 바로 503(SE001)이다")
	void failsSearchWithoutRetryingWhenTheEngineIsUnavailable() throws Exception {
		AtomicInteger requests = new AtomicInteger();
		try (ServerSocket server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
			ElasticsearchAsyncClient client = searchClient("http://127.0.0.1:" + server.getLocalPort())) {
			Thread.ofVirtual().start(() -> serveUnavailable(server, requests));
			AccommodationDocumentReader reader = new AccommodationDocumentReader(client);

			Duration elapsed = failedAfter(reader, System.nanoTime());

			assertThat(elapsed).isLessThan(Duration.ofSeconds(1));
			// 재시도는 Retry-After(1초) 뒤에 옴
			await().during(Duration.ofMillis(1_500)).atMost(Duration.ofSeconds(3)).until(() -> requests.get() == 1);
		}
	}

	// 요청마다 Retry-After 1초를 붙인 503 오류 응답으로 답함
	private static void serveUnavailable(ServerSocket server, AtomicInteger requests) {
		byte[] body = "{\"error\":{\"type\":\"unavailable\",\"reason\":\"synthetic\"},\"status\":503}"
			.getBytes(StandardCharsets.UTF_8);
		try {
			while (true) {
				Socket socket = server.accept();
				Thread.ofVirtual().start(() -> {
					try (socket) {
						InputStream in = socket.getInputStream();
						OutputStream out = socket.getOutputStream();
						while (true) {
							readRequest(in);
							requests.incrementAndGet();
							out.write(("HTTP/1.1 503 Service Unavailable\r\nRetry-After: 1\r\n"
								+ "Content-Type: application/json\r\nX-Elastic-Product: Elasticsearch\r\n"
								+ "Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
							out.write(body);
							out.flush();
						}
					} catch (IOException closed) {
						// 클라이언트가 연결을 닫으면 끝남
					}
				});
			}
		} catch (IOException serverClosed) {
			// 시험이 서버 소켓을 닫으면 끝남
		}
	}

	// 머리를 먼저 보내고 나머지 바이트를 2초마다 하나씩 보내는 응답
	private enum TrickledResponse {
		OK_BODY(head("200 OK", ""), repeat(' ')),
		ERROR_BODY(head("500 Internal Server Error", ""), repeat(' ')),
		// HTTP 클라이언트가 본문을 버린 뒤 자동 재시도하는 상태
		RETRIED_BODY(head("503 Service Unavailable", ""), repeat(' ')),
		// HTTP 클라이언트가 인증 재요청을 판단하는 응답
		AUTH_CHALLENGE_BODY(head("401 Unauthorized", "WWW-Authenticate: Basic realm=\"es\"\r\n"), repeat(' ')),
		// 머리가 끝나지 않음
		HEAD("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nX-Slow: ", repeat('a')),
		// 압축 해제 결과가 나오기 전의 gzip 머리 바이트
		GZIP_BODY(head("200 OK", "Content-Encoding: gzip\r\n"),
			new byte[] {0x1f, (byte)0x8b, 0x08, 0, 0, 0, 0, 0, 0, (byte)0xff, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});

		private final byte[] head;
		private final byte[] trickle;

		TrickledResponse(String head, byte[] trickle) {
			this.head = head.getBytes(StandardCharsets.US_ASCII);
			this.trickle = trickle;
		}

		private static String head(String status, String extraHeaders) {
			return "HTTP/1.1 " + status + "\r\nContent-Type: application/json\r\nX-Elastic-Product: Elasticsearch\r\n"
				+ extraHeaders + "Content-Length: 100\r\n\r\n";
		}

		private static byte[] repeat(char filler) {
			byte[] bytes = new byte[20];
			java.util.Arrays.fill(bytes, (byte)filler);
			return bytes;
		}
	}

	// 조금씩 보내는 응답, 그 전에 같은 서버에서 끝낸 정상 검색 수
	private record TrickleCase(TrickledResponse response, int earlierSearches) {
	}

	// 503까지 걸린 시간, 그 뒤 3초 안에 조금씩 보내던 연결이 닫혔는지, 조금씩 보낸 요청이 몇 번째로 연 소켓에서 왔는지
	private record TrickleOutcome(TrickleCase trickleCase, Duration elapsed, boolean connectionClosed,
		int trickledSocket) {
	}

	private static TrickleOutcome searchTricklingServer(TrickleCase trickleCase) {
		CountDownLatch trickledConnectionClosed = new CountDownLatch(1);
		AtomicInteger trickledSocket = new AtomicInteger();
		try (ServerSocket server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
			ElasticsearchAsyncClient client = searchClient("http://127.0.0.1:" + server.getLocalPort())) {
			Thread.ofVirtual().start(() -> serve(server, trickleCase, trickledSocket, trickledConnectionClosed));
			AccommodationDocumentReader reader = new AccommodationDocumentReader(client);
			for (int search = 0; search < trickleCase.earlierSearches(); search++) {
				assertThat(reader.search(SEOUL, StayTimeZones.NONE, 0).documents()).isEmpty();
			}

			Duration elapsed = failedAfter(reader, System.nanoTime());

			return new TrickleOutcome(trickleCase, elapsed, trickledConnectionClosed.await(3, TimeUnit.SECONDS),
				trickledSocket.get());
		} catch (IOException | InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	// 처음 earlierSearches개의 요청은 빈 검색 결과로 답하고, 그 뒤 요청에는 조금씩 보내는 응답
	// 2초마다 바이트를 보내 응답 대기 제한(6초)에는 걸리지 않음, 연결마다 가상 스레드 하나
	private static void serve(ServerSocket server, TrickleCase trickleCase, AtomicInteger trickledSocket,
		CountDownLatch trickledConnectionClosed) {
		AtomicInteger requests = new AtomicInteger();
		try {
			for (int socketNumber = 1;; socketNumber++) {
				Socket socket = server.accept();
				int number = socketNumber;
				Thread.ofVirtual().start(() -> serveConnection(socket, number, trickleCase, requests, trickledSocket,
					trickledConnectionClosed));
			}
		} catch (IOException serverClosed) {
			// 시험이 서버 소켓을 닫으면 끝남
		}
	}

	private static void serveConnection(Socket socket, int socketNumber, TrickleCase trickleCase,
		AtomicInteger requests, AtomicInteger trickledSocket, CountDownLatch trickledConnectionClosed) {
		try (socket) {
			InputStream in = socket.getInputStream();
			OutputStream out = socket.getOutputStream();
			while (true) {
				readRequest(in);
				if (requests.incrementAndGet() <= trickleCase.earlierSearches()) {
					writeEmptySearchResponse(out);
					continue;
				}
				trickledSocket.compareAndSet(0, socketNumber);
				Thread.ofVirtual().start(() -> notifyWhenClosed(in, trickledConnectionClosed));
				out.write(trickleCase.response().head);
				out.flush();
				for (int index = 0; index < trickleCase.response().trickle.length
					&& trickledConnectionClosed.getCount() > 0; index++) {
					Thread.sleep(2_000);
					out.write(trickleCase.response().trickle[index]);
					out.flush();
				}
				return;
			}
		} catch (IOException | InterruptedException ignored) {
			// 클라이언트가 연결을 닫으면 읽기·쓰기 실패로 끝남
		}
	}

	private static void writeEmptySearchResponse(OutputStream out) throws IOException {
		out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nX-Elastic-Product: Elasticsearch\r\n"
			+ "Content-Length: " + EMPTY_SEARCH_RESPONSE.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
		out.write(EMPTY_SEARCH_RESPONSE);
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
