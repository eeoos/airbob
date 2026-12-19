package kr.kro.airbob.core.domain.recentlyviewed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.LongStream;

import javax.sql.DataSource;

import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.v1.recentlyviewed.response.RecentlyViewedResponseDto.RecentlyViewedAccommodationInfo;
import kr.kro.airbob.core.api.controller.v1.recentlyviewed.response.RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.wishlist.WishlistReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import tools.jackson.databind.ObjectMapper;

@ContainerDataJpaTest(showSql = false, properties = {
	"spring.jpa.properties.hibernate.generate_statistics=true",
	"spring.jpa.properties.hibernate.default_batch_fetch_size=0"
})
@ActiveProfiles("test")
@ImportAutoConfiguration({DataRedisAutoConfiguration.class, JacksonAutoConfiguration.class})
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	RecentlyViewedService.class,
	RecentlyViewedReader.class, RecentlyViewedWriter.class, WishlistReader.class, AccommodationReader.class,
	RecentlyViewedQueryIntegrationTest.ReadTestConfiguration.class})
@DisplayName("최근 본 숙소 기록·조회 MySQL·Redis 통합 테스트")
class RecentlyViewedQueryIntegrationTest {

	private static final long MEMBER_ID = 7L;
	private static final String KEY = "recently_viewed_v2:7";
	private static final String OTHER_KEY = "recently_viewed_v2:8";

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
	@Autowired
	private DataSource dataSource;
	@MockitoSpyBean
	private RecentlyViewedReader recentlyViewedReader;
	@MockitoSpyBean
	private RecentlyViewedWriter recentlyViewedWriter;
	@MockitoSpyBean
	private AccommodationReader accommodationReader;
	@MockitoSpyBean
	private WishlistReader wishlistReader;

