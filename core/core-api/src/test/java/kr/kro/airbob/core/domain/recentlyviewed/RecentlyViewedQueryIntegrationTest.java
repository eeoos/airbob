package kr.kro.airbob.core.domain.recentlyviewed;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.LongStream;

import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.v1.recentlyviewed.response.RecentlyViewedResponse.RecentlyViewedAccommodationInfo;
import kr.kro.airbob.core.api.controller.v1.recentlyviewed.response.RecentlyViewedResponse.RecentlyViewedAccommodationInfos;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.wishlist.WishlistReader;

@DataJpaTest(showSql = false, properties = {
	"spring.jpa.properties.hibernate.generate_statistics=true",
	"spring.jpa.properties.hibernate.default_batch_fetch_size=0"
})
@Testcontainers
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration({RedisAutoConfiguration.class, JacksonAutoConfiguration.class})
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	RecentlyViewedService.class,
	RecentlyViewedReader.class, RecentlyViewedWriter.class, WishlistReader.class, AccommodationReader.class,
	RecentlyViewedQueryIntegrationTest.ReadTestConfiguration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("최근 본 숙소 조회 계약 MySQL·Redis 통합 테스트")
class RecentlyViewedQueryIntegrationTest {

	private static final long MEMBER_ID = 7L;
	private static final String KEY = "recently_viewed:7";
	private static final String OTHER_KEY = "recently_viewed:8";

