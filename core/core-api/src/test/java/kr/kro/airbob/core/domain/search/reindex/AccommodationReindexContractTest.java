package kr.kro.airbob.core.domain.search.reindex;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.WriteTypeHint;
import org.springframework.kafka.annotation.KafkaListener;

import kr.kro.airbob.core.domain.search.AccommodationDocument;
import kr.kro.airbob.core.domain.search.messaging.kafka.AccommodationSearchRefreshListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class AccommodationReindexContractTest {

	private static final Path INDEX_DEFINITION = Path.of(
		"core/core-api/src/main/resources/elasticsearch/accommodations-index.json");
	private static final Path LOGSTASH_PIPELINE = Path.of("docker/logstash/pipeline/airbob.conf");

	private final ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults().build();

	@Test
	@DisplayName("애플리케이션은 물리 인덱스를 자동 생성하지 않고 alias만 사용한다")
	void applicationUsesManagedAlias() throws Exception {
		Document document = AccommodationDocument.class.getAnnotation(Document.class);
		KafkaListener listener = AccommodationSearchRefreshListener.class
			.getMethod("handle", String.class, org.springframework.kafka.support.Acknowledgment.class)
			.getAnnotation(KafkaListener.class);

		assertThat(document.indexName()).isEqualTo("accommodations");
		assertThat(document.createIndex()).isFalse();
		assertThat(document.writeTypeHint()).isEqualTo(WriteTypeHint.FALSE);
		assertThat(listener.autoStartup())
			.isEqualTo("#{@accommodationIndexAliasReadiness.shouldAutoStart()}");
		assertThat(Files.exists(Path.of(
			"docker/logstash/config/elasticsearch/accommodations-index.json"))).isFalse();
		assertThat(Files.readString(Path.of("docker-compose.yml")))
			.contains("action.auto_create_index=false");
		assertThat(Files.readString(Path.of("docker-compose.oci.yml")))
			.contains("action.auto_create_index=false");
	}

	@Test
	@DisplayName("버전 인덱스 정의는 검색 문서의 엄격한 필드와 분석기를 제공한다")
	void versionIndexDefinitionMatchesSearchContract() throws Exception {
		JsonNode root = objectMapper.readTree(Files.readString(INDEX_DEFINITION));
		JsonNode properties = root.path("mappings").path("properties");
		Set<String> mappedFields = new TreeSet<>();
		mappedFields.addAll(properties.propertyNames());
		Set<String> documentFields = Arrays.stream(AccommodationDocument.class.getRecordComponents())
			.map(component -> component.getName())
			.collect(Collectors.toSet());

		assertThat(root.path("mappings").path("dynamic").asString()).isEqualTo("strict");
		assertThat(mappedFields).containsExactlyInAnyOrderElementsOf(documentFields);
		assertThat(root.path("settings").path("analysis").path("normalizer")
			.path("lowercase_normalizer").path("filter").get(0).asString()).isEqualTo("lowercase");
		assertThat(properties.path("id").path("type").asString()).isEqualTo("keyword");
		assertThat(properties.path("name").path("analyzer").asString()).isEqualTo("nori");
		assertThat(properties.path("city").path("fields").path("keyword").path("type").asString())
			.isEqualTo("keyword");
		assertThat(properties.path("location").path("type").asString()).isEqualTo("geo_point");
		assertThat(properties.path("reservationRanges").path("type").asString())
			.isEqualTo("date_range");
		assertThat(properties.path("thumbnailUrl").path("type").asString()).isEqualTo("keyword");
		assertThat(properties.path("averageRating").path("type").asString()).isEqualTo("double");
		assertThat(properties.path("checkInTime").path("type").asString()).isEqualTo("date");
		assertThat(properties.path("checkInTime").path("format").asString()).isEqualTo("hour_minute_second");
	}

	@Test
	@DisplayName("Logstash는 체크인 시각을 색인 형식(HH:mm:ss)으로 읽어 checkInTime에 담는다")
	void writesCheckInTimeFromLogstashInTheIndexFormat() throws Exception {
		String pipeline = Files.readString(LOGSTASH_PIPELINE);

		assertThat(pipeline).contains("TIME_FORMAT(a.check_in_time, '%H:%i:%s') AS check_in_time")
			.contains("\"check_in_time\" => \"checkInTime\"");
	}

	@Test
	@DisplayName("Logstash는 live alias가 아니라 명시적인 버전 인덱스에, 앱의 이벤트 색인과 같은 검색 번호(external_gte)로 쓴다")
	void logstashRequiresVersionIndexTarget() throws Exception {
		String pipeline = Files.readString(LOGSTASH_PIPELINE);

		assertThat(pipeline).contains("index => \"${LOGSTASH_TARGET_INDEX}\"");
		assertThat(pipeline).doesNotContain("index => \"accommodations\"");
		assertThat(pipeline)
			.contains("COALESCE(sv.version, 0) AS search_version")
			.contains("\"search_version\" => \"[@metadata][search_version]\"")
			.contains("version => \"%{[@metadata][search_version]}\"")
			.contains("version_type => \"external_gte\"");
	}

	@Test
	@DisplayName("Logstash는 게시 중단·삭제 숙소를 앱의 숨김 문서처럼 id·status만 남겨 쓴다")
	void writesHiddenDocumentsLikeTheApplication() throws Exception {
		String pipeline = Files.readString(LOGSTASH_PIPELINE);

		assertThat(pipeline)
			.doesNotContain("WHERE a.status = 'PUBLISHED'")
			.contains("if [status] != \"PUBLISHED\"")
			.contains("event.remove(key) unless [\"id\", \"status\"].include?(key)");
	}

	@Test
	@DisplayName("로컬과 OCI 배포 구성은 같은 Logstash 이미지로 재색인한다")
	void composeFilesUseTheSameLogstashImage() throws Exception {
		assertThat(logstashImage("docker-compose.oci.yml")).isEqualTo(logstashImage("docker-compose.yml"));
	}

	/**
	 * 배포 구성 파일의 logstash 서비스 이미지
	 * 파이프라인 테스트도 이 값으로 Logstash를 실행
	 */
	static String logstashImage(String composeFile) throws IOException {
		Matcher image = Pattern.compile("(?m)^  logstash:\\n    image: (\\S+)$")
			.matcher(Files.readString(Path.of(composeFile)));
		assertThat(image.find()).as("logstash image in %s", composeFile).isTrue();
		return image.group(1);
	}
}
