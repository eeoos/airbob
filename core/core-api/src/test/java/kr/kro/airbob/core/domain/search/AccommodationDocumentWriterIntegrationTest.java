package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchAutoConfiguration;
import org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.elasticsearch.repository.config.EnableElasticsearchRepositories;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import kr.kro.airbob.core.api.config.ElasticsearchConfiguration;
import kr.kro.airbob.core.domain.search.infrastructure.elasticsearch.ElasticsearchAccommodationIndexAliasBootstrap;
import kr.kro.airbob.core.domain.search.repository.AccommodationSearchRepository;

@Testcontainers
@Tag("context")
class AccommodationDocumentWriterIntegrationTest {

	// 배포와 같은 Dockerfile 이미지에 앱의 ES 연결 설정과 Spring Data 저장소로 쓰는 경로 검증
	// 계약 테스트(AccommodationSearchContractIntegrationTest)는 ES Java 클라이언트로 직접 색인해 이 경로를 거치지 않음
	@Container
	private static final GenericContainer<?> ES = new GenericContainer<>(new ImageFromDockerfile()
		.withFileFromPath("Dockerfile", Path.of("docker/elasticsearch/Dockerfile")))
		.withEnv("discovery.type", "single-node")
		.withEnv("xpack.security.enabled", "false")
		.withEnv("xpack.ml.enabled", "false")
		.withEnv("action.auto_create_index", "false")
		.withEnv("ES_JAVA_OPTS", "-Xms256m -Xmx256m")
		.withExposedPorts(9200)
		.waitingFor(Wait.forHttp("/").forPort(9200).forStatusCode(200))
		.withStartupTimeout(Duration.ofMinutes(2));

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withInitializer(new ConfigDataApplicationContextInitializer())
		.withConfiguration(
			AutoConfigurations.of(Jackson2AutoConfiguration.class, DataElasticsearchAutoConfiguration.class))
		.withUserConfiguration(ElasticsearchConfiguration.class, SearchRepositoryConfiguration.class)
		.withBean(AccommodationDocumentWriter.class)
		.withPropertyValues("spring.elasticsearch.uris=http://" + ES.getHost() + ":" + ES.getMappedPort(9200));

	@Test
	@DisplayName("Spring Data 저장소로 저장한 숙소 문서를 운영 매핑의 별칭에서 그대로 읽는다")
	void savesDocumentThroughRepositoryUnderStrictMapping() {
		contextRunner.run(context -> {
			var client = context.getBean(ElasticsearchClient.class);
			new ElasticsearchAccommodationIndexAliasBootstrap(client).ensureReady();
			var document = document(UUID.randomUUID());

			context.getBean(AccommodationDocumentWriter.class).save(document);

			var stored = client.get(get -> get.index("accommodations").id(document.id()),
				AccommodationDocument.class);
			assertThat(stored.found()).isTrue();
			assertThat(stored.source()).isEqualTo(document);
		});
	}

	@Test
	@DisplayName("Spring Data 저장소로 삭제한 숙소 문서는 별칭에서 사라진다")
	void deletesDocumentThroughRepository() {
		contextRunner.run(context -> {
			var client = context.getBean(ElasticsearchClient.class);
			new ElasticsearchAccommodationIndexAliasBootstrap(client).ensureReady();
			var accommodationUid = UUID.randomUUID();
			var writer = context.getBean(AccommodationDocumentWriter.class);
			writer.save(document(accommodationUid));

			writer.delete(accommodationUid);

			var stored = client.get(get -> get.index("accommodations").id(accommodationUid.toString()),
				AccommodationDocument.class);
			assertThat(stored.found()).isFalse();
		});
	}

	private AccommodationDocument document(UUID accommodationUid) {
		return AccommodationDocument.builder().id(accommodationUid.toString()).accommodationId(1L)
			.name("서울 한옥 스테이").description("북촌 골목의 조용한 한옥").basePrice(120_000L).currency("KRW")
			.type("HOUSE").status("PUBLISHED").timeZoneId("Asia/Seoul")
			.createdAt(Instant.parse("2026-12-01T03:00:00Z"))
			.location(AccommodationDocument.Location.builder().lat(37.58).lon(126.98).build())
			.country("대한민국").state("서울특별시").city("서울").district("종로구").street("계동길")
			.addressDetail("1층").postalCode("03055").maxGuests(4).maxInfants(1).maxPets(0)
			.amenityTypes(List.of("PARKING", "WIFI")).thumbnailUrl("https://cdn.example.com/a.jpg")
			.reservationRanges(List.of(AccommodationDocument.DateRange.builder().gte(LocalDate.parse("2027-01-11"))
				.lt(LocalDate.parse("2027-01-13")).build()))
			.averageRating(4.5).reviewCount(12).build();
	}

	// 운영은 실행 클래스 패키지를 스캔하는 Boot 저장소 자동 설정이 저장소를 등록
	// 여기서는 저장소 패키지를 직접 지정
	@Configuration(proxyBeanMethods = false)
	@EnableElasticsearchRepositories(basePackageClasses = AccommodationSearchRepository.class)
	static class SearchRepositoryConfiguration {}
}
