package kr.kro.airbob.core.support.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@DisplayName("프로필별 logback 설정 테스트")
class LoggingConfigurationTest {

	// logging.yml의 logging.config가 활성 프로필 이름으로 파일을 고르므로 파일이 없으면 기동 실패
	// 프로필 목록은 클래스패스의 application-<프로필>.yaml에서 읽어 새 프로필의 누락도 잡음
	@Test
	@DisplayName("application 파일이 있는 프로필마다 logback 파일이 있다")
	void providesLogbackConfigurationForEachProfile() throws IOException {
		List<String> profiles = Arrays.stream(
			new PathMatchingResourcePatternResolver().getResources("classpath*:application-*.yaml"))
			.map(Resource::getFilename)
			.map(name -> name.substring("application-".length(), name.length() - ".yaml".length()))
			.toList();
		assertThat(profiles).contains("dev", "oci", "test");

		assertThat(profiles).allSatisfy(profile -> assertThat(
			new ClassPathResource("logback/logback-" + profile + ".xml").exists())
			.as("logback/logback-%s.xml", profile)
			.isTrue());
	}

	@Test
	@DisplayName("운영 compose가 켜는 프로필의 logback 파일이 있다")
	void providesLogbackConfigurationForTheDeployedProfile() throws IOException {
		Matcher profile = Pattern.compile("(?m)^\\s+- SPRING_PROFILES_ACTIVE=([\\w-]+)$")
			.matcher(Files.readString(Path.of("docker-compose.oci.yml")));
		assertThat(profile.find()).as("docker-compose.oci.yml sets one active profile").isTrue();

		assertThat(new ClassPathResource("logback/logback-" + profile.group(1) + ".xml").exists()).isTrue();
	}
}