	@Container
	private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.11")
		.withDatabaseName("airbobdb_recently_viewed_query");
	@Container
	private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine")
		.withExposedPorts(6379)
		.waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1));

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
		registry.add("spring.datasource.username", MYSQL::getUsername);
		registry.add("spring.datasource.password", MYSQL::getPassword);
		registry.add("spring.flyway.url", MYSQL::getJdbcUrl);
		registry.add("spring.flyway.user", MYSQL::getUsername);
		registry.add("spring.flyway.password", MYSQL::getPassword);
		registry.add("spring.data.redis.host", REDIS::getHost);
		registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
	}

	@Autowired
	private RecentlyViewedService service;
	@Autowired
	private StringRedisTemplate redis;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private ObjectMapper objectMapper;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private EntityManagerFactory entityManagerFactory;
	@Autowired
	private SqlCapture sqlCapture;

	@BeforeEach
	void setUp() {
		redis.delete(List.of(KEY, OTHER_KEY));
		jdbc.update("""
			INSERT INTO member (id, nickname, status, updated_at)
			VALUES (7, 'owner', 'ACTIVE', NOW(6)), (8, 'other', 'ACTIVE', NOW(6))
			""");
		jdbc.update("""
			INSERT INTO address (id, country, city, district, updated_at)
			VALUES (21, '대한민국', '서울', '마포구', NOW(6))
			""");
	}

	@Test
	@DisplayName("두 SELECT로 최근 순서·동점 순서·찜 소유권·빈 요약을 보존하고 비공개 기록만 정리한다")
	void returnsFrontendContractInTwoSelectsAndCleansUnavailableHistory() throws Exception {
		insertMixedHistory();
		Statistics statistics = prepareMeasurement();

		RecentlyViewedAccommodationInfos result = RecentlyViewedAccommodationInfos
			.from(service.getRecentlyViewed(MEMBER_ID));

		assertContract(result);
		assertCardRead(statistics);
		assertHistoryCleaned();
	}

	@Test
	@DisplayName("다음 조회에 최신 숙소·주소·후기·공개 상태를 반영하고 회원별 찜과 기록을 구분한다")
	void readsCurrentCardDataAndMemberSpecificMembership() {
		insertMixedHistory();
		RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID));
		jdbc.update("UPDATE accommodation SET name = '춘천 호수집', thumbnail_url = NULL WHERE id = 31");
		jdbc.update("""
			UPDATE address SET country = '대한민국', state = '강원특별자치도', city = '춘천', district = '남산면'
			WHERE id = 21
			""");
		jdbc.update("""
			UPDATE accommodation_review_summary SET total_review_count = 2, rating_sum = 9, average_rating = 4.50
			WHERE accommodation_id = 31
			""");
		jdbc.update("UPDATE accommodation SET status = 'UNPUBLISHED' WHERE id = 32");
		jdbc.update("DELETE FROM wishlist_accommodation WHERE wishlist_id IN (51, 52)");
		jdbc.update("""
			INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, updated_at)
			VALUES (64, 53, 31, NOW(6))
			""");
		addHistory(OTHER_KEY, 31, "2026-09-08T00:00:00Z");
		Statistics statistics = prepareMeasurement();

		RecentlyViewedAccommodationInfos result = RecentlyViewedAccommodationInfos
			.from(service.getRecentlyViewed(MEMBER_ID));

		assertThat(result.totalCount()).isEqualTo(2);
		assertThat(result.accommodations()).extracting(RecentlyViewedAccommodationInfo::accommodationId)
			.containsExactly(33L, 31L);
		var card = result.accommodations().getLast();
		assertThat(card.accommodationName()).isEqualTo("춘천 호수집");
		assertThat(card.thumbnailUrl()).isNull();
		assertThat(card.addressSummary().country()).isEqualTo("대한민국");
		assertThat(card.addressSummary().state()).isEqualTo("강원특별자치도");
		assertThat(card.addressSummary().city()).isEqualTo("춘천");
		assertThat(card.addressSummary().district()).isEqualTo("남산면");
		assertThat(card.reviewSummary().totalCount()).isEqualTo(2);
		assertThat(card.reviewSummary().averageRating()).isEqualByComparingTo("4.50");
		assertThat(card.viewedAt()).isEqualTo(Instant.parse("2026-09-06T00:00:00Z"));
		assertThat(card.isInWishlist()).isFalse();
		assertCardRead(statistics);
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1)).containsExactly("33", "31");
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly("31", "40");

		statistics = prepareMeasurement();
		RecentlyViewedAccommodationInfos otherResult = RecentlyViewedAccommodationInfos
			.from(service.getRecentlyViewed(8L));

		assertThat(otherResult.totalCount()).isEqualTo(1);
		assertThat(otherResult.accommodations().getFirst()).isEqualTo(
			new RecentlyViewedAccommodationInfo(
				Instant.parse("2026-09-08T00:00:00Z"), card.accommodationId(), card.accommodationName(),
				card.thumbnailUrl(), card.addressSummary(), card.reviewSummary(), true));
		assertCardRead(statistics);
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly("31");
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1)).containsExactly("33", "31");
	}

	@ParameterizedTest(name = "최근 본 숙소 {0}개: SELECT 2회 유지")
	@ValueSource(ints = {1, 20, 50, 100})
	void cardinalityDoesNotIncreaseQueriesOrChangeOrder(int size) {
		List<Long> ids = LongStream.range(1_000, 1_000 + size).boxed().toList();
		jdbc.update("""
			INSERT INTO wishlist (id, name, member_id, status, updated_at)
			VALUES (51, '여행', 7, 'ACTIVE', NOW(6))
			""");
		for (long id : ids) {
			jdbc.update("""
				INSERT INTO address (id, country, city, district, updated_at)
				VALUES (?, '대한민국', '서울', '마포구', NOW(6))
				""", id + 1_000);
			insertAccommodation(id, "PUBLISHED", id + 1_000);
			jdbc.update("""
				INSERT INTO accommodation_review_summary
					(accommodation_id, total_review_count, rating_sum, average_rating, updated_at)
				VALUES (?, 2, 9, 4.50, NOW(6))
				""", id);
			if (id % 2 == 0) {
				jdbc.update("""
					INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, updated_at)
					VALUES (?, 51, ?, NOW(6))
					""", id + 2_000, id);
			}
		}
		addHistory(OTHER_KEY, 999, "2026-09-06T00:00:00Z");
		for (int index = 0; index < ids.size(); index++) {
			redis.opsForZSet().add(KEY, ids.get(index).toString(), 2_000D - index);
		}
		var history = redis.opsForZSet().reverseRangeWithScores(KEY, 0, -1);
		Statistics statistics = prepareMeasurement();
		RecentlyViewedAccommodationInfos after = RecentlyViewedAccommodationInfos
			.from(service.getRecentlyViewed(MEMBER_ID));

		assertCardRead(statistics);
		assertThat(after.accommodations()).extracting(RecentlyViewedAccommodationInfo::accommodationId)
			.containsExactlyElementsOf(ids);
		assertThat(after.totalCount()).isEqualTo(size);
		assertThat(after.accommodations()).allSatisfy(card -> {
			assertThat(card.isInWishlist()).isEqualTo(card.accommodationId() % 2 == 0);
			assertThat(card.reviewSummary().totalCount()).isEqualTo(2);
			assertThat(card.reviewSummary().averageRating()).isEqualByComparingTo("4.50");
		});
		assertThat(redis.opsForZSet().reverseRangeWithScores(KEY, 0, -1)).isEqualTo(history);
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly("999");
	}

	@Test
	@DisplayName("기록이 없으면 DB 조회를 하지 않는다")
	void emptyHistoryDoesNotReadDatabase() {
		Statistics statistics = prepareMeasurement();

		assertEmpty(RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID)));

		assertThat(statistics.getPrepareStatementCount()).isZero();
		assertThat(statistics.getEntityLoadCount()).isZero();
	}

	@Test
	@DisplayName("유효한 숙소가 없으면 한 SELECT 후 기록을 정리하고 찜 조회를 생략한다")
	void unavailableHistorySkipsDependentReads() {
		insertAccommodation(40, "UNPUBLISHED", 21L);
		addHistory(KEY, 40, "2026-09-07T00:00:00Z");
		addHistory(KEY, 999, "2026-09-06T00:00:00Z");
		Statistics statistics = prepareMeasurement();

		assertEmpty(RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID)));

		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(statistics.getEntityLoadCount()).isZero();
		assertThat(redis.hasKey(KEY)).isFalse();
		statistics.clear();
		assertEmpty(RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID)));
		assertThat(statistics.getPrepareStatementCount()).isZero();
	}

	@Test
	@DisplayName("삭제된 위시리스트의 과거 연결이 남아 있어도 찜 상태로 표시하지 않는다")
	void ignoresResidualMembershipsOfDeletedWishlists() {
		insertMixedHistory();
		jdbc.update("UPDATE wishlist SET status = 'DELETED' WHERE id IN (51, 52)");
		Statistics statistics = prepareMeasurement();

		var result = RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID));

		assertThat(result.accommodations()).allSatisfy(card -> assertThat(card.isInWishlist()).isFalse());
		assertCardRead(statistics);
	}

	private void insertMixedHistory() {
		insertAccommodation(31, "PUBLISHED", 21L);
		insertAccommodation(32, "PUBLISHED", 21L);
		insertAccommodation(33, "PUBLISHED", null);
		insertAccommodation(40, "DRAFT", 21L);
		insertAccommodation(41, "UNPUBLISHED", 21L);
		insertAccommodation(42, "DELETED", 21L);
		jdbc.update("""
			INSERT INTO accommodation_review_summary
				(accommodation_id, total_review_count, rating_sum, average_rating, updated_at)
			VALUES (31, 4, 19, 4.75, NOW(6)), (32, 0, 0, 0.00, NOW(6))
			""");
		jdbc.update("""
			INSERT INTO wishlist (id, name, member_id, status, updated_at)
			VALUES (51, '여름 여행', 7, 'ACTIVE', NOW(6)),
				(52, '겨울 여행', 7, 'ACTIVE', NOW(6)), (53, '타인 여행', 8, 'ACTIVE', NOW(6))
			""");
		jdbc.update("""
			INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, updated_at)
			VALUES (61, 51, 31, NOW(6)), (62, 52, 31, NOW(6)), (63, 53, 32, NOW(6))
			""");
		for (long id : List.of(31L, 32L, 40L, 41L, 42L, 999L)) {
			addHistory(KEY, id, "2026-09-06T00:00:00Z");
		}
		addHistory(KEY, 33, "2026-09-07T00:00:00Z");
		addHistory(OTHER_KEY, 40, "2026-09-07T00:00:00Z");
	}

	private void insertAccommodation(long id, String status, Long addressId) {
		jdbc.update("""
			INSERT INTO accommodation
				(id, name, member_id, address_id, thumbnail_url, status, accommodation_uid,
				check_in_time, check_out_time, time_zone_id, updated_at)
			VALUES (?, ?, 7, ?, '/stay.jpg', ?, UUID_TO_BIN(UUID()),
				'15:00:00', '11:00:00', 'Asia/Seoul', NOW(6))
			""", id, "서울 하우스 " + id, addressId, status);
	}

	private void addHistory(String key, long id, String viewedAt) {
		redis.opsForZSet().add(key, String.valueOf(id), Instant.parse(viewedAt).toEpochMilli());
	}

	private Statistics prepareMeasurement() {
		entityManager.flush();
		entityManager.clear();
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();
		sqlCapture.statements.clear();
		return statistics;
	}

	private void assertCardRead(Statistics statistics) {
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
		assertThat(statistics.getEntityLoadCount()).isZero();
		assertThat(sqlCapture.statements.stream()
			.map(sql -> sql.substring("select ".length(), sql.indexOf(" from ")).split(",").length))
			.containsExactly(9, 1);
		assertThat(sqlCapture.statements.getFirst())
			.contains("left join address", "left join accommodation_review_summary")
			.doesNotContain(".description", ".base_price", ".street", ".detail", ".latitude", ".longitude",
				".created_at", ".updated_at", " join member ", " join wishlist", " for update");
	}

	private void assertContract(RecentlyViewedAccommodationInfos result) throws Exception {
		try (var fixture = new ClassPathResource("contracts/recently-viewed-mixed-history.json")
			.getInputStream()) {
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(result)))
				.isEqualTo(objectMapper.readTree(fixture));
		}
	}

	private void assertHistoryCleaned() {
		assertThat(redis.opsForZSet().reverseRangeWithScores(KEY, 0, -1))
			.extracting(ZSetOperations.TypedTuple::getValue).containsExactly("33", "32", "31");
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly("40");
	}

	private void assertEmpty(RecentlyViewedAccommodationInfos result) {
		assertThat(result.accommodations()).isEmpty();
		assertThat(result.totalCount()).isZero();
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class ReadTestConfiguration {
		@Bean
		SqlCapture sqlCapture() {
			return new SqlCapture();
		}

		@Bean
		HibernatePropertiesCustomizer statementInspector(SqlCapture capture) {
			return properties -> properties.put("hibernate.session_factory.statement_inspector", capture);
		}
	}

	static class SqlCapture implements StatementInspector {
		private final List<String> statements = new ArrayList<>();

		@Override
		public String inspect(String sql) {
			statements.add(sql.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT).trim());
			return sql;
		}
	}
}
