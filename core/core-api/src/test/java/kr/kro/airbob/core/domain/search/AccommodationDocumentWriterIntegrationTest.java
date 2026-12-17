package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.GetResponse;
import kr.kro.airbob.core.api.config.ElasticsearchConfiguration;
import kr.kro.airbob.core.domain.search.infrastructure.elasticsearch.ElasticsearchAccommodationIndexAliasBootstrap;
import kr.kro.airbob.testsupport.SharedElasticsearch;

/**
 * 공유 ES(배포와 같은 Dockerfile 이미지)에 앱의 ES 연결 설정으로 문서를 쓰고 지우는 경로 확인
 * 계약 테스트(AccommodationSearchContractIntegrationTest)는 ES Java 클라이언트로 직접 색인해 이 경로를 거치지 않음
 */
@Tag("context")
@ExtendWith(SharedElasticsearch.CleanupExtension.class)
@DisplayName("숙소 검색 문서 작성기(Elasticsearch)")
class AccommodationDocumentWriterIntegrationTest {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withInitializer(new ConfigDataApplicationContextInitializer())
		.withConfiguration(
			AutoConfigurations.of(JacksonAutoConfiguration.class, DataElasticsearchAutoConfiguration.class))
		.withUserConfiguration(ElasticsearchConfiguration.class)
		.withBean(AccommodationDocumentWriter.class)
		.withPropertyValues("spring.elasticsearch.uris=" + SharedElasticsearch.uri());

	@Test
	@DisplayName("검색 번호로 저장한 숙소 문서를 운영 매핑의 별칭에서 그대로 읽고, 문서 버전은 그 번호다")
	void savesDocumentAtSearchVersionUnderStrictMapping() {
		contextRunner.run(context -> {
			var client = context.getBean(ElasticsearchClient.class);
			new ElasticsearchAccommodationIndexAliasBootstrap(client).ensureReady();
			var document = document(UUID.randomUUID(), 120_000L);

			assertThat(context.getBean(AccommodationDocumentWriter.class).save(document, 3)).isTrue();

			var stored = stored(client, document.id());
			assertThat(stored.found()).isTrue();
			assertThat(stored.source()).isEqualTo(document);
			assertThat(stored.version()).isEqualTo(3);
		});
	}

	@Test
	@DisplayName("같은 번호로 다시 저장하면 덮어쓰고, 더 작은 번호의 저장은 false로 건너뛰어 새 문서가 남는다")
	void skipsOlderVersionAndRewritesSameVersion() {
		contextRunner.run(context -> {
			var client = context.getBean(ElasticsearchClient.class);
			new ElasticsearchAccommodationIndexAliasBootstrap(client).ensureReady();
			var accommodationUid = UUID.randomUUID();
			var writer = context.getBean(AccommodationDocumentWriter.class);
			writer.save(document(accommodationUid, 100_000L), 5);

			boolean sameVersion = writer.save(document(accommodationUid, 150_000L), 5);
			boolean olderVersion = writer.save(document(accommodationUid, 90_000L), 4);

			assertThat(sameVersion).isTrue();
			assertThat(olderVersion).isFalse();
			assertThat(stored(client, accommodationUid.toString()).source().basePrice()).isEqualTo(150_000L);
		});
	}

	@Test
	@DisplayName("검색 번호로 지운 문서는 사라지고, 그보다 작은 번호의 저장은 false로 건너뛰어 되살아나지 않는다")
	void deletesAtSearchVersionAndRefusesOlderSave() {
		contextRunner.run(context -> {
			var client = context.getBean(ElasticsearchClient.class);
			new ElasticsearchAccommodationIndexAliasBootstrap(client).ensureReady();
			var accommodationUid = UUID.randomUUID();
			var writer = context.getBean(AccommodationDocumentWriter.class);
			writer.save(document(accommodationUid, 100_000L), 1);

			boolean deleted = writer.delete(accommodationUid, 2);
			boolean resurrected = writer.save(document(accommodationUid, 100_000L), 1);

			assertThat(deleted).isTrue();
			assertThat(resurrected).isFalse();
			assertThat(stored(client, accommodationUid.toString()).found()).isFalse();
		});
	}

	@Test
	@DisplayName("더 작은 번호의 삭제는 false로 건너뛰어 문서가 남고, 없는 문서의 삭제는 true다")
	void skipsOlderDeletionAndAcceptsMissingDocument() {
		contextRunner.run(context -> {
			var client = context.getBean(ElasticsearchClient.class);
			new ElasticsearchAccommodationIndexAliasBootstrap(client).ensureReady();
			var accommodationUid = UUID.randomUUID();
			var writer = context.getBean(AccommodationDocumentWriter.class);
			writer.save(document(accommodationUid, 100_000L), 2);

			boolean olderDeletion = writer.delete(accommodationUid, 1);
			boolean missingDeletion = writer.delete(UUID.randomUUID(), 0);

			assertThat(olderDeletion).isFalse();
			assertThat(missingDeletion).isTrue();
			assertThat(stored(client, accommodationUid.toString()).found()).isTrue();
		});
	}

	private GetResponse<AccommodationDocument> stored(ElasticsearchClient client, String id) throws IOException {
		return client.get(get -> get.index("accommodations").id(id), AccommodationDocument.class);
	}

	private AccommodationDocument document(UUID accommodationUid, long basePrice) {
		return AccommodationDocument.builder().id(accommodationUid.toString()).accommodationId(1L)
			.name("서울 한옥 스테이").description("북촌 골목의 조용한 한옥").basePrice(basePrice).currency("KRW")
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
}
