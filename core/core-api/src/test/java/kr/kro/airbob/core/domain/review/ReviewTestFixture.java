package kr.kro.airbob.core.domain.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.domain.accommodation.AccommodationAmenityReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationDetailReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReviewSummaryReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReviewSummaryWriter;
import kr.kro.airbob.core.domain.accommodation.cache.messaging.outbox.OutboxAccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.image.ImageStorageTransactionEventListener;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.reservation.ReservationQueryService;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.search.AccommodationDocumentBuilder;
import kr.kro.airbob.core.domain.search.messaging.outbox.OutboxAccommodationSearchRefreshPublisher;
import kr.kro.airbob.core.domain.wishlist.WishlistReader;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.outbox.infrastructure.jpa.JpaOutboxWriter;

/**
 * 리뷰 서비스 통합 테스트(실제 MySQL)의 빈 구성과 데이터
 * 게스트 셋(10, 20, 40), 호스트 30, 게시 숙소 둘(101, 102), 게스트 10이 방금 체크아웃한 101 예약(501)으로 시작
 */
class ReviewTestFixture {

	static final Instant NOW = Instant.parse("2027-01-10T02:00:00Z");
	static final long GUEST = 10L;
	static final long OTHER_GUEST = 20L;
	static final long THIRD_GUEST = 40L;
	static final long HOST = 30L;
	static final long STAY = 101L;
	static final long OTHER_STAY = 102L;

	private final JdbcTemplate jdbc;

	ReviewTestFixture(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** 자식 테이블부터 비우고 시작 데이터 저장 */
	void reset() {
		for (String table : List.of("outbox", "review_image", "review", "accommodation_review_summary",
			"wishlist_accommodation", "wishlist", "reservation", "accommodation", "occupancy_policy", "address",
			"member")) {
			jdbc.update("DELETE FROM " + table);
		}
		insertMember(GUEST);
		insertMember(OTHER_GUEST);
		insertMember(THIRD_GUEST);
		insertMember(HOST);
		insertAccommodation(STAY);
		insertAccommodation(OTHER_STAY);
		insertReservation(501, GUEST, STAY, "CONFIRMED", NOW);
	}

	void insertMember(long id) {
		jdbc.update("INSERT INTO member (id, nickname, status, created_at, updated_at) "
			+ "VALUES (?, ?, 'ACTIVE', NOW(6), NOW(6))", id, "회원 " + id);
	}

	private void insertAccommodation(long id) {
		jdbc.update("INSERT INTO address (id, country, city, latitude, longitude, updated_at) "
			+ "VALUES (?, '대한민국', '서울', 37.5, 127.0, NOW(6))", id);
		jdbc.update("INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at) "
			+ "VALUES (?, 4, 0, 0, NOW(6))", id);
		jdbc.update("""
			INSERT INTO accommodation (id, member_id, address_id, occupancy_policy_id, name, accommodation_uid, status,
				base_price, currency, type, check_in_time, check_out_time, time_zone_id, created_at, updated_at)
			VALUES (?, ?, ?, ?, '테스트 숙소', UUID_TO_BIN(UUID()), 'PUBLISHED', 100000, 'KRW', 'HOUSE',
				'15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), NOW(6))
			""", id, HOST, id, id);
	}

	void insertReservation(long id, long guestId, long accommodationId, String status, Instant checkOutAt) {
		jdbc.update("""
			INSERT INTO reservation (id, reservation_uid, reservation_code, accommodation_id, guest_id,
				check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id,
				guest_count, total_price, discount_amount, currency, status, expires_at, created_at, updated_at)
			VALUES (?, UUID_TO_BIN(UUID()), ?, ?, ?, '2027-01-08', '2027-01-10',
				'2027-01-08 06:00:00', ?, 'Asia/Seoul', 2, 200000, 0, 'KRW', ?, NOW(6), NOW(6), NOW(6))
			""", id, "R" + id, accommodationId, guestId, utc(checkOutAt), status);
	}

	UUID reservationUid(long id) {
		return UUID.fromString(
			jdbc.queryForObject("SELECT BIN_TO_UUID(reservation_uid) FROM reservation WHERE id = ?", String.class, id));
	}

	UUID accommodationUid(long id) {
		return UUID
			.fromString(jdbc.queryForObject("SELECT BIN_TO_UUID(accommodation_uid) FROM accommodation WHERE id = ?",
				String.class, id));
	}

	void changeAccommodationStatus(long id, String status) {
		jdbc.update("UPDATE accommodation SET status = ? WHERE id = ?", status, id);
	}

	String reviewStatus(long reviewId) {
		return jdbc.queryForObject("SELECT status FROM review WHERE id = ?", String.class, reviewId);
	}

	/** 숙소의 집계 행이 게시 리뷰에서 다시 계산한 값과 같은지 단언, 게시 리뷰가 없으면 집계 행도 없음 */
	void assertSummaryMatchesPublishedReviews(long accommodationId) {
		List<Integer> ratings = jdbc.queryForList(
			"SELECT rating FROM review WHERE status = 'PUBLISHED' AND accommodation_id = ?", Integer.class,
			accommodationId);
		var summaries = jdbc.queryForList("SELECT total_review_count, rating_sum, average_rating "
			+ "FROM accommodation_review_summary WHERE accommodation_id = ?", accommodationId);
		if (ratings.isEmpty()) {
			assertThat(summaries).isEmpty();
			return;
		}
		long sum = ratings.stream().mapToLong(Integer::longValue).sum();
		assertThat(summaries).singleElement().satisfies(summary -> {
			assertThat(((Number)summary.get("total_review_count")).intValue()).isEqualTo(ratings.size());
			assertThat(((Number)summary.get("rating_sum")).longValue()).isEqualTo(sum);
			assertThat((BigDecimal)summary.get("average_rating")).isEqualByComparingTo(
				BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(ratings.size()), 2, RoundingMode.HALF_UP));
		});
	}

