package kr.kro.airbob.core.domain.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.math.BigDecimal;
import java.time.Clock;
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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.v1.review.response.ReviewResponseDto;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReviewSummaryWriter;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.domain.search.messaging.AccommodationSearchRefreshPublisher;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.ReviewCursorData;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;

@ContainerDataJpaTest(showSql = false)
@ActiveProfiles("test")
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class, ReviewService.class,
	MemberReader.class,
	ReviewImageService.class,
	AccommodationReader.class, AccommodationReviewSummaryWriter.class, ReservationReader.class,
	ReviewReader.class, ReviewWriter.class, ReviewImageReader.class, ReviewImageWriter.class,
	CursorPageInfoCreator.class, CursorEncoder.class, CursorDecoder.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ReviewApiIntegrationTest {

	private static final Instant NOW = Instant.parse("2027-01-10T02:00:00Z");
	private static final LocalDateTime CREATED_AT = LocalDateTime.parse("2027-01-01T00:00:00.123456");

	@Autowired
	ReviewService service;
	@Autowired
	ReviewImageService imageService;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	CursorDecoder decoder;
	@MockitoBean
	Clock clock;
	@MockitoBean
	S3ImageUploader uploader;
	@MockitoBean
	AccommodationSearchRefreshPublisher searchRefresh;
	@MockitoBean
	AccommodationDetailCacheInvalidationPublisher cacheInvalidation;

	@BeforeEach
	void fixture() {
		given(clock.instant()).willReturn(NOW);
		given(clock.getZone()).willReturn(ZoneOffset.UTC);
		for (String table : List.of("review_image", "review", "accommodation_review_summary", "reservation",
			"accommodation", "member")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.update("""
			INSERT INTO member (id, nickname, status, created_at, updated_at)
			VALUES (10, NULL, 'ACTIVE', NOW(6), NOW(6)), (20, '다른 여행자', 'ACTIVE', NOW(6), NOW(6)),
				(30, '호스트', 'ACTIVE', NOW(6), NOW(6))
			""");
		jdbc.update("""
			INSERT INTO accommodation (id, member_id, name, accommodation_uid, status, base_price,
				check_in_time, check_out_time, created_at, updated_at)
			VALUES (101, 30, '테스트 숙소', UUID_TO_BIN(?), 'PUBLISHED', 100000, '15:00:00', '11:00:00', NOW(6), NOW(6))
			""", UUID.randomUUID().toString());
		jdbc.update("""
			INSERT INTO reservation (id, reservation_uid, reservation_code, accommodation_id, guest_id,
				check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id,
				guest_count, total_price, discount_amount, currency, status, expires_at, created_at, updated_at)
			VALUES (501, UUID_TO_BIN(?), 'REV00001', 101, 10, '2027-01-08', '2027-01-10',
				'2027-01-08 06:00:00', ?, 'Asia/Seoul', 2, 200000, 0, 'KRW', 'CONFIRMED', ?, NOW(6), NOW(6))
			""", UUID.randomUUID().toString(), LocalDateTime.ofInstant(NOW, ZoneOffset.UTC), CREATED_AT);
	}

	@Test
	void createUpdateDeleteAndRecreateMaintainThePublishedAggregate() {
		long id = create();
		assertThat(id).isPositive();
		assertThatThrownBy(this::create).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_ALREADY_EXISTS));
		service.updateReviewContent(id, "수정 본문", null, 10L);
		assertThat(jdbc.queryForMap("SELECT rating, content FROM review WHERE id = ?", id))
			.containsEntry("rating", 3).containsEntry("content", "수정 본문");
		service.updateReviewContent(id, "가".repeat(1024), 5, 10L);
		assertThat(jdbc.queryForObject("SELECT CHAR_LENGTH(content) FROM review WHERE id = ?", Integer.class, id))
			.isEqualTo(1024);
		assertSummaryMatchesPublishedRows();
		service.deleteReview(id, 10L);
		assertThatThrownBy(() -> service.deleteReview(id, 10L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
		assertThatThrownBy(() -> service.updateReviewContent(id, "삭제 후 수정", null, 10L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
		assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id = ?", String.class, id)).isEqualTo("DELETE");
		assertSummaryMatchesPublishedRows();
		assertThat(create()).isNotEqualTo(id);
		assertSummaryMatchesPublishedRows();
	}

	@ParameterizedTest
	@EnumSource(ReservationStatus.class)
	void eligibilityUsesCurrentReservationStatusAndCheckoutInstant(ReservationStatus status) {
		jdbc.update("UPDATE reservation SET status = ?", status.name());
		if (status == ReservationStatus.CONFIRMED || status == ReservationStatus.CANCELLATION_FAILED) {
			assertThat(create()).isPositive();
		} else {
			assertThatThrownBy(this::create).isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_CREATION_DENIED));
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review", Long.class)).isZero();
		}
	}

	@Test
	void futureCheckoutAndAnotherGuestDoNotGrantCreationRights() {
		jdbc.update("UPDATE reservation SET check_out_at = ?",
			LocalDateTime.ofInstant(NOW.plusNanos(1000), ZoneOffset.UTC));
		assertThatThrownBy(this::create).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_CREATION_DENIED));
		jdbc.update("UPDATE reservation SET check_out_at = ?, guest_id = 20",
			LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
		assertThatThrownBy(this::create).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_CREATION_DENIED));
	}

	@Test
	void ownersAreCheckedBeforeMutationAndHiddenReviewsCannotBeEditedOrDeleted() {
		long id = create();
		assertThatThrownBy(() -> service.updateReviewContent(id, "타인의 수정", 1, 20L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
		assertThatThrownBy(() -> service.deleteReview(id, 20L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
		jdbc.update("UPDATE review SET status = 'HIDDEN' WHERE id = ?", id);
		assertThatThrownBy(() -> service.updateReviewContent(id, "숨긴 리뷰", null, 10L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
		assertThatThrownBy(() -> service.deleteReview(id, 10L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
	}

	@ParameterizedTest
	@EnumSource(ReviewSortType.class)
	void followsEverySortAcrossTiedRowsAndFiltersHiddenAndDeletedReviews(ReviewSortType sort) {
		insertReview(201, 10, 3, "PUBLISHED", CREATED_AT);
		insertReview(202, 20, 5, "PUBLISHED", CREATED_AT);
		insertReview(203, 10, 5, "PUBLISHED", CREATED_AT);
		insertReview(204, 20, 1, "PUBLISHED", CREATED_AT.plusSeconds(1));
		insertReview(205, 10, 4, "HIDDEN", CREATED_AT.plusSeconds(2));
		insertReview(206, 20, 2, "DELETE", CREATED_AT.plusSeconds(2));
		jdbc.update(
			"INSERT INTO review_image (id, review_id, image_url, updated_at) VALUES (301, 203, 'https://example.invalid/review.png', NOW(6))");
		List<Long> all = new ArrayList<>();
		var request = CursorRequest.ReviewCursorPageRequest.builder().size(2).build();
		for (int page = 0; page < 2; page++) {
			var result = ReviewResponseDto.ReviewInfos.from(service.getReviews(101L, request, sort));
			assertThat(result.pageInfo().currentSize()).isEqualTo(2);
			all.addAll(result.reviews().stream().map(ReviewResponseDto.ReviewInfo::id).toList());
			for (var review : result.reviews()) {
				assertThat(review.reviewedAt()).isEqualTo(review.id() == 204
					? CREATED_AT.plusSeconds(1).toInstant(ZoneOffset.UTC) : CREATED_AT.toInstant(ZoneOffset.UTC));
				if (review.id() == 203) {
					assertThat(review.images()).hasSize(1);
					assertThat(review.images().getFirst().id()).isEqualTo(301);
					assertThat(review.reviewer().nickname()).isNull();
				} else
					assertThat(review.images()).isEmpty();
			}
			assertThat(result.pageInfo().hasNext()).isEqualTo(page == 0);
			if (page == 0) {
				var cursor = decoder.decode(result.pageInfo().nextCursor(), ReviewCursorData.class);
				request = new CursorRequest.ReviewCursorPageRequest(2, cursor.id(), cursor.lastCreatedAt(),
					cursor.lastRating());
			} else
				assertThat(result.pageInfo().nextCursor()).isNull();
		}
		assertThat(all).containsExactlyElementsOf(switch (sort) {
			case LATEST -> List.of(204L, 203L, 202L, 201L);
			case HIGHEST_RATING -> List.of(203L, 202L, 201L, 204L);
			case LOWEST_RATING -> List.of(204L, 201L, 203L, 202L);
		});
	}

	@ParameterizedTest
	@org.junit.jupiter.params.provider.ValueSource(strings = {"DRAFT", "UNPUBLISHED", "DELETED"})
	@DisplayName("게시되지 않은 숙소의 리뷰 목록은 게시 리뷰가 있어도 없는 숙소와 같은 404(A001)이다")
	void hidesReviewsOfUnpublishedAccommodation(String status) {
		insertReview(201, 10, 3, "PUBLISHED", CREATED_AT);
		jdbc.update("UPDATE accommodation SET status = ? WHERE id = 101", status);
		var firstPage = CursorRequest.ReviewCursorPageRequest.builder().size(20).build();

		for (long accommodationId : List.of(101L, 999L)) {
			assertThatThrownBy(() -> service.getReviews(accommodationId, firstPage, ReviewSortType.LATEST))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));
		}
	}

	@ParameterizedTest
	@org.junit.jupiter.params.provider.ValueSource(strings = {"UNPUBLISHED", "DRAFT", "DELETED"})
	@DisplayName("체크아웃한 게스트는 게시 중단 숙소에도 리뷰를 쓰고, 초안·삭제 숙소는 404(A001)이다")
	void allowsReviewOnUnpublishedButNotDraftOrDeletedAccommodation(String status) {
		jdbc.update("UPDATE accommodation SET status = ? WHERE id = 101", status);

		if (status.equals("UNPUBLISHED")) {
			assertThat(create()).isPositive();
			assertSummaryMatchesPublishedRows();
		} else {
			assertThatThrownBy(this::create).isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review", Long.class)).isZero();
		}
	}

	@Test
	@DisplayName("숙소 호스트는 자기 숙소에 체크아웃한 예약이 있어도 리뷰를 쓸 수 없다(403/V003)")
	void rejectsReviewByAccommodationHost() {
		jdbc.update("UPDATE reservation SET guest_id = 30");

		assertThatThrownBy(() -> service.createReview(101L, 5, "내 숙소 최고", 30L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_CREATION_DENIED));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review", Long.class)).isZero();
	}

	@Test
	void failedPublicationRollsBackReviewAndAggregateTogether() {
		willThrow(new IllegalStateException("test publication failure")).given(searchRefresh).requestRefresh(any());
		assertThatThrownBy(this::create).isInstanceOf(IllegalStateException.class);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review", Long.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_review_summary", Long.class)).isZero();
		then(cacheInvalidation).shouldHaveNoInteractions();
	}

	@Test
	void concurrentCreationFromOneMemberProducesOnePublishedReview() throws Exception {
		var outcomes = concurrently(java.util.Collections.nCopies(8, () -> {
			create();
			return "created";
		}));
		assertThat(outcomes).containsOnly("created", "V004");
		assertThat(outcomes.stream().filter("created"::equals)).hasSize(1);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review WHERE status = 'PUBLISHED'", Long.class))
			.isEqualTo(1);
		assertSummaryMatchesPublishedRows();
	}

	@Test
	void concurrentRatingChangesUseTheLatestStoredRating() throws Exception {
		long id = create();
		List<Callable<String>> actions = List.of(1, 2, 4, 5).stream().<Callable<String>>map(rating -> () -> {
			service.updateReviewContent(id, "동시 수정 " + rating, rating, 10L);
			return "updated";
		}).toList();
		assertThat(concurrently(actions)).containsOnly("updated");
		assertSummaryMatchesPublishedRows();
	}

	@Test
	void concurrentDeletionDecrementsTheSummaryOnlyOnce() throws Exception {
		long id = create();
		jdbc.update("UPDATE reservation SET guest_id = 20");
		service.createReview(101L, 5, "다른 회원 리뷰", 20L);
		var outcomes = concurrently(java.util.Collections.nCopies(4, () -> {
			service.deleteReview(id, 10L);
			return "deleted";
		}));
		assertThat(outcomes).containsOnly("deleted", "V001");
		assertThat(outcomes.stream().filter("deleted"::equals)).hasSize(1);
		assertSummaryMatchesPublishedRows();
	}

	@Test
	void ratingChangeRacingWithDeletionKeepsTheOtherReviewInTheSummary() throws Exception {
		long id = create();
		jdbc.update("UPDATE reservation SET guest_id = 20");
		service.createReview(101L, 4, "남는 리뷰", 20L);
		assertThat(concurrently(List.of(
			() -> {
				service.updateReviewContent(id, "마지막 수정", 1, 10L);
				return "updated";
			},
			() -> {
				service.deleteReview(id, 10L);
				return "deleted";
			}))).allMatch(outcome -> List.of("updated", "deleted", "V001").contains(outcome));
		assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id = ?", String.class, id)).isEqualTo("DELETE");
		assertSummaryMatchesPublishedRows();
	}

	@ParameterizedTest
	@org.junit.jupiter.params.provider.ValueSource(strings = {"PUBLISHED", "HIDDEN", "DELETE"})
	@DisplayName("이미지 추가는 게시 리뷰에만, 이미지 삭제는 리뷰 상태와 상관없이 작성자만 하고 남·숙소 호스트·없는 리뷰 경로는 리뷰부터 404(V001)다")
	void checksTheReviewBeforeImageMutations(String status) throws Exception {
		long id = create();
		var file = new org.springframework.mock.web.MockMultipartFile("images", "review.png", "image/png",
			new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
		given(uploader.upload(file, "reviews/" + id)).willReturn("https://example.invalid/review.png");
		long imageId = imageService.uploadReviewImages(id, List.of(file), 10L).getFirst().id();
		jdbc.update("UPDATE review SET status = ? WHERE id = ?", status, id);

		for (long requester : List.of(20L, 30L)) {
			assertThatThrownBy(() -> imageService.uploadReviewImages(id, List.of(file), requester))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
			assertThatThrownBy(() -> imageService.deleteReviewImage(id, imageId, requester))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
		}
		assertThatThrownBy(() -> imageService.deleteReviewImage(id + 100, imageId, 10L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
		if (status.equals("PUBLISHED")) {
			assertThat(imageService.uploadReviewImages(id, List.of(file), 10L)).hasSize(1);
		} else {
			assertThatThrownBy(() -> imageService.uploadReviewImages(id, List.of(file), 10L))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REVIEW_NOT_FOUND));
		}
		long before = jdbc.queryForObject("SELECT COUNT(*) FROM review_image", Long.class);

		imageService.deleteReviewImage(id, imageId, 10L);

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review_image", Long.class)).isEqualTo(before - 1);
		assertThatThrownBy(() -> imageService.deleteReviewImage(id, imageId, 10L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.IMAGE_NOT_FOUND));
	}

	@Test
	@DisplayName("본인 리뷰 경로에 남의 이미지나 없는 이미지는 404(I004), 본인의 다른 리뷰 이미지는 400(C009)이다")
	void distinguishesOthersImagesFromOwnImagesOfAnotherReview() throws Exception {
		var file = new org.springframework.mock.web.MockMultipartFile("images", "review.png", "image/png",
			new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
		given(uploader.upload(any(), any())).willReturn("https://example.invalid/review.png");
		long ownReview = create();
		long ownImage = imageService.uploadReviewImages(ownReview, List.of(file), 10L).getFirst().id();
		jdbc.update("UPDATE reservation SET guest_id = 20");
		long othersReview = service.createReview(101L, 4, "다른 회원 리뷰", 20L);
		long othersImage = imageService.uploadReviewImages(othersReview, List.of(file), 20L).getFirst().id();
		jdbc.update("UPDATE reservation SET guest_id = 10");
		service.deleteReview(ownReview, 10L);
		long newOwnReview = create();

		for (long imageId : List.of(othersImage, 999_999L)) {
			assertThatThrownBy(() -> imageService.deleteReviewImage(newOwnReview, imageId, 10L))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.IMAGE_NOT_FOUND));
		}
		assertThatThrownBy(() -> imageService.deleteReviewImage(newOwnReview, ownImage, 10L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_INPUT));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review_image", Long.class)).isEqualTo(2);
	}

	private List<String> concurrently(List<Callable<String>> actions) throws Exception {
		try (var pool = Executors.newFixedThreadPool(actions.size())) {
			CountDownLatch ready = new CountDownLatch(actions.size());
			CountDownLatch start = new CountDownLatch(1);
			var futures = actions.stream().map(action -> pool.submit(() -> {
				ready.countDown();
				if (!start.await(10, TimeUnit.SECONDS))
					throw new IllegalStateException("start timeout");
				try {
					return action.call();
				} catch (CoreException e) {
					return e.getErrorType().getCode().name();
				}
			})).toList();
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<String> result = new ArrayList<>();
			for (var future : futures)
				result.add(future.get(20, TimeUnit.SECONDS));
			return result;
		}
	}

	private long create() {
		return service.createReview(101L, 3, "좋은 숙소", 10L);
	}

	private void insertReview(long id, long memberId, int rating, String status, LocalDateTime createdAt) {
		jdbc.update(
			"INSERT INTO review (id, accommodation_id, member_id, rating, content, status, created_at, updated_at) VALUES (?, 101, ?, ?, '리뷰', ?, ?, ?)",
			id, memberId, rating, status, createdAt, createdAt);
	}

	private void assertSummaryMatchesPublishedRows() {
		long count = jdbc.queryForObject("SELECT COUNT(*) FROM review WHERE status = 'PUBLISHED'", Long.class);
		if (count == 0) {
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_review_summary", Long.class)).isZero();
			return;
		}
		long sum = jdbc.queryForObject("SELECT SUM(rating) FROM review WHERE status = 'PUBLISHED'", Long.class);
		var summary = jdbc.queryForMap(
			"SELECT total_review_count, rating_sum, average_rating FROM accommodation_review_summary WHERE accommodation_id = 101");
		assertThat(((Number)summary.get("total_review_count")).longValue()).isEqualTo(count);
		assertThat(((Number)summary.get("rating_sum")).longValue()).isEqualTo(sum);
		assertThat((BigDecimal)summary.get("average_rating"))
			.isEqualByComparingTo(
				BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(count), 2, java.math.RoundingMode.HALF_UP));
	}
}
