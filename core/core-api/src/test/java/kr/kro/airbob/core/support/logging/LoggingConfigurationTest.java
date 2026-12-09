package kr.kro.airbob.core.support.logging;

import static java.nio.charset.StandardCharsets.UTF_8;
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
		List<String> profiles = profiles();
		assertThat(profiles).contains("dev", "oci", "test");

		assertThat(profiles).allSatisfy(profile -> assertThat(
			new ClassPathResource("logback/logback-" + profile + ".xml").exists())
			.as("logback/logback-%s.xml", profile)
			.isTrue());
	}

	// 서버 시작 테스트는 logback-test.xml의 열만 확인하므로 다른 프로필 파일의 패턴이 그것과 같은지 확인
	@Test
	@DisplayName("모든 프로필의 logback 패턴이 서버 시작 테스트가 확인하는 test 프로필 패턴과 같다")
	void usesTheSamePatternInEveryProfile() throws IOException {
		String testPattern = pattern("test");

		for (String profile : profiles()) {
			assertThat(pattern(profile)).as("logback/logback-%s.xml", profile).isEqualTo(testPattern);
		}
	}

	@Test
	@DisplayName("운영 compose가 켜는 프로필의 logback 파일이 있다")
	void providesLogbackConfigurationForTheDeployedProfile() throws IOException {
		Matcher profile = Pattern.compile("(?m)^\\s+- SPRING_PROFILES_ACTIVE=([\\w-]+)$")
			.matcher(Files.readString(Path.of("docker-compose.oci.yml")));
		assertThat(profile.find()).as("docker-compose.oci.yml sets one active profile").isTrue();

		assertThat(new ClassPathResource("logback/logback-" + profile.group(1) + ".xml").exists()).isTrue();
	}

	private static List<String> profiles() throws IOException {
		return Arrays.stream(new PathMatchingResourcePatternResolver().getResources("classpath*:application-*.yaml"))
			.map(Resource::getFilename)
			.map(name -> name.substring("application-".length(), name.length() - ".yaml".length()))
			.toList();
	}

	private static String pattern(String profile) throws IOException {
		Matcher pattern = Pattern.compile("<pattern>(.+)</pattern>")
			.matcher(new ClassPathResource("logback/logback-" + profile + ".xml").getContentAsString(UTF_8));
		assertThat(pattern.find()).as("logback/logback-%s.xml has a pattern", profile).isTrue();
		return pattern.group(1);
	}
}