	static LocalDateTime utc(Instant instant) {
		return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	/** 동작을 한꺼번에 시작해 차례대로 결과를 모음, CoreException은 오류 코드로, 그 밖의 예외는 그대로 실패 */
	static List<String> runConcurrently(List<Callable<String>> actions) throws Exception {
		try (var pool = Executors.newFixedThreadPool(actions.size())) {
			CountDownLatch ready = new CountDownLatch(actions.size());
			CountDownLatch start = new CountDownLatch(1);
			var futures = actions.stream().map(action -> pool.submit(() -> {
				ready.countDown();
				if (!start.await(10, TimeUnit.SECONDS)) {
					throw new IllegalStateException("start timeout");
				}
				try {
					return action.call();
				} catch (CoreException e) {
					return e.getErrorType().getCode().name();
				}
			})).toList();
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<String> outcomes = new ArrayList<>();
			for (var future : futures) {
				outcomes.add(future.get(20, TimeUnit.SECONDS));
			}
			return outcomes;
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
		ReviewService.class, ReviewImageService.class,
		ReviewReader.class, ReviewWriter.class, ReviewImageReader.class, ReviewImageWriter.class,
		MemberReader.class, AccommodationReader.class, ReservationReader.class,
		AccommodationReviewSummaryWriter.class, AccommodationReviewSummaryReader.class,
		CursorPageInfoCreator.class, CursorEncoder.class, CursorDecoder.class,
		S3ImageUploader.class, ImageStorageTransactionEventListener.class,
		OutboxAccommodationSearchRefreshPublisher.class, OutboxAccommodationDetailCacheInvalidationPublisher.class,
		JpaOutboxWriter.class, IntegrationEventCodec.class,
		AccommodationDetailReader.class, AccommodationDocumentBuilder.class, AccommodationAmenityReader.class,
		BookingWindowProvider.class, WishlistReader.class, ReservationQueryService.class})
	static class ReviewTestConfiguration {

		@Bean
		ReviewTestFixture reviewTestFixture(JdbcTemplate jdbc) {
			return new ReviewTestFixture(jdbc);
		}
	}
}
