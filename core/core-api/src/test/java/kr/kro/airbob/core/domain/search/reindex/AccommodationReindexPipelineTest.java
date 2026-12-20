package kr.kro.airbob.core.domain.search.reindex;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.utility.MountableFile;

import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import kr.kro.airbob.testsupport.SharedContainers;
import kr.kro.airbob.testsupport.SharedElasticsearch;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 저장소의 Logstash 파이프라인(문장·필터·출력)을 실제 Logstash로 돌려 새 버전 인덱스에 쓴 문서 확인
 * Logstash가 연결을 직접 열어 읽으므로 데이터는 테스트 트랜잭션 없이 커밋(다음 클래스 시작 전 정리)
 * 컨테이너가 공유 MySQL·Elasticsearch에 호스트 포트로 닿음(host.testcontainers.internal)
 */
@ContainerDataJpaTest
@ActiveProfiles("test")
@Import(QueryDslConfiguration.class)
@ExtendWith(SharedElasticsearch.CleanupExtension.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("숙소 재색인 파이프라인(Logstash·MySQL·Elasticsearch)")
class AccommodationReindexPipelineTest {

	private static final String TARGET_INDEX = "accommodations-v20261220000000";
	private static final String CONTAINER_HOST = "host.testcontainers.internal";
	private static final long HOST = 990_001L;
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void setUp() {
		jdbc.update("INSERT INTO member (id, nickname, status, created_at, updated_at, email, password, role) "
			+ "VALUES (?, '호스트', 'ACTIVE', NOW(6), NOW(6), CONCAT(UUID(), '@test.invalid'), "
			+ "'synthetic-password-hash', 'MEMBER')", HOST);
	}

	@Test
	@DisplayName("공개 숙소는 편의시설까지 MySQL과 같은 전체 문서, 나머지는 id·status만 남은 숨김 문서로 검색 번호(없으면 0)를 버전으로 쓴다")
	void writesEveryAccommodationAtItsSearchVersion() throws Exception {
		UUID published = insertAccommodation(990_301, "PUBLISHED");
		UUID publishedWithoutVersion = insertAccommodation(990_302, "PUBLISHED");
		UUID unpublished = insertAccommodation(990_303, "UNPUBLISHED");
		UUID deleted = insertAccommodation(990_304, "DELETED");
		UUID draft = insertAccommodation(990_305, "DRAFT");
		insertSearchVersion(published, 3);
		insertSearchVersion(unpublished, 7);
		// 기본 GROUP_CONCAT 한도(1,024바이트)를 넘는 편의시설
		List<String> amenities = IntStream.range(0, 40).mapToObj(index -> "%050d".formatted(index)).toList();
		amenities.forEach(code -> jdbc.update("INSERT INTO accommodation_amenity (accommodation_id, amenity_code, "
			+ "count, updated_at) VALUES (990301, ?, 1, NOW(6))", code));
		createTargetIndex();

		runLogstash();

		JsonNode full = document(published);
		assertThat(full.get("_version").asLong()).isEqualTo(3);
		JsonNode source = full.get("_source");
		assertThat(source.get("id").asString()).isEqualTo(published.toString());
		assertThat(source.get("accommodationId").asLong()).isEqualTo(990_301);
		assertThat(source.get("status").asString()).isEqualTo("PUBLISHED");
		assertThat(source.get("name").asString()).isEqualTo("테스트 숙소");
		assertThat(source.get("checkInTime").asString()).isEqualTo("15:00:00");
		assertThat(source.get("location").get("lat").asDouble()).isEqualTo(37.5);
		assertThat(source.get("location").get("lon").asDouble()).isEqualTo(127.0);
		assertThat(JSON.convertValue(source.get("amenityTypes"), String[].class))
			.containsExactlyInAnyOrderElementsOf(amenities);
		assertThat(source.get("reservationRanges").isEmpty()).isTrue();
		assertThat(document(publishedWithoutVersion).get("_version").asLong()).isZero();
		assertThat(document(publishedWithoutVersion).get("_source").get("status").asString()).isEqualTo("PUBLISHED");

		assertHidden(unpublished, "UNPUBLISHED", 7);
		assertHidden(deleted, "DELETED", 0);
		assertHidden(draft, "DRAFT", 0);
	}

	private void assertHidden(UUID uid, String status, long version) throws IOException, InterruptedException {
		JsonNode hidden = document(uid);
		assertThat(hidden.get("_version").asLong()).isEqualTo(version);
		assertThat(hidden.get("_source")).isEqualTo(JSON.valueToTree(Map.of("id", uid.toString(), "status", status)));
	}

	/**
	 * 로컬 배포 구성의 Logstash 이미지와 저장소의 파이프라인·설정·JDBC 드라이버로 Logstash를 한 번 실행
	 * 끝날 때까지 기다림, 0이 아닌 종료는 실패
	 */
	private void runLogstash() throws IOException {
		int mysqlPort = SharedContainers.MYSQL.getMappedPort(3306);
		int elasticsearchPort = URI.create(SharedElasticsearch.uri()).getPort();
		Testcontainers.exposeHostPorts(mysqlPort, elasticsearchPort);
		try (GenericContainer<?> logstash = new GenericContainer<>(
			AccommodationReindexContractTest.logstashImage("docker-compose.yml"))
			.withCopyFileToContainer(repositoryFile("docker/logstash/pipeline/airbob.conf"),
				"/usr/share/logstash/pipeline/airbob.conf")
			.withCopyFileToContainer(repositoryFile("docker/logstash/config/logstash.yml"),
				"/usr/share/logstash/config/logstash.yml")
			.withCopyFileToContainer(repositoryFile("docker/logstash/config/jdbc/mysql-connector-j-8.0.33.jar"),
				"/usr/share/logstash/config/jdbc/mysql-connector-j-8.0.33.jar")
			.withEnv("LOGSTASH_JDBC_URL",
				"jdbc:mysql://%s:%d/%s?serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true"
					.formatted(CONTAINER_HOST, mysqlPort, SharedContainers.MYSQL.getDatabaseName()))
			.withEnv("LOGSTASH_JDBC_USER", SharedContainers.MYSQL.getUsername())
			.withEnv("LOGSTASH_JDBC_PASSWORD", SharedContainers.MYSQL.getPassword())
			.withEnv("LOGSTASH_ELASTICSEARCH_HOSTS", "http://%s:%d".formatted(CONTAINER_HOST, elasticsearchPort))
			.withEnv("LOGSTASH_TARGET_INDEX", TARGET_INDEX)
			.withEnv("LS_JAVA_OPTS", "-Xms512m -Xmx512m")
			.withCommand("logstash", "-f", "/usr/share/logstash/pipeline/airbob.conf")
			.withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(3)))) {
			logstash.start();
		}
	}

	private static MountableFile repositoryFile(String path) {
		return MountableFile.forHostPath(Path.of(path), 0644);
	}

	private void createTargetIndex() throws IOException, InterruptedException {
		HttpResponse<String> created = HTTP.send(HttpRequest.newBuilder(URI.create(SharedElasticsearch.uri() + "/"
			+ TARGET_INDEX))
			.header("Content-Type", "application/json")
			.PUT(HttpRequest.BodyPublishers.ofFile(Path.of(
				"core/core-api/src/main/resources/elasticsearch/accommodations-index.json")))
			.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
	}

	/** 대상 인덱스의 문서(_version·_source), 없으면 실패 */
	private JsonNode document(UUID uid) throws IOException, InterruptedException {
		HttpResponse<String> found = HTTP.send(HttpRequest.newBuilder(URI.create(SharedElasticsearch.uri() + "/"
			+ TARGET_INDEX + "/_doc/" + uid)).GET().build(), HttpResponse.BodyHandlers.ofString());
		assertThat(found.statusCode()).as(found.body()).isEqualTo(200);
		return JSON.readTree(found.body());
	}

	/** 주소·인원 정책을 갖춘 숙소 행 삽입, 숙소 UID 반환 */
	private UUID insertAccommodation(long id, String status) {
		UUID uid = UUID.randomUUID();
		jdbc.update("INSERT INTO address (id, country, city, latitude, longitude, updated_at, street, postal_code) "
			+ "VALUES (?, '대한민국', '서울', 37.5, 127.0, NOW(6), '양화로', '04000')", id);
		jdbc.update("INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at) "
			+ "VALUES (?, 4, 0, 0, NOW(6))", id);
		jdbc.update("INSERT INTO accommodation (id, member_id, address_id, occupancy_policy_id, name, "
			+ "accommodation_uid, status, base_price, currency, type, check_in_time, check_out_time, time_zone_id, "
			+ "created_at, updated_at, description) VALUES (?, ?, ?, ?, '테스트 숙소', UUID_TO_BIN(?), ?, 100000, "
			+ "'KRW', 'HOUSE', '15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), NOW(6), '설명')", id, HOST, id, id,
			uid.toString(), status);
		return uid;
	}

	private void insertSearchVersion(UUID uid, long version) {
		jdbc.update("INSERT INTO accommodation_search_version (accommodation_uid, version) VALUES (UUID_TO_BIN(?), ?)",
			uid.toString(), version);
	}
}