	@BeforeEach
	void setUp() {
		redis.delete(List.of(KEY, OTHER_KEY));
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, updated_at, email, password, role, created_at)
				VALUES (7, 'owner', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6)), (8, 'other', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6))
				""");
		jdbc.update("""
			INSERT INTO address (id, country, city, district, updated_at, street, postal_code, latitude, longitude)
			VALUES (21, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978)
			""");
	}

	@Test
	@DisplayName("두 SELECT로 최근 순서·동점 순서·찜 소유권·빈 요약을 보존하고, 삭제·없는 숙소 기록만 지우며 초안·게시 중단 기록은 숨긴다")
	void returnsFrontendContractInTwoSelectsAndForgetsOnlyDeletedOrMissingHistory() throws Exception {
		insertMixedHistory();
		Statistics statistics = prepareMeasurement();

		RecentlyViewedAccommodationInfos result = RecentlyViewedAccommodationInfos
			.from(service.getRecentlyViewed(MEMBER_ID));

		assertContract(result);
		assertCardRead(statistics);
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1))
			.containsExactly(member(33), member(41), member(40), member(32), member(31));
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly(member(40));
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
			INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, created_at, updated_at)
			VALUES (64, 53, 31, NOW(6), NOW(6))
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
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1))
			.containsExactly(member(33), member(41), member(40), member(32), member(31));
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly(member(31), member(40));

		statistics = prepareMeasurement();
		RecentlyViewedAccommodationInfos otherResult = RecentlyViewedAccommodationInfos
			.from(service.getRecentlyViewed(8L));

		assertThat(otherResult.totalCount()).isEqualTo(1);
		assertThat(otherResult.accommodations().getFirst()).isEqualTo(
			new RecentlyViewedAccommodationInfo(
				Instant.parse("2026-09-08T00:00:00Z"), card.accommodationId(), card.accommodationName(),
				card.thumbnailUrl(), card.addressSummary(), card.reviewSummary(), true));
		assertCardRead(statistics);
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly(member(31), member(40));
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1))
			.containsExactly(member(33), member(41), member(40), member(32), member(31));
	}

	@ParameterizedTest(name = "최근 본 숙소 {0}개: SELECT 2회 유지")
	@ValueSource(ints = {1, 20, 50, 100})
	void cardinalityDoesNotIncreaseQueriesOrChangeOrder(int size) {
		List<Long> ids = LongStream.range(1_000, 1_000 + size).boxed().toList();
		jdbc.update("""
			INSERT INTO wishlist (id, name, member_id, status, created_at, updated_at)
			VALUES (51, '여행', 7, 'ACTIVE', NOW(6), NOW(6))
			""");
		for (long id : ids) {
			jdbc.update("""
				INSERT INTO address (id, country, city, district, updated_at, street, postal_code, latitude, longitude)
				VALUES (?, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978)
				""", id + 1_000);
			insertAccommodation(id, "PUBLISHED", id + 1_000);
			jdbc.update("""
				INSERT INTO accommodation_review_summary
					(accommodation_id, total_review_count, rating_sum, average_rating, updated_at)
				VALUES (?, 2, 9, 4.50, NOW(6))
				""", id);
			if (id % 2 == 0) {
				jdbc.update("""
					INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, created_at, updated_at)
					VALUES (?, 51, ?, NOW(6), NOW(6))
					""", id + 2_000, id);
			}
		}
		addHistory(OTHER_KEY, 999, "2026-09-06T00:00:00Z");
		for (int index = 0; index < ids.size(); index++) {
			redis.opsForZSet().add(KEY, member(ids.get(index)), 2_000D - index);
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
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly(member(999));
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
	@DisplayName("보일 숙소가 없으면 한 SELECT로 끝내 찜 조회를 생략하고, 없는 숙소 기록만 지우고 게시 중단 기록은 남긴다")
	void unavailableHistorySkipsDependentReads() {
		insertAccommodation(40, "UNPUBLISHED", 21L);
		addHistory(KEY, 40, "2026-09-07T00:00:00Z");
		addHistory(KEY, 999, "2026-09-06T00:00:00Z");
		Statistics statistics = prepareMeasurement();

		assertEmpty(RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID)));

		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(statistics.getEntityLoadCount()).isZero();
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1)).containsExactly(member(40));
		statistics.clear();
		assertEmpty(RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID)));
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
	}

	@Test
	@DisplayName("게시 중단한 숙소의 기록은 숨겼다가 다시 게시하면 원래 viewed_at 자리에 보이고, 숨긴 사이 회원이 지운 기록은 돌아오지 않는다")
	void restoresHiddenHistoryAtOriginalViewedAtOnRepublish() {
		insertPublishedTrio();
		addHistory(KEY, 31, "2026-09-06T00:00:00Z");
		addHistory(KEY, 32, "2026-09-07T00:00:00Z");
		addHistory(KEY, 33, "2026-09-08T00:00:00Z");
		jdbc.update("UPDATE accommodation SET status = 'UNPUBLISHED' WHERE id IN (32, 33)");

		assertThat(service.getRecentlyViewed(MEMBER_ID)).extracting(RecentlyViewedAccommodation::viewedAt)
			.containsExactly(Instant.parse("2026-09-06T00:00:00Z"));
		service.removeRecentlyViewed(33L, MEMBER_ID);
		jdbc.update("UPDATE accommodation SET status = 'PUBLISHED' WHERE id IN (32, 33)");

		var result = RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID));
		assertThat(result.accommodations())
			.extracting(RecentlyViewedAccommodationInfo::accommodationId, RecentlyViewedAccommodationInfo::viewedAt)
			.containsExactly(tuple(32L, Instant.parse("2026-09-07T00:00:00Z")),
				tuple(31L, Instant.parse("2026-09-06T00:00:00Z")));
		assertThat(result.totalCount()).isEqualTo(2);
	}

	@Test
	@DisplayName("삭제한 숙소의 기록은 조회할 때 응답에서 빼고 기록에서도 지운다")
	void forgetsHistoryOfDeletedAccommodation() {
		insertPublishedTrio();
		addHistory(KEY, 31, "2026-09-06T00:00:00Z");
		addHistory(KEY, 32, "2026-09-07T00:00:00Z");
		jdbc.update("UPDATE accommodation SET status = 'DELETED' WHERE id = 32");

		assertThat(RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID)).accommodations())
			.extracting(RecentlyViewedAccommodationInfo::accommodationId).containsExactly(31L);
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1)).containsExactly(member(31));
	}

	@Test
	@DisplayName("호스트가 활성이 아니어도 게시 숙소는 기록되고 목록에 나온다")
	void recordsAndListsPublishedAccommodationOfInactiveHost() {
		insertPublishedTrio();
		jdbc.update("UPDATE accommodation SET member_id = 8 WHERE id = 31");
		jdbc.update("UPDATE member SET status = 'DORMANT' WHERE id = 8");

		service.addRecentlyViewed(31L, MEMBER_ID);

		assertThat(RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID)).accommodations())
			.extracting(RecentlyViewedAccommodationInfo::accommodationId).containsExactly(31L);
	}

	@ParameterizedTest(name = "숙소 {0}")
	@ValueSource(longs = {40L, 41L, 42L, 999L})
	@DisplayName("초안·게시 중단·삭제·없는 숙소는 실제 상태로 확인해 404(A001)로 거절하고 기존 기록을 바꾸지 않는다")
	void rejectsRecordingOfAccommodationThatIsNotPublished(long accommodationId) {
		insertAccommodation(40, "DRAFT", null);
		insertAccommodation(41, "UNPUBLISHED", null);
		insertAccommodation(42, "DELETED", null);
		addHistory(KEY, 40, "2026-09-06T00:00:00Z");

		assertThatThrownBy(() -> service.addRecentlyViewed(accommodationId, MEMBER_ID))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));
		assertThat(redis.opsForZSet().reverseRangeWithScores(KEY, 0, -1))
			.extracting(ZSetOperations.TypedTuple::getValue, ZSetOperations.TypedTuple::getScore)
			.containsExactly(tuple(member(40), (double)Instant.parse("2026-09-06T00:00:00Z").toEpochMilli()));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	@DisplayName("목록 조회는 DB 연결을 하나도 쥐지 않은 채 Redis의 기록을 읽고 지우며, 숙소와 찜은 한 읽기 전용 트랜잭션에서 읽는다")
	void callsRedisWithoutConnectionAndReadsDatabaseInOneReadOnlyTransaction() throws Exception {
		HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
		List<Integer> activeConnectionsDuringRedis = new ArrayList<>();
		List<Boolean> readOnlyDuringDatabaseReads = new ArrayList<>();
		List<Object> transactionsDuringDatabaseReads = new ArrayList<>();
		willAnswer(invocation -> {
			activeConnectionsDuringRedis.add(pool.getActiveConnections());
			return invocation.callRealMethod();
		}).given(recentlyViewedReader).readRecent(MEMBER_ID);
		willAnswer(invocation -> {
			activeConnectionsDuringRedis.add(pool.getActiveConnections());
			return invocation.callRealMethod();
		}).given(recentlyViewedWriter).removeAll(anyCollection(), eq(MEMBER_ID));
		Answer<Object> recordTransaction = invocation -> {
			readOnlyDuringDatabaseReads.add(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
			// 같은 트랜잭션이면 같은 EntityManager 보관자
			transactionsDuringDatabaseReads.add(TransactionSynchronizationManager.getResource(entityManagerFactory));
			return invocation.callRealMethod();
		};
		willAnswer(recordTransaction).given(accommodationReader)
			.readWithAddressAndReviewSummaryByIdInAndStatusNot(anyList(), eq(AccommodationStatus.DELETED));
		willAnswer(recordTransaction).given(wishlistReader).readWishlistedAccommodationIds(eq(MEMBER_ID), anyList());
		try {
			insertAccommodation(31, "PUBLISHED", 21L);
			jdbc.update("""
				INSERT INTO wishlist (id, name, member_id, status, created_at, updated_at)
				VALUES (51, '여행', 7, 'ACTIVE', NOW(6), NOW(6))
				""");
			jdbc.update("""
				INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, created_at, updated_at)
				VALUES (61, 51, 31, NOW(6), NOW(6))
				""");
			addHistory(KEY, 31, "2026-09-07T00:00:00Z");
			addHistory(KEY, 999, "2026-09-06T00:00:00Z");

			var result = RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(MEMBER_ID));

			assertThat(result.accommodations())
				.extracting(RecentlyViewedAccommodationInfo::accommodationId,
					RecentlyViewedAccommodationInfo::isInWishlist)
				.containsExactly(tuple(31L, true));
			assertThat(activeConnectionsDuringRedis).containsExactly(0, 0);
			assertThat(readOnlyDuringDatabaseReads).containsExactly(true, true);
			assertThat(transactionsDuringDatabaseReads).hasSize(2).doesNotContainNull();
			assertThat(transactionsDuringDatabaseReads.get(1)).isSameAs(transactionsDuringDatabaseReads.get(0));
			assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1)).containsExactly(member(31));
		} finally {
			// 트랜잭션 없이 커밋된 행을 지워 같은 클래스의 다음 테스트와 충돌 방지
			jdbc.update("DELETE FROM wishlist_accommodation WHERE id = 61");
			jdbc.update("DELETE FROM wishlist WHERE id = 51");
			jdbc.update("DELETE FROM accommodation WHERE id = 31");
			jdbc.update("DELETE FROM occupancy_policy WHERE id = 31");
			jdbc.update("DELETE FROM address WHERE id = 21");
			jdbc.update("DELETE FROM member WHERE id IN (7, 8)");
		}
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
		// 주소는 숙소끼리 공유 불가, 게시 숙소마다 하나씩 두고 게시되지 않은 40·41·42는 주소 없음
		jdbc.update("""
			INSERT INTO address (id, country, city, district, updated_at, street, postal_code, latitude, longitude)
			VALUES (22, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978),
				(23, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978)
			""");
		insertAccommodation(31, "PUBLISHED", 21L);
		insertAccommodation(32, "PUBLISHED", 22L);
		insertAccommodation(33, "PUBLISHED", 23L);
		insertAccommodation(40, "DRAFT", null);
		insertAccommodation(41, "UNPUBLISHED", null);
		insertAccommodation(42, "DELETED", null);
		jdbc.update("""
			INSERT INTO accommodation_review_summary
				(accommodation_id, total_review_count, rating_sum, average_rating, updated_at)
			VALUES (31, 4, 19, 4.75, NOW(6)), (32, 0, 0, 0.00, NOW(6))
			""");
		jdbc.update("""
			INSERT INTO wishlist (id, name, member_id, status, created_at, updated_at)
			VALUES (51, '여름 여행', 7, 'ACTIVE', NOW(6), NOW(6)),
				(52, '겨울 여행', 7, 'ACTIVE', NOW(6), NOW(6)), (53, '타인 여행', 8, 'ACTIVE', NOW(6), NOW(6))
			""");
		jdbc.update("""
			INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, created_at, updated_at)
			VALUES (61, 51, 31, NOW(6), NOW(6)), (62, 52, 31, NOW(6), NOW(6)), (63, 53, 32, NOW(6), NOW(6))
			""");
		for (long id : List.of(31L, 32L, 40L, 41L, 42L, 999L)) {
			addHistory(KEY, id, "2026-09-06T00:00:00Z");
		}
		addHistory(KEY, 33, "2026-09-07T00:00:00Z");
		addHistory(OTHER_KEY, 40, "2026-09-07T00:00:00Z");
	}

	/** 주소 21·22·23을 하나씩 쓰는 게시 숙소 31·32·33 */
	private void insertPublishedTrio() {
		jdbc.update("""
			INSERT INTO address (id, country, city, district, updated_at, street, postal_code, latitude, longitude)
			VALUES (22, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978),
				(23, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978)
			""");
		insertAccommodation(31, "PUBLISHED", 21L);
		insertAccommodation(32, "PUBLISHED", 22L);
		insertAccommodation(33, "PUBLISHED", 23L);
	}

	/** 숙소마다 같은 ID의 인원 정책을 먼저 넣어 연결(게시 숙소에 필수이고 숙소끼리 공유 불가) */
	private void insertAccommodation(long id, String status, Long addressId) {
		jdbc.update("""
			INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at)
			VALUES (?, 2, 0, 0, NOW(6))
			""", id);
		jdbc.update("""
			INSERT INTO accommodation
				(id, name, member_id, address_id, occupancy_policy_id, thumbnail_url, status, accommodation_uid,
				check_in_time, check_out_time, time_zone_id, updated_at, currency, created_at, description, type,
				base_price)
			VALUES (?, ?, 7, ?, ?, '/stay.jpg', ?, UUID_TO_BIN(UUID()),
				'15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), 'KRW', NOW(6), '설명', 'HOUSE', 100000)
			""", id, "서울 하우스 " + id, addressId, id, status);
	}

	private void addHistory(String key, long id, String viewedAt) {
		redis.opsForZSet().add(key, member(id), Instant.parse(viewedAt).toEpochMilli());
	}

	/** 저장 형식(19자리 0 채움 숫자)의 ZSET 멤버 */
	private static String member(long id) {
		return String.format("%019d", id);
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
			.containsExactly(10, 1);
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
