package kr.kro.airbob.testsupport;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;

import tools.jackson.databind.json.JsonMapper;

/**
 * ES 테스트가 함께 쓰는 Elasticsearch 컨테이너(배포와 같은 Dockerfile 이미지)
 * MySQL·Redis 보관 클래스와 나눠, ES 테스트가 처음 참조할 때만 시작
 * 이미지 경로가 저장소 루트 기준이라 테스트 작업 디렉터리가 루트인 test·contextTest에서만 사용
 */
@Tag("context")
public final class SharedElasticsearch {

	private static final GenericContainer<?> ES = new GenericContainer<>(new ImageFromDockerfile()
		.withFileFromPath("Dockerfile", Path.of("docker/elasticsearch/Dockerfile")))
		.withEnv("discovery.type", "single-node")
		.withEnv("xpack.security.enabled", "false")
		.withEnv("xpack.ml.enabled", "false")
		// 운영 compose와 같게 쓰기로 인덱스를 만들지 않음, 테스트는 bootstrap으로 인덱스와 별칭을 만듦
		.withEnv("action.auto_create_index", "false")
		.withEnv("ES_JAVA_OPTS", "-Xms256m -Xmx256m")
		.withExposedPorts(9200)
		.waitingFor(Wait.forHttp("/").forPort(9200).forStatusCode(200))
		.withStartupTimeout(Duration.ofMinutes(2));

	static {
		ES.start();
	}

	private SharedElasticsearch() {}

	public static String uri() {
		return "http://" + ES.getHost() + ":" + ES.getMappedPort(9200);
	}

	/**
	 * 각 테스트 클래스 시작 전 accommodations 인덱스 삭제
	 */
	public static class CleanupExtension implements BeforeAllCallback {

		@Override
		public void beforeAll(ExtensionContext context) throws IOException, InterruptedException {
			SharedContainers.CleanupExtension.rejectParallelExecution(context);
			deleteAccommodationIndices(HttpClient.newHttpClient(), uri());
		}

		/**
		 * accommodations로 시작하는 인덱스를 조회해 이름을 밝혀 삭제, 별칭은 인덱스와 함께 삭제
		 * 문서만 지우면 refresh 전 문서가 남고, 별칭만 지우면 bootstrap이 남은 인덱스를 거부
		 * 와일드카드 삭제는 ES 기본 설정(destructive_requires_name)이 거부
		 * 컨테이너 없이 시험하도록 주소를 받고 바깥 클래스를 건드리지 않음
		 */
		static void deleteAccommodationIndices(HttpClient http, String baseUri)
			throws IOException, InterruptedException {
			HttpResponse<String> found = http.send(HttpRequest.newBuilder(URI.create(baseUri + "/accommodations*"))
				.GET().build(), HttpResponse.BodyHandlers.ofString());
			// 오류 응답의 필드 이름(error, status)을 인덱스로 읽어 지우지 않도록 조회 실패는 바로 중단
			if (found.statusCode() != 200) {
				throw new IllegalStateException("Failed to list the Elasticsearch indices (HTTP " + found.statusCode()
					+ "): " + found.body());
			}
			List<String> indices = List.copyOf(JsonMapper.builder().build().readTree(found.body()).propertyNames());
			if (indices.isEmpty()) {
				return;
			}
			HttpResponse<String> deleted = http.send(HttpRequest.newBuilder(
				URI.create(baseUri + "/" + String.join(",", indices))).DELETE().build(),
				HttpResponse.BodyHandlers.ofString());
			if (deleted.statusCode() != 200) {
				throw new IllegalStateException("Failed to delete the Elasticsearch indices " + indices + ": "
					+ deleted.body());
			}
		}
	}
}
