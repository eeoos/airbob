package kr.kro.airbob.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ExpirationStatus;

/**
 * docker/image-storage의 설정 파일이 뜻대로 동작하는지 확인
 * CORS와 만료 규칙은 운영 버킷에도 적용하는 파일
 */
@Tag("context")
@DisplayName("이미지 저장소의 버킷 설정")
class ImageStorageContainerTest {

	private static final String BUCKET = ImageStorageContainer.BUCKET;

	private final ImageStorageContainer storage = ImageStorageContainer.shared();
	private final S3Client client = storage.client();
	private final HttpClient http = HttpClient.newHttpClient();

	@Test
	@DisplayName("CORS는 프런트의 세 출처에서 Content-Type을 붙인 PUT만 허용한다")
	void storesCorsRules() {
		assertThat(client.getBucketCors(cors -> cors.bucket(BUCKET)).corsRules()).singleElement()
			.satisfies(rule -> {
				assertThat(rule.allowedOrigins()).containsExactly("https://www.airbob.cloud", "http://localhost:3000",
					"http://127.0.0.1:3000");
				assertThat(rule.allowedMethods()).containsExactly("PUT");
				assertThat(rule.allowedHeaders()).containsExactly("Content-Type");
			});
	}

	@Test
	@DisplayName("만료 규칙은 uploads/의 파일과 그 이전 버전을 1일 뒤에 지운다")
	void storesLifecycleRules() {
		assertThat(client.getBucketLifecycleConfiguration(lifecycle -> lifecycle.bucket(BUCKET)).rules())
			.singleElement().satisfies(rule -> {
				assertThat(rule.status()).isEqualTo(ExpirationStatus.ENABLED);
				assertThat(rule.filter().prefix()).isEqualTo("uploads/");
				assertThat(rule.expiration().days()).isEqualTo(1);
				assertThat(rule.noncurrentVersionExpiration().noncurrentDays()).isEqualTo(1);
			});
	}

	@Test
	@DisplayName("만료 예정일은 uploads/의 파일에만 있다")
	void expiresOnlyTemporaryFiles() {
		put("uploads/reviews/1/expiring");
		put("reviews/1/kept.jpg");

		assertThat(client.headObject(head -> head.bucket(BUCKET).key("uploads/reviews/1/expiring")).expiration())
			.contains("expiry-date=");
		assertThat(client.headObject(head -> head.bucket(BUCKET).key("reviews/1/kept.jpg")).expiration()).isNull();
	}

	@ParameterizedTest
	@ValueSource(strings = {"https://www.airbob.cloud", "http://localhost:3000", "http://127.0.0.1:3000"})
	@DisplayName("허용한 출처의 CORS 사전 요청은 통과한다")
	void acceptsPreflightFromAllowedOrigins(String origin) throws Exception {
		HttpResponse<Void> response = preflight(origin);

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue(origin);
		assertThat(response.headers().firstValue("Access-Control-Allow-Methods")).hasValue("PUT");
		assertThat(response.headers().firstValue("Access-Control-Allow-Headers"))
			.hasValueSatisfying(headers -> assertThat(headers).isEqualToIgnoringCase("content-type"));
	}

	@Test
	@DisplayName("다른 출처의 CORS 사전 요청에는 허용 헤더를 주지 않는다")
	void rejectsPreflightFromOtherOrigins() throws Exception {
		HttpResponse<Void> response = preflight("https://elsewhere.example.com");

		assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {"accommodationInfos/1/a.jpg", "reviews/1/a.jpg", "promotions/1/a.jpg"})
	@DisplayName("최종 경로의 파일은 익명으로 읽히고 같은 파일의 임시 경로는 읽히지 않는다")
	void publishesOnlyFinalPaths(String key) throws Exception {
		put(key);
		put("uploads/" + key);

		assertThat(getAnonymously(key)).isEqualTo(200);
		assertThat(getAnonymously("uploads/" + key)).isEqualTo(403);
	}

	private void put(String key) {
		client.putObject(put -> put.bucket(BUCKET).key(key).contentType("image/jpeg"), RequestBody.fromString("image"));
	}

	private HttpResponse<Void> preflight(String origin) throws Exception {
		return http.send(HttpRequest.newBuilder(uri("uploads/reviews/1/new"))
			.method("OPTIONS", HttpRequest.BodyPublishers.noBody())
			.header("Origin", origin)
			.header("Access-Control-Request-Method", "PUT")
			.header("Access-Control-Request-Headers", "content-type")
			.build(), HttpResponse.BodyHandlers.discarding());
	}

	private int getAnonymously(String key) throws Exception {
		return http.send(HttpRequest.newBuilder(uri(key)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	private URI uri(String key) {
		return URI.create(storage.endpoint() + "/" + BUCKET + "/" + key);
	}
}
