package kr.kro.airbob.core.domain.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Stream;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import io.awspring.cloud.autoconfigure.core.AwsAutoConfiguration;
import io.awspring.cloud.autoconfigure.core.CredentialsProviderAutoConfiguration;
import io.awspring.cloud.autoconfigure.core.RegionProviderAutoConfiguration;
import io.awspring.cloud.autoconfigure.s3.S3AutoConfiguration;
import kr.kro.airbob.ContextTest;
import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.domain.image.config.S3StorageConfiguration;
import kr.kro.airbob.testsupport.ImageStorageContainer;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * 앱과 같은 spring-cloud-aws 자동 구성으로 만든 클라이언트를 서명과 만료를 검사하는 실제 저장소에서 확인
 */
@SpringBootTest(classes = S3StorageConfiguration.class)
@ImportAutoConfiguration({AwsAutoConfiguration.class, CredentialsProviderAutoConfiguration.class,
	RegionProviderAutoConfiguration.class, S3AutoConfiguration.class})
@ContextConfiguration(initializers = ImageStorageContainer.PropertiesInitializer.class)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("이미지 저장소 클라이언트")
class S3StorageClientIntegrationTest extends ContextTest {

	private static final String BUCKET = ImageStorageContainer.BUCKET;
	private static final String JPEG = "image/jpeg";
	private static final Duration TEN_MINUTES = Duration.ofMinutes(10);

	private final S3StorageClient storage;
	private final S3Client client = ImageStorageContainer.shared().client();
	private final HttpClient http = HttpClient.newHttpClient();
	private final String temporaryKey = "uploads/reviews/1/" + UUID.randomUUID();
	private final String finalKey = "reviews/1/" + UUID.randomUUID() + ".jpg";

	S3StorageClientIntegrationTest(S3StorageClient storage) {
		this.storage = storage;
	}

	@Test
	@DisplayName("업로드 주소는 알린 형식과 크기의 파일을 받는다")
	void acceptsTheAnnouncedFile() throws Exception {
		byte[] file = file(1_000);
		String url = storage.signUpload(temporaryKey, JPEG, 1_000, TEN_MINUTES);

		assertThat(upload(url, JPEG, file)).isEqualTo(200);

		assertThat(client.getObjectAsBytes(get -> get.bucket(BUCKET).key(temporaryKey)).asByteArray()).isEqualTo(file);
		assertThat(head(temporaryKey).contentType()).isEqualTo(JPEG);
	}

