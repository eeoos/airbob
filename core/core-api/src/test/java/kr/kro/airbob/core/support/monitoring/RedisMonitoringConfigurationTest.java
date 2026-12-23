package kr.kro.airbob.core.support.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.Yaml;

class RedisMonitoringConfigurationTest {

	private static final String EXPORTER_IMAGE = "oliver006/redis_exporter:v1.89.0";

	@Test
	void localComposeSeparatesGeneralAndCacheRedisWithDedicatedExporters() throws IOException {
		Map<String, Object> services = services("docker-compose.yml");

		assertRedisServices(services, true);
	}

	@Test
	void ociComposeConnectsTheApplicationToTheDedicatedCacheRedis() throws IOException {
		Map<String, Object> services = services("docker-compose.oci.yml");
		Map<String, Object> app = map(services.get("app"));

		assertRedisServices(services, false);
		assertThat(list(app.get("environment")))
			.contains("ACCOMMODATION_DETAIL_CACHE_REDIS_HOST=redis-cache");
		assertThat(map(app.get("depends_on"))).doesNotContainKey("redis-cache");
	}

	@Test
	void prometheusScrapesEveryRedisExporterWithDashboardLabels() throws IOException {
		for (String fileName : new String[] {"prometheus.local.yml", "prometheus.oci.yml"}) {
			Map<String, Object> prometheus = yaml(
				Path.of("monitoring", "prometheus", fileName));
			List<Map<String, Object>> jobs = list(prometheus.get("scrape_configs"));

			assertRedisJob(jobs, "redis-general", "redis-exporter-general:9121", "general");
			assertRedisJob(jobs, "redis-cache", "redis-exporter-cache:9121", "cache");
			assertRedisJob(jobs, "redis-coupon", "redis-exporter-coupon:9121", "coupon");
		}
	}

	@Test
	@DisplayName("로컬과 OCI compose는 쿠폰 전용 Redis를 응답 전에 디스크에 쓰고 키를 버리지 않는 설정으로 띄운다")
	void composeRunsTheCouponRedisWithDurableSettings() throws IOException {
		for (String fileName : new String[] {"docker-compose.yml", "docker-compose.oci.yml"}) {
			Map<String, Object> compose = yaml(Path.of(fileName));
			Map<String, Object> services = map(compose.get("services"));
			Map<String, Object> coupon = map(services.get("redis-coupon"));
			Map<String, Object> exporter = map(services.get("redis-exporter-coupon"));

			assertThat(coupon).as(fileName).isNotNull();
			assertThat(coupon.get("image")).isEqualTo("redis:7.2-alpine");
			assertThat(coupon.get("command").toString())
				.contains("--appendonly yes", "--appendfsync always", "--save \"\"", "--maxmemory 256mb",
					"--maxmemory-policy noeviction");
			// -e가 없으면 디스크의 기록을 읽느라 오류로 답하는 동안에도 정상으로 판정
			assertThat(list(map(coupon.get("healthcheck")).get("test"))).containsExactly("CMD", "redis-cli", "-e",
				"ping");
			assertThat(list(coupon.get("volumes"))).containsExactly("redis-coupon-data:/data");
			assertThat(map(compose.get("volumes"))).containsKey("redis-coupon-data");
			assertExporter(exporter, "redis://redis-coupon:6379");
			assertThat(exporter).doesNotContainKey("depends_on");
			assertThat(map(map(map(services.get("prometheus")).get("depends_on")).get("redis-exporter-coupon")))
				.containsEntry("condition", "service_started");
		}
	}

	@Test
	@DisplayName("로컬의 쿠폰 전용 Redis는 다른 Redis와 겹치지 않는 포트로 이 컴퓨터에만 열고, OCI와 같은 컨테이너 한도를 둔다")
	void localComposePublishesTheCouponRedisOnItsOwnPort() throws IOException {
		Map<String, Object> coupon = map(services("docker-compose.yml").get("redis-coupon"));

		assertThat(list(coupon.get("ports"))).containsExactly("127.0.0.1:6381:6379");
		assertThat(coupon).containsEntry("mem_limit", "512m");
	}

