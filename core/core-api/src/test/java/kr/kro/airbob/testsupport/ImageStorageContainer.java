package kr.kro.airbob.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import com.github.dockerjava.api.command.InspectContainerResponse;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketLifecycleConfiguration;
import software.amazon.awssdk.services.s3.model.CORSConfiguration;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.utils.builder.SdkBuilder;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로컬 compose와 같은 이미지와 버킷 설정의 S3 호환 저장소(RustFS)
 * 서명과 만료를 실제로 검사하므로 이미지의 직접 업로드와 확정을 보는 테스트에서만 사용, 나머지는 S3Template·S3Client 목 유지
 * 설정 파일 경로가 저장소 루트 기준이라 테스트 작업 디렉터리가 루트인 test·contextTest에서만 사용
 */
@Tag("context")
public final class ImageStorageContainer extends GenericContainer<ImageStorageContainer> {

	/** 익명 읽기 정책 파일의 리소스가 가리키는 버킷 */
	public static final String BUCKET = "airbob-dev";
	private static final String ACCESS_KEY = "airbob-local";
	private static final String SECRET_KEY = "airbob-local-secret";
	private static final Region REGION = Region.AP_NORTHEAST_2;
	private static final int S3_PORT = 9000;
	private static final Path CONFIGURATION = Path.of("docker/image-storage");
	// 파일은 AWS CLI 형식(CORSRules), SDK 빌더의 이름(corsRules)과 대소문자만 다름
	// 모르는 이름은 무시하지 않고 실패
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_PROPERTIES)
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	private S3Client client;

	private ImageStorageContainer() {
		super(DockerImageName.parse("rustfs/rustfs:1.1.0"));
		withEnv("RUSTFS_ACCESS_KEY", ACCESS_KEY);
		withEnv("RUSTFS_SECRET_KEY", SECRET_KEY);
		// 앱의 리전과 다르면 버킷을 만들 때 거절
		withEnv("RUSTFS_REGION", REGION.id());
		withExposedPorts(S3_PORT);
		waitingFor(Wait.forHttp("/health/ready").forPort(S3_PORT));
	}

	/**
	 * 한 번의 테스트 실행(JVM)에서 함께 쓰는 컨테이너, 처음 부를 때 시작
	 */
	public static ImageStorageContainer shared() {
		return Shared.INSTANCE;
	}

	public URI endpoint() {
		return URI.create("http://" + getHost() + ":" + getMappedPort(S3_PORT));
	}

	/**
	 * 앱을 거치지 않고 저장소의 상태를 준비하고 확인하는 클라이언트
	 */
	public S3Client client() {
		return client;
	}

	/** prefix로 시작하는 파일의 키 */
	public List<String> keys(String prefix) {
		return client.listObjectsV2(list -> list.bucket(BUCKET).prefix(prefix)).contents().stream()
			.map(S3Object::key).toList();
	}

	/** 버킷의 설정은 두고 파일만 모두 삭제 */
	public void clear() {
		keys("").forEach(key -> client.deleteObject(delete -> delete.bucket(BUCKET).key(key)));
	}

	@Override
	protected void containerIsStarted(InspectContainerResponse containerInfo) {
		client = S3Client.builder()
			.endpointOverride(endpoint())
			.forcePathStyle(true)
			.region(REGION)
			.credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
			.build();
		client.createBucket(bucket -> bucket.bucket(BUCKET));
		client.putBucketCors(cors -> cors.bucket(BUCKET)
			.corsConfiguration(read("cors.json", CORSConfiguration.serializableBuilderClass())));
		client.putBucketLifecycleConfiguration(lifecycle -> lifecycle.bucket(BUCKET)
			.lifecycleConfiguration(read("lifecycle.json", BucketLifecycleConfiguration.serializableBuilderClass())));
		client.putBucketPolicy(policy -> policy.bucket(BUCKET).policy(read("local-read-policy.json")));
	}

	/**
	 * 앱이 이 컨테이너를 이미지 저장소로 쓰게 하는 속성, 공개 주소도 CloudFront 대신 이 컨테이너
	 */
	public static class PropertiesInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

		@Override
		public void initialize(ConfigurableApplicationContext applicationContext) {
			TestPropertyValues.of(
				"spring.cloud.aws.s3.endpoint=" + shared().endpoint(),
				"spring.cloud.aws.s3.path-style-access-enabled=true",
				"spring.cloud.aws.credentials.access-key=" + ACCESS_KEY,
				"spring.cloud.aws.credentials.secret-key=" + SECRET_KEY,
				"spring.cloud.aws.region.static=" + REGION.id(),
				"cloud.aws.s3.bucket=" + BUCKET,
				"cloud.cloudfront.domain=" + shared().endpoint() + "/" + BUCKET)
				.applyTo(applicationContext);
		}
	}

	private static <T> T read(String fileName, Class<? extends SdkBuilder<?, T>> builder) {
		return JSON.readValue(read(fileName), builder).build();
	}

	private static String read(String fileName) {
		try {
			return Files.readString(CONFIGURATION.resolve(fileName));
		} catch (IOException exception) {
			throw new UncheckedIOException("Failed to read the image storage configuration " + fileName, exception);
		}
	}

	private static final class Shared {

		private static final ImageStorageContainer INSTANCE = new ImageStorageContainer();

		static {
			INSTANCE.start();
		}
	}
}