	static Stream<Arguments> otherFiles() {
		return Stream.of(
			Arguments.of("1바이트 큰 파일", JPEG, 1_001),
			Arguments.of("1바이트 작은 파일", JPEG, 999),
			Arguments.of("형식이 다른 파일", "image/png", 1_000));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("otherFiles")
	@DisplayName("업로드 주소는 알린 것과 크기나 형식이 다른 파일을 403으로 거절한다")
	void rejectsOtherFiles(String label, String contentType, int size) throws Exception {
		String url = storage.signUpload(temporaryKey, JPEG, 1_000, TEN_MINUTES);

		assertThat(upload(url, contentType, file(size))).isEqualTo(403);

		assertMissing(temporaryKey);
	}

	@Test
	@DisplayName("업로드 주소의 경로를 바꾸면 403으로 거절한다")
	void rejectsAnotherKey() throws Exception {
		String url = storage.signUpload(temporaryKey, JPEG, 1_000, TEN_MINUTES);

		assertThat(upload(url.replace(temporaryKey, finalKey), JPEG, file(1_000))).isEqualTo(403);

		assertMissing(finalKey);
	}

	@Test
	@DisplayName("업로드 주소는 정한 시간이 지나면 같은 파일도 403으로 거절한다")
	void rejectsExpiredUrl() throws Exception {
		// 서명 시각은 초 아래를 버려 실제 유효 시간이 최대 1초 짧음, 느린 CI에서도 첫 업로드가 끝날 만큼 여유를 둠
		String url = storage.signUpload(temporaryKey, JPEG, 1_000, Duration.ofSeconds(5));
		assertThat(upload(url, JPEG, file(1_000))).isEqualTo(200);

		Awaitility.await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200))
			.until(() -> upload(url, JPEG, file(1_000)) == 403);
	}

	@Test
	@DisplayName("앞부분을 읽으면 그 바이트와 파일 전체의 크기, 형식, ETag를 돌려준다")
	void readsHead() {
		put(temporaryKey, "0123456789");

		assertThat(storage.readHead(temporaryKey, 8)).hasValueSatisfying(head -> {
			assertThat(head.firstBytes()).asString(StandardCharsets.UTF_8).isEqualTo("01234567");
			assertThat(head.size()).isEqualTo(10);
			assertThat(head.contentType()).isEqualTo(JPEG);
			assertThat(head.eTag()).isEqualTo(head(temporaryKey).eTag());
		});
	}

	@Test
	@DisplayName("읽을 길이보다 짧은 파일은 있는 만큼만 돌려준다")
	void readsHeadOfShortFile() {
		put(temporaryKey, "012");

		assertThat(storage.readHead(temporaryKey, 8)).hasValueSatisfying(head -> {
			assertThat(head.firstBytes()).asString(StandardCharsets.UTF_8).isEqualTo("012");
			assertThat(head.size()).isEqualTo(3);
		});
	}

	@Test
	@DisplayName("없는 파일의 앞부분은 빈 값이다")
	void readsNothingForMissingFile() {
		assertThat(storage.readHead(temporaryKey, 8)).isEmpty();
	}

	@Test
	@DisplayName("복사한 파일은 내용이 같고, 올린 쪽이 붙인 메타데이터 대신 정한 Content-Type만 가진다")
	void copiesWithoutUploaderMetadata() throws Exception {
		String url = storage.signUpload(temporaryKey, JPEG, 1_000, TEN_MINUTES);
		assertThat(upload(url, JPEG, file(1_000), "Cache-Control", "max-age=1", "Content-Encoding", "gzip",
			"Content-Disposition", "attachment", "Content-Language", "ko")).isEqualTo(200);
		assertThat(head(temporaryKey).contentEncoding()).isEqualTo("gzip");

		assertThat(storage.copyIfUnchanged(temporaryKey, readETag(), finalKey, JPEG)).isTrue();

		assertThat(client.getObjectAsBytes(get -> get.bucket(BUCKET).key(finalKey)).asByteArray())
			.isEqualTo(file(1_000));
		HeadObjectResponse copied = head(finalKey);
		assertThat(copied.contentType()).isEqualTo(JPEG);
		assertThat(copied.cacheControl()).isNull();
		assertThat(copied.contentEncoding()).isNull();
		assertThat(copied.contentDisposition()).isNull();
		assertThat(copied.contentLanguage()).isNull();
		assertThat(copied.metadata()).isEmpty();
	}

	@Test
	@DisplayName("앞부분을 읽은 뒤 내용이 바뀐 파일은 복사하지 않고 false로 알린다")
	void doesNotCopyChangedFile() {
		put(temporaryKey, "checked");
		String eTag = readETag();
		put(temporaryKey, "changed");

		assertThat(storage.copyIfUnchanged(temporaryKey, eTag, finalKey, JPEG)).isFalse();

		assertMissing(finalKey);
	}

	@Test
	@DisplayName("앞부분을 읽은 뒤 지워진 파일은 복사하지 않고 false로 알린다")
	void doesNotCopyDeletedFile() {
		put(temporaryKey, "checked");
		String eTag = readETag();
		storage.delete(temporaryKey);

		assertThat(storage.copyIfUnchanged(temporaryKey, eTag, finalKey, JPEG)).isFalse();

		assertMissing(finalKey);
	}

	private String readETag() {
		return storage.readHead(temporaryKey, 8).map(ObjectHead::eTag).orElseThrow();
	}

	private void put(String key, String content) {
		client.putObject(put -> put.bucket(BUCKET).key(key).contentType(JPEG), RequestBody.fromString(content));
	}

	private HeadObjectResponse head(String key) {
		return client.headObject(head -> head.bucket(BUCKET).key(key));
	}

	private void assertMissing(String key) {
		assertThatThrownBy(() -> head(key)).isInstanceOf(NoSuchKeyException.class);
	}

	private int upload(String url, String contentType, byte[] file, String... headers) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
			.header("Content-Type", contentType)
			.PUT(HttpRequest.BodyPublishers.ofByteArray(file));
		if (headers.length > 0) {
			request.headers(headers);
		}
		return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	private static byte[] file(int size) {
		byte[] file = new byte[size];
		Arrays.fill(file, (byte)7);
		return file;
	}
}