	@Test
	@DisplayName("OCI 앱은 쿠폰 전용 Redis를 쓰되 그 Redis가 없어도 뜨고, 컨테이너 한도는 AOF 재작성의 복사분까지 담는다")
	void ociComposeConnectsTheApplicationToTheCouponRedis() throws IOException {
		Map<String, Object> services = services("docker-compose.oci.yml");
		Map<String, Object> app = map(services.get("app"));
		Map<String, Object> resources = map(map(map(services.get("redis-coupon")).get("deploy")).get("resources"));

		assertThat(list(app.get("environment"))).contains("COUPON_REDIS_HOST=redis-coupon");
		assertThat(map(app.get("depends_on"))).doesNotContainKey("redis-coupon");
		assertThat(map(resources.get("limits"))).containsEntry("memory", "512M");
	}

	private void assertRedisServices(Map<String, Object> services, boolean local) {
		Map<String, Object> general = map(services.get("redis"));
		Map<String, Object> cache = map(services.get("redis-cache"));
		Map<String, Object> generalExporter = map(services.get("redis-exporter-general"));
		Map<String, Object> cacheExporter = map(services.get("redis-exporter-cache"));

		assertThat(general.get("command").toString())
			.contains("--appendonly yes", "--maxmemory-policy noeviction");
		assertThat(cache.get("command").toString())
			.contains("--appendonly no", "--maxmemory-policy allkeys-lru");
		if (local) {
			assertThat(list(cache.get("ports"))).contains("127.0.0.1:6380:6379");
		}
		assertExporter(generalExporter, "redis://redis:6379");
		assertExporter(cacheExporter, "redis://redis-cache:6379");
		assertThat(generalExporter).doesNotContainKey("depends_on");
		assertThat(cacheExporter).doesNotContainKey("depends_on");
		assertThat(map(map(services.get("prometheus")).get("depends_on")))
			.extractingByKeys("redis-exporter-general", "redis-exporter-cache")
			.allSatisfy(dependency -> assertThat(map(dependency))
				.containsEntry("condition", "service_started"));
	}

	private void assertExporter(Map<String, Object> exporter, String redisAddress) {
		assertThat(exporter.get("image")).isEqualTo(EXPORTER_IMAGE);
		assertThat(map(exporter.get("environment")))
			.containsEntry("REDIS_ADDR", redisAddress);
	}

	private void assertRedisJob(
		List<Map<String, Object>> jobs,
		String jobName,
		String target,
		String namespace) {
		Map<String, Object> job = jobs.stream()
			.filter(candidate -> jobName.equals(candidate.get("job_name")))
			.findFirst()
			.orElseThrow();
		Map<String, Object> staticConfig = map(list(job.get("static_configs")).getFirst());
		Map<String, Object> labels = map(staticConfig.get("labels"));

		assertThat(list(staticConfig.get("targets"))).containsExactly(target);
		assertThat(labels)
			.containsEntry("namespace", namespace)
			.containsEntry("instance", jobName);
	}

	private Map<String, Object> services(String fileName) throws IOException {
		return map(yaml(Path.of(fileName)).get("services"));
	}

	private Map<String, Object> yaml(Path path) throws IOException {
		try (var reader = java.nio.file.Files.newBufferedReader(path)) {
			return new Yaml().load(reader);
		}
	}

	@SuppressWarnings("unchecked")
	private <T> List<T> list(Object value) {
		return (List<T>)value;
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> map(Object value) {
		return (Map<String, Object>)value;
	}

	@Test
	void applicationProfilesPointTheCacheClientAtTheDedicatedRedis() throws IOException {
		assertProfileEndpoint("application-oci.yaml", "accommodation.detail-cache.redis",
			"${ACCOMMODATION_DETAIL_CACHE_REDIS_HOST:${REDIS_HOST}}",
			"${ACCOMMODATION_DETAIL_CACHE_REDIS_PORT:6379}");
	}

	@Test
	@DisplayName("OCI 프로필은 쿠폰 전용 Redis 주소가 없을 때 다른 Redis로 대신하지 않는다")
	void ociProfileRequiresTheCouponRedisHost() throws IOException {
		assertProfileEndpoint("application-oci.yaml", "coupon.redis",
			"${COUPON_REDIS_HOST}", "${COUPON_REDIS_PORT:6379}");
	}

	private void assertProfileEndpoint(String resourceName, String prefix, Object host, Object port)
		throws IOException {
		List<PropertySource<?>> sources = new YamlPropertySourceLoader().load(
			resourceName,
			new ClassPathResource(resourceName));

		assertThat(sources)
			.extracting(source -> source.getProperty(prefix + ".host"))
			.contains(host);
		assertThat(sources)
			.extracting(source -> source.getProperty(prefix + ".port"))
			.contains(port);
	}
}
