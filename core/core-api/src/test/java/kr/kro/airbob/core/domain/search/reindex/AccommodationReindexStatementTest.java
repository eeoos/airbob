package kr.kro.airbob.core.domain.search.reindex;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import tools.jackson.databind.json.JsonMapper;

/**
 * Logstash 재색인 문장(docker/logstash/pipeline/airbob.conf)을 테스트 MySQL에서 그대로 실행
 * Logstash 필터와 출력은 AccommodationReindexPipelineTest에서 실제 Logstash로 확인
 */
@ContainerDataJpaTest
@ActiveProfiles("test")
@Import(QueryDslConfiguration.class)
@DisplayName("숙소 재색인 문장(MySQL)")
class AccommodationReindexStatementTest {

	private static final Path LOGSTASH_PIPELINE = Path.of("docker/logstash/pipeline/airbob.conf");
	private static final long HOST = 990_001L;

	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void setUp() {
		jdbc.update("INSERT INTO member (id, nickname, status, created_at, updated_at, email, password, role) "
			+ "VALUES (?, '호스트', 'ACTIVE', NOW(6), NOW(6), CONCAT(UUID(), '@test.invalid'), "
			+ "'synthetic-password-hash', 'MEMBER')", HOST);
	}

	@Test
	@DisplayName("게시 상태와 관계없이 모든 숙소를 검색 번호와 함께 읽고, 번호 행이 없는 숙소의 번호는 0이다")
	void readsEveryAccommodationWithItsSearchVersion() throws Exception {
		insertAccommodation(990_101, "PUBLISHED");
		insertAccommodation(990_102, "UNPUBLISHED");
		insertAccommodation(990_103, "DELETED");
		insertAccommodation(990_104, "DRAFT");
		jdbc.update("INSERT INTO accommodation_search_version (accommodation_uid, version) "
			+ "SELECT accommodation_uid, 5 FROM accommodation WHERE id = 990102");

		Map<Long, Map<String, Object>> rows = readAll(50_000).stream()
			.collect(Collectors.toMap(row -> ((Number)row.get("accommodation_id")).longValue(), row -> row));

		assertThat(rows.keySet()).containsExactlyInAnyOrder(990_101L, 990_102L, 990_103L, 990_104L);
		assertThat(rows.get(990_101L)).containsEntry("status", "PUBLISHED").containsEntry("search_version", 0L);
		assertThat(rows.get(990_102L)).containsEntry("status", "UNPUBLISHED").containsEntry("search_version", 5L);
		assertThat(rows.get(990_103L)).containsEntry("status", "DELETED");
		assertThat(rows.get(990_104L)).containsEntry("status", "DRAFT");
	}

	@Test
	@DisplayName("페이지를 이어 읽으면 모든 숙소가 ID 순으로 한 번씩 나온다")
	void pagesEveryAccommodationOnceInIdOrder() throws Exception {
		for (long id = 990_105; id >= 990_101; id--) {
			insertAccommodation(id, id % 2 == 0 ? "PUBLISHED" : "UNPUBLISHED");
		}

		List<Long> paged = readAll(2).stream()
			.map(row -> ((Number)row.get("accommodation_id")).longValue())
			.toList();

		assertThat(paged).containsExactly(990_101L, 990_102L, 990_103L, 990_104L, 990_105L);
	}

	@Test
	@DisplayName("편의시설 코드 100개(코드마다 50자)를 기본 길이 한도(1,024바이트)인 연결에서도 잘림 없이 읽는다")
	void readsEveryAmenityCodeWithoutTruncation() throws Exception {
		insertAccommodation(990_201, "PUBLISHED");
		List<String> codes = IntStream.range(0, 100).mapToObj(index -> "%050d".formatted(index)).toList();
		codes.forEach(code -> jdbc.update("INSERT INTO accommodation_amenity (accommodation_id, amenity_code, count, "
			+ "updated_at) VALUES (990201, ?, 1, NOW(6))", code));
		jdbc.execute("SET SESSION group_concat_max_len = 1024");

		String amenities = (String)readAll(50_000).getFirst().get("amenity_types_json");

		assertThat(JsonMapper.builder().build().readValue(amenities, String[].class))
			.containsExactlyInAnyOrderElementsOf(codes);
	}

	/** Logstash처럼 빈 페이지가 나올 때까지 OFFSET을 늘려 읽은 행 */
	private List<Map<String, Object>> readAll(int pageSize) throws IOException {
		String pipeline = Files.readString(LOGSTASH_PIPELINE);
		int start = pipeline.indexOf("statement => \"") + "statement => \"".length();
		String statement = pipeline.substring(start, pipeline.indexOf('"', start));
		assertThat(statement).contains("ORDER BY a.id\n      LIMIT :size OFFSET :offset");
		List<Map<String, Object>> rows = new ArrayList<>();
		for (int offset = 0;; offset += pageSize) {
			List<Map<String, Object>> page = jdbc.queryForList(statement
				.replace(":size", String.valueOf(pageSize))
				.replace(":offset", String.valueOf(offset)));
			if (page.isEmpty()) {
				return rows;
			}
			rows.addAll(page);
		}
	}

	/** 주소·인원 정책을 갖춘 숙소 행 삽입 */
	private void insertAccommodation(long id, String status) {
		jdbc.update("INSERT INTO address (id, country, city, latitude, longitude, updated_at, street, postal_code) "
			+ "VALUES (?, '대한민국', '서울', 37.5, 127.0, NOW(6), '양화로', '04000')", id);
		jdbc.update("INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at) "
			+ "VALUES (?, 4, 0, 0, NOW(6))", id);
		jdbc.update("INSERT INTO accommodation (id, member_id, address_id, occupancy_policy_id, name, "
			+ "accommodation_uid, status, base_price, currency, type, check_in_time, check_out_time, time_zone_id, "
			+ "created_at, updated_at, description) VALUES (?, ?, ?, ?, '테스트 숙소', UUID_TO_BIN(UUID()), ?, 100000, "
			+ "'KRW', 'HOUSE', '15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), NOW(6), '설명')", id, HOST, id, id, status);
	}
}
