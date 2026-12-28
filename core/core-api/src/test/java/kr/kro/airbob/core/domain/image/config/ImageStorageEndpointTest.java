package kr.kro.airbob.core.domain.image.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;

import io.awspring.cloud.autoconfigure.core.AwsAutoConfiguration;
import io.awspring.cloud.autoconfigure.core.CredentialsProviderAutoConfiguration;
import io.awspring.cloud.autoconfigure.core.RegionProviderAutoConfiguration;
import io.awspring.cloud.autoconfigure.s3.S3AutoConfiguration;
import kr.kro.airbob.client.s3.S3StorageClient;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * 로컬 프로필의 설정 파일로 만든 클라이언트가 어느 저장소를 부르는지, 저장소를 부르지 않고 만들어지는 주소로 확인
 * .env를 읽지 않도록 설정 파일만 속성으로 추가
 */
@Tag("context")
@DisplayName("로컬 프로필의 이미지 저장소 주소")
class ImageStorageEndpointTest {

	private static final String KEY = "uploads/reviews/1/file";

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withInitializer(ImageStorageEndpointTest::addLocalProfile)
		.withConfiguration(AutoConfigurations.of(AwsAutoConfiguration.class, CredentialsProviderAutoConfiguration.class,
			RegionProviderAutoConfiguration.class, S3AutoConfiguration.class))
		.withUserConfiguration(S3StorageConfiguration.class)
		.withPropertyValues("AWS_ACCESS_KEY_ID=test", "AWS_SECRET_ACCESS_KEY=test", "AWS_REGION=ap-northeast-2",
			"AWS_S3_BUCKET_NAME=airbob-dev");

	@Test
	@DisplayName("저장소 주소를 비우면 서명과 호출이 모두 실제 S3를 가리킨다")
	void usesAwsByDefault() {
		runner.withPropertyValues("AWS_S3_ENDPOINT=").run(context -> {
			String expected = "https://airbob-dev.s3.ap-northeast-2.amazonaws.com/" + KEY;
			assertThat(signedUrl(context)).startsWith(expected + "?");
			assertThat(calledUrl(context)).isEqualTo(expected);
		});
	}

	@Test
	@DisplayName("저장소 주소와 경로 방식을 넣으면 서명과 호출이 모두 그 저장소를 가리킨다")
	void usesTheConfiguredStorage() {
		runner.withPropertyValues("AWS_S3_ENDPOINT=http://localhost:9000", "AWS_S3_PATH_STYLE_ACCESS_ENABLED=true")
			.run(context -> {
				String expected = "http://localhost:9000/airbob-dev/" + KEY;
				assertThat(signedUrl(context)).startsWith(expected + "?");
				assertThat(calledUrl(context)).isEqualTo(expected);
			});
	}

	private static String signedUrl(AssertableApplicationContext context) {
		return context.getBean(S3StorageClient.class).signUpload(KEY, "image/jpeg", 1_000, Duration.ofMinutes(10));
	}

	private static String calledUrl(AssertableApplicationContext context) {
		return context.getBean(S3Client.class).utilities().getUrl(url -> url.bucket("airbob-dev").key(KEY)).toString();
	}

	private static void addLocalProfile(ConfigurableApplicationContext context) {
		try {
			new YamlPropertySourceLoader().load("local-profile", new ClassPathResource("application-dev.yaml"))
				.forEach(context.getEnvironment().getPropertySources()::addLast);
		} catch (IOException exception) {
			throw new UncheckedIOException("Failed to load the local profile", exception);
		}
	}
}
