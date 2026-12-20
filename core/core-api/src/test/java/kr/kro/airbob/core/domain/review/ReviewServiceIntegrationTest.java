package kr.kro.airbob.core.domain.review;

import static kr.kro.airbob.core.domain.review.ReviewTestFixture.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.image.response.ImageResponseDto;
import kr.kro.airbob.core.api.controller.v1.review.response.ReviewResponseDto;
import kr.kro.airbob.core.domain.accommodation.AccommodationDetailReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.reservation.ReservationQueryService;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.domain.search.AccommodationDocumentBuilder;
import kr.kro.airbob.core.domain.wishlist.WishlistReader;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.ReviewCursorData;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

@DisplayName("리뷰 명세 시나리오(MySQL)")
@SpringBootTest(properties = {"spring.cloud.aws.s3.enabled=false", "accommodation.detail-cache.enabled=false"})
@MockElasticsearchAndS3
@ActiveProfiles("test")
@Import(ReviewTestFixture.class)
class ReviewServiceIntegrationTest extends ContainerContextTest {

	@Autowired
	ReviewService service;
	@Autowired
	ReviewTestFixture fixture;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	CursorDecoder decoder;
	@Autowired
	ReservationQueryService reservationQueryService;
	@Autowired
	AccommodationDetailReader detailReader;
	@Autowired
	AccommodationDocumentBuilder documentBuilder;
	@Autowired
	AccommodationReader accommodationReader;
	@Autowired
	WishlistReader wishlistReader;
	@MockitoBean
	Clock clock;
	@MockitoBean
	S3StorageClient storage;
	@MockitoSpyBean
	AccommodationDetailCacheInvalidationPublisher cacheInvalidation;

	@BeforeEach
	void resetData() {
		moveTo(NOW);
		fixture.reset();
	}

	@Nested
	@DisplayName("작성")
	class CreateTest {

		@ParameterizedTest
		@EnumSource(ReservationStatus.class)
		@DisplayName("예약이 확정이거나 취소에 실패한 상태일 때만 쓸 수 있다")
		void allowsOnlyCompletedReservations(ReservationStatus status) {
			jdbc.update("UPDATE reservation SET status = ?", status.name());

			if (status == ReservationStatus.CONFIRMED || status == ReservationStatus.CANCELLATION_FAILED) {
				assertThat(create()).isPositive();
			} else {
				assertRejected(() -> create(), ErrorType.REVIEW_CREATION_DENIED);
				assertThat(reviewCount()).isZero();
			}
		}

		@Test
		@DisplayName("체크아웃 시각이 1마이크로초라도 남았으면 403(V003)이고 그 시각이 되면 쓸 수 있다")
		void opensAtTheStoredCheckoutInstant() {
			moveTo(NOW.minus(1, ChronoUnit.MICROS));
			assertRejected(() -> create(), ErrorType.REVIEW_CREATION_DENIED);

			moveTo(NOW);
			assertThat(create()).isPositive();
		}

		@Test
		@DisplayName("숙소의 체크아웃 시각 설정이 바뀌어도 예약에 저장된 시각으로 판단한다")
		void ignoresLaterCheckoutTimeChanges() {
			jdbc.update("UPDATE accommodation SET check_in_time = '23:30:00', check_out_time = '23:00:00' WHERE id = ?",
				STAY);

			assertThat(create()).isPositive();
		}

		@Test
		@DisplayName("다른 회원의 예약이나 본인의 다른 숙소 예약만 있으면 403(V003)이다")
		void requiresOwnReservationOfTheSameStay() {
			jdbc.update("UPDATE reservation SET guest_id = ?", OTHER_GUEST);
			fixture.insertReservation(502, GUEST, OTHER_STAY, "CONFIRMED", NOW);

			assertRejected(() -> create(), ErrorType.REVIEW_CREATION_DENIED);
			assertThat(reviewCount()).isZero();
		}

		@Test
		@DisplayName("예약이 여럿이면 상태와 체크아웃 시각을 모두 채운 한 건이 있어야 한다")
		void requiresOneReservationMeetingEveryCondition() {
			jdbc.update("UPDATE reservation SET status = 'CANCELLED' WHERE id = 501");
			fixture.insertReservation(502, GUEST, STAY, "CONFIRMED", NOW.plusSeconds(1));
			assertRejected(() -> create(), ErrorType.REVIEW_CREATION_DENIED);

			fixture.insertReservation(503, GUEST, STAY, "CONFIRMED", NOW.minusSeconds(1));
			assertThat(create()).isPositive();
		}

		@Test
		@DisplayName("예약이 여러 건이어도 같은 숙소에는 게시 리뷰 하나뿐이고 다른 숙소에는 쓸 수 있다")
		void limitsOnePublishedReviewPerStay() {
			fixture.insertReservation(502, GUEST, STAY, "CONFIRMED", NOW);
			fixture.insertReservation(503, GUEST, OTHER_STAY, "CONFIRMED", NOW);
			create();

			assertRejected(() -> create(), ErrorType.REVIEW_ALREADY_EXISTS);
			assertThat(service.createReview(OTHER_STAY, 4, "다른 숙소", GUEST)).isPositive();
		}

		@ParameterizedTest
		@ValueSource(strings = {"UNPUBLISHED", "DRAFT", "DELETED"})
		@DisplayName("체크아웃한 게스트는 게시 중단 숙소에도 리뷰를 쓰고, 초안·삭제 숙소는 404(A001)이다")
		void allowsReviewOnUnpublishedButNotDraftOrDeletedAccommodation(String status) {
			fixture.changeAccommodationStatus(STAY, status);

			if (status.equals("UNPUBLISHED")) {
				assertThat(create()).isPositive();
				fixture.assertSummaryMatchesPublishedReviews(STAY);
			} else {
				assertRejected(() -> create(), ErrorType.ACCOMMODATION_NOT_FOUND);
				assertThat(reviewCount()).isZero();
			}
		}

		@Test
		@DisplayName("숙소 호스트는 자기 숙소에 체크아웃한 예약이 있어도 리뷰를 쓸 수 없다(403/V003)")
		void rejectsReviewByAccommodationHost() {
			jdbc.update("UPDATE reservation SET guest_id = ?", HOST);

			assertRejected(() -> service.createReview(STAY, 5, "내 숙소 최고", HOST), ErrorType.REVIEW_CREATION_DENIED);
			assertThat(reviewCount()).isZero();
		}

		@ParameterizedTest
		@ValueSource(strings = {"DORMANT", "DELETED"})
		@DisplayName("세션 회원이 활성 회원이 아니면 401(M004)이다")
		void rejectsInactiveMember(String status) {
			jdbc.update("UPDATE member SET status = ? WHERE id = ?", status, GUEST);

			assertRejected(() -> create(), ErrorType.UNAUTHORIZED_ACCESS);
			assertThat(reviewCount()).isZero();
		}

		@Test
		@DisplayName("본문은 앞뒤 공백과 줄바꿈까지 받은 그대로, 1024자까지 저장한다")
		void keepsContentAsSent() {
			String content = " 좋아요\n또 갈게요 ";
			long id = service.createReview(STAY, 5, content, GUEST);
			assertThat(firstPage().reviews().getFirst().content()).isEqualTo(content);

			String longest = "가".repeat(1024);
			service.updateReview(id, longest, null, GUEST);
			assertThat(firstPage().reviews().getFirst().content()).isEqualTo(longest);
		}

		@Test
		@DisplayName("같은 회원이 동시에 써도 하나만 저장되고, 저장된 리뷰는 성공을 받은 요청의 것이다")
		void storesOnlyTheWinnerOfConcurrentCreations() throws Exception {
			List<Callable<String>> actions = IntStream.rangeClosed(1, 5).<Callable<String>>mapToObj(rating -> () -> {
				service.createReview(STAY, rating, "요청 " + rating, GUEST);
				return "요청 " + rating;
			}).toList();

			List<String> outcomes = runConcurrently(actions);

			assertThat(Collections.frequency(outcomes, "V004")).isEqualTo(4);
			String winner = outcomes.stream().filter(outcome -> !outcome.equals("V004")).findFirst().orElseThrow();
			assertThat(jdbc.queryForList("SELECT CONCAT('요청 ', rating) FROM review WHERE content = ?", String.class,
				winner)).containsExactly(winner);
			assertThat(reviewCount()).isEqualTo(1);
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@Test
		@DisplayName("지운 뒤 다시 쓴 리뷰는 새 ID와 작성 시각을 받고 지운 리뷰의 사진을 이어받지 않는다")
		void startsFreshAfterDeletion() {
			long deleted = create();
			insertImage(301, deleted);
			service.deleteReview(deleted, GUEST);
			moveTo(NOW.plusSeconds(60));

			long rewritten = create();

			assertThat(rewritten).isNotEqualTo(deleted);
			assertThat(firstPage().reviews()).singleElement().satisfies(review -> {
				assertThat(review.id()).isEqualTo(rewritten);
				assertThat(review.reviewedAt()).isEqualTo(NOW.plusSeconds(60));
				assertThat(review.images()).isEmpty();
			});
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}
	}

	@Nested
	@DisplayName("수정")
	class UpdateTest {

		@Test
		@DisplayName("본문이나 평점을 보내지 않으면 기존 값을 유지한다")
		void keepsOmittedValues() {
			long id = service.createReview(STAY, 5, "좋아요", GUEST);

			service.updateReview(id, null, 4, GUEST);
			assertStored(id, 4, "좋아요");

			service.updateReview(id, "수정 본문", null, GUEST);
			assertStored(id, 4, "수정 본문");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@Test
		@DisplayName("바꿀 값이 없는 수정은 성공하고 저장된 행과 이벤트를 바꾸지 않는다")
		void changesNothingWithoutValues() {
			long id = create();
			Map<String, Object> before = jdbc.queryForMap("SELECT * FROM review WHERE id = ?", id);
			clearEvents();
			moveTo(NOW.plusSeconds(60));

			assertThat(service.updateReview(id, null, null, GUEST)).isEqualTo(id);

			assertThat(jdbc.queryForMap("SELECT * FROM review WHERE id = ?", id)).isEqualTo(before);
			assertThat(events()).isEmpty();
		}

		@Test
		@DisplayName("수정해도 작성 시각과 사진은 그대로고, 최신순 자리는 유지한 채 평점순 자리만 바뀐다")
		void keepsReviewedAtAndImages() {
			insertReview(201, STAY, 4, "PUBLISHED", NOW.plusSeconds(60));
			long id = service.createReview(STAY, 3, "좋은 숙소", GUEST);
			insertImage(301, id);
			insertImage(302, id);
			moveTo(NOW.plusSeconds(3600));

			service.updateReview(id, "수정 본문", 5, GUEST);

			assertThat(ids(page(STAY, null, 20, ReviewSortType.LATEST))).containsExactly(201L, id);
			assertThat(ids(page(STAY, null, 20, ReviewSortType.HIGHEST_RATING))).containsExactly(id, 201L);
			ReviewResponseDto.ReviewInfo updated = firstPage().reviews().getLast();
			assertThat(updated.reviewedAt()).isEqualTo(NOW);
			assertThat(updated.images()).extracting(ImageResponseDto.ImageInfo::id).containsExactly(301L, 302L);
		}

		@Test
		@DisplayName("같은 수정을 다시 보내도 집계에는 한 번만 반영한다")
		void appliesRepeatedRatingOnce() {
			fixture.insertReservation(502, OTHER_GUEST, STAY, "CONFIRMED", NOW);
			service.createReview(STAY, 5, "다른 회원 리뷰", OTHER_GUEST);
			long id = create();

			service.updateReview(id, "같은 수정", 5, GUEST);
			service.updateReview(id, "같은 수정", 5, GUEST);

			assertStored(id, 5, "같은 수정");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@Test
		@DisplayName("평점을 동시에 다르게 바꿔도 모두 성공하고 집계는 마지막에 저장된 평점과 같다")
		void keepsSummaryEqualToTheLastStoredRating() throws Exception {
			long id = create();
			List<Callable<String>> actions = List.of(1, 2, 4, 5).stream().<Callable<String>>map(rating -> () -> {
				service.updateReview(id, "요청 " + rating, rating, GUEST);
				return "updated";
			}).toList();

			assertThat(runConcurrently(actions)).containsOnly("updated");

			assertThat(jdbc.queryForObject("SELECT CONCAT(rating, '/', content) FROM review WHERE id = ?", String.class,
				id)).isIn("1/요청 1", "2/요청 2", "4/요청 4", "5/요청 5");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@RepeatedTest(5)
		@DisplayName("본문만 수정하는 요청은 동시에 들어온 평점 변경을 되돌리지 않는다")
		void keepsConcurrentRatingChange() throws Exception {
			long id = create();

			assertThat(runConcurrently(List.of(
				() -> String.valueOf(service.updateReview(id, "본문만 수정", null, GUEST)),
				() -> String.valueOf(service.updateReview(id, null, 2, GUEST)))))
				.containsOnly(String.valueOf(id));

			assertStored(id, 2, "본문만 수정");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}
	}

	@Nested
	@DisplayName("삭제")
	class DeleteTest {

		@Test
		@DisplayName("삭제한 리뷰는 행과 작성자를 남긴 채 목록과 집계에서 빠진다")
		void hidesDeletedReview() {
			long id = create();
			insertReview(201, STAY, 5, "PUBLISHED", NOW);
			recalculateSummary(STAY);

			service.deleteReview(id, GUEST);

			assertThat(jdbc.queryForMap("SELECT status, member_id FROM review WHERE id = ?", id))
				.containsEntry("status", "DELETE").containsEntry("member_id", GUEST);
			assertThat(ids(firstPage())).containsExactly(201L);
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@Test
		@DisplayName("동시에 두 번 이상 지워도 한 번만 처리한다")
		void deletesOnce() throws Exception {
			long id = create();
			insertReview(201, STAY, 5, "PUBLISHED", NOW);
			recalculateSummary(STAY);

			List<String> outcomes = runConcurrently(Collections.nCopies(4, () -> {
				service.deleteReview(id, GUEST);
				return "deleted";
			}));

			assertThat(outcomes).containsExactlyInAnyOrder("deleted", "V001", "V001", "V001");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@RepeatedTest(5)
		@DisplayName("삭제와 겹친 같은 회원의 작성은 409(V004)이거나 성공하고, 거절됐어도 다시 보내면 쓸 수 있다")
		void allowsRewritingAroundTheDeletion() throws Exception {
			long first = create();

			List<String> outcomes = runConcurrently(List.of(() -> {
				service.deleteReview(first, GUEST);
				return "deleted";
			}, () -> {
				await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(1)).atMost(Duration.ofSeconds(10))
					.ignoreExceptionsMatching(this::isAlreadyReviewed)
					.until(() -> create() > first);
				return "created";
			}));

			assertThat(outcomes).containsExactly("deleted", "created");
			assertThat(jdbc.queryForList("SELECT status FROM review ORDER BY id", String.class))
				.containsExactly("DELETE", "PUBLISHED");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		private boolean isAlreadyReviewed(Throwable exception) {
			return exception instanceof CoreException rejected
				&& rejected.getErrorType() == ErrorType.REVIEW_ALREADY_EXISTS;
		}

		@RepeatedTest(5)
		@DisplayName("수정과 삭제가 겹치면 수정은 성공하거나 404(V001)이고 리뷰는 삭제 상태로 끝난다")
		void endsDeletedWhenRacingWithUpdate() throws Exception {
			long id = create();
			insertReview(201, STAY, 4, "PUBLISHED", NOW);
			recalculateSummary(STAY);

			List<String> outcomes = runConcurrently(List.of(
				() -> {
					service.updateReview(id, "마지막 수정", 1, GUEST);
					return "updated";
				},
				() -> {
					service.deleteReview(id, GUEST);
					return "deleted";
				}));

			assertThat(outcomes.getFirst()).isIn("updated", "V001");
			assertThat(outcomes.getLast()).isEqualTo("deleted");
			assertThat(fixture.reviewStatus(id)).isEqualTo("DELETE");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}
	}

	@Nested
	@DisplayName("수정·삭제의 대상")
	class TargetTest {

		@Test
		@DisplayName("삭제된 본인 리뷰는 없는 리뷰와 같은 404(V001)이고 아무것도 바꾸지 않는다")
		void rejectsDeletedReview() {
			long id = create();
			jdbc.update("UPDATE review SET status = 'DELETE' WHERE id = ?", id);

			assertChangesRejected(id, GUEST);
		}

		@Test
		@DisplayName("남의 리뷰와 숙소 호스트의 요청, 0 이하나 없는 ID는 모두 404(V001)이고 아무것도 바꾸지 않는다")
		void rejectsReviewsOfOthers() {
			long id = create();

			assertChangesRejected(id, OTHER_GUEST);
			assertChangesRejected(id, HOST);
			for (long missing : List.of(id + 100, 0L, -1L)) {
				assertChangesRejected(missing, GUEST);
			}
		}

		@ParameterizedTest
		@ValueSource(strings = {"UNPUBLISHED", "DELETED"})
		@DisplayName("숙소가 게시 중단·삭제여도 본인 리뷰는 수정하고 지울 수 있다")
		void allowsChangesAfterTheStayIsWithdrawn(String status) {
			long id = create();
			fixture.changeAccommodationStatus(STAY, status);

			service.updateReview(id, "수정 본문", 1, GUEST);
			assertStored(id, 1, "수정 본문");
			fixture.assertSummaryMatchesPublishedReviews(STAY);

			service.deleteReview(id, GUEST);
			assertThat(fixture.reviewStatus(id)).isEqualTo("DELETE");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		private void assertChangesRejected(long reviewId, long requester) {
			List<Map<String, Object>> reviews = jdbc.queryForList("SELECT * FROM review");
			List<Map<String, Object>> summaries = jdbc.queryForList("SELECT * FROM accommodation_review_summary");

			assertRejected(() -> service.updateReview(reviewId, "거절될 수정", 1, requester),
				ErrorType.REVIEW_NOT_FOUND);
			assertRejected(() -> service.deleteReview(reviewId, requester), ErrorType.REVIEW_NOT_FOUND);

			assertThat(jdbc.queryForList("SELECT * FROM review")).isEqualTo(reviews);
			assertThat(jdbc.queryForList("SELECT * FROM accommodation_review_summary")).isEqualTo(summaries);
		}
	}

	@Nested
	@DisplayName("목록")
	class ListTest {

		@ParameterizedTest
		@ValueSource(strings = {"DRAFT", "UNPUBLISHED", "DELETED"})
		@DisplayName("게시되지 않은 숙소의 리뷰 목록은 게시 리뷰가 있어도 없는 숙소와 같은 404(A001)이다")
		void hidesReviewsOfUnpublishedAccommodation(String status) {
			insertReview(201, STAY, 3, "PUBLISHED", NOW);
			fixture.changeAccommodationStatus(STAY, status);

			for (long accommodationId : List.of(STAY, 999L, 0L, -1L)) {
				assertRejected(() -> page(accommodationId, null, 20, ReviewSortType.LATEST),
					ErrorType.ACCOMMODATION_NOT_FOUND);
			}
		}

		@Test
		@DisplayName("게시 중단 중에 쓴 리뷰는 다시 게시하면 목록과 집계에 함께 보인다")
		void showsReviewsWrittenWhileUnpublished() {
			fixture.changeAccommodationStatus(STAY, "UNPUBLISHED");
			long id = create();
			fixture.changeAccommodationStatus(STAY, "PUBLISHED");

			assertThat(ids(firstPage())).containsExactly(id);
			assertThat(detailReader.read(STAY).reviewSummary().totalCount()).isEqualTo(1);
		}

		@ParameterizedTest(name = "{0}, {1}건씩")
		@CsvSource({"LATEST,20", "LATEST,7", "HIGHEST_RATING,20", "HIGHEST_RATING,7",
			"LOWEST_RATING,20", "LOWEST_RATING,7"})
		@DisplayName("평점과 작성 시각이 같은 리뷰와 사진 여러 장이 섞여도 끝까지 읽으면 이 숙소의 게시 리뷰가 한 번씩 순서대로 나온다")
		void readsEveryReviewOnce(ReviewSortType sort, int size) {
			List<StoredReview> stored = new ArrayList<>();
			for (int index = 0; index < 21; index++) {
				StoredReview review = new StoredReview(201 + index, 1 + index % 5, NOW.plusSeconds(index / 6));
				stored.add(review);
				insertReview(review.id(), STAY, review.rating(), "PUBLISHED", review.reviewedAt());
				insertReview(401 + index, OTHER_STAY, review.rating(), "PUBLISHED", review.reviewedAt());
				insertReview(601 + index, STAY, review.rating(), "DELETE", review.reviewedAt());
			}
			for (long image = 303; image > 300; image--) {
				insertImage(image, 210);
			}

			List<ReviewResponseDto.ReviewInfo> read = new ArrayList<>();
			List<Integer> pageSizes = new ArrayList<>();
			ReviewResponseDto.ReviewInfos page = page(STAY, null, size, sort);
			while (true) {
				read.addAll(page.reviews());
				pageSizes.add(page.pageInfo().currentSize());
				if (!page.pageInfo().hasNext()) {
					break;
				}
				page = page(STAY, page.pageInfo().nextCursor(), size, sort);
			}

			assertThat(page.pageInfo().nextCursor()).isNull();
			assertThat(pageSizes).isEqualTo(size == 7 ? List.of(7, 7, 7) : List.of(20, 1));
			assertThat(read).extracting(review -> new StoredReview(review.id(), review.rating(), review.reviewedAt()))
				.containsExactlyElementsOf(stored.stream().sorted(order(sort)).toList());
			for (ReviewResponseDto.ReviewInfo review : read) {
				assertThat(review.images()).extracting(ImageResponseDto.ImageInfo::id)
					.isEqualTo(review.id() == 210 ? List.of(301L, 302L, 303L) : List.of());
			}
		}

		@Test
		@DisplayName("다른 숙소나 다른 정렬에서 받은 커서도 받고 경로 숙소의 리뷰만 돌려준다")
		void readsOnlyThePathStayWithForeignCursor() {
			for (int index = 0; index < 4; index++) {
				insertReview(201 + index, STAY, 1 + index, "PUBLISHED", NOW.plusSeconds(index));
				insertReview(401 + index, OTHER_STAY, 1 + index, "PUBLISHED", NOW.plusSeconds(index));
			}
			String otherStayCursor = page(OTHER_STAY, null, 2, ReviewSortType.LATEST).pageInfo().nextCursor();
			String otherSortCursor = page(STAY, null, 2, ReviewSortType.LOWEST_RATING).pageInfo().nextCursor();

			assertThat(ids(page(STAY, otherStayCursor, 20, ReviewSortType.LATEST)))
				.isNotEmpty().allMatch(id -> id < 300);
			assertThat(ids(page(STAY, otherSortCursor, 20, ReviewSortType.LATEST)))
				.isNotEmpty().allMatch(id -> id < 300);
		}

		@ParameterizedTest
		@EnumSource(ReviewSortType.class)
		@DisplayName("커서가 가리키던 리뷰가 삭제돼도 다음 페이지를 이어 읽는다")
		void continuesAfterTheCursorReviewIsDeleted(ReviewSortType sort) {
			for (int index = 0; index < 5; index++) {
				insertReview(201 + index, STAY, 3, "PUBLISHED", NOW);
			}
			ReviewResponseDto.ReviewInfos first = page(STAY, null, 2, sort);
			jdbc.update("UPDATE review SET status = 'DELETE' WHERE id = ?", first.reviews().getLast().id());

			assertThat(ids(page(STAY, first.pageInfo().nextCursor(), 20, sort))).containsExactly(203L, 202L, 201L);
		}

		@Test
		@DisplayName("작성자의 닉네임과 프로필은 조회할 때의 값이고, 탈퇴한 회원의 리뷰가 있어도 목록 전체가 나온다")
		void showsCurrentReviewerAndWithdrawnMembers() {
			insertReview(201, STAY, 5, "PUBLISHED", NOW);
			long id = create();
			jdbc.update("UPDATE member SET nickname = '새 닉네임', thumbnail_image_url = 'https://cdn.example.com/me.png' "
				+ "WHERE id = ?", GUEST);
			jdbc.update("UPDATE member SET status = 'DELETED' WHERE id = 1201");

			List<ReviewResponseDto.ReviewInfo> reviews = firstPage().reviews();

			assertThat(reviews).extracting(ReviewResponseDto.ReviewInfo::id).containsExactly(id, 201L);
			assertThat(reviews.getFirst().reviewer().nickname()).isEqualTo("새 닉네임");
			assertThat(reviews.getFirst().reviewer().thumbnailImageUrl()).isEqualTo("https://cdn.example.com/me.png");
		}

		@Test
		@DisplayName("탈퇴한 작성자는 닉네임 \"탈퇴한 회원\"과 사진 null로, 휴면 작성자는 원래 표시로 보이고 리뷰 수와 평균은 그대로다")
		void showsWithdrawnReviewerAsWithdrawnMember() {
			insertReview(201, STAY, 5, "PUBLISHED", NOW.minusSeconds(2));
			insertReview(202, STAY, 2, "PUBLISHED", NOW.minusSeconds(1));
			insertReview(203, STAY, 4, "PUBLISHED", NOW);
			recalculateSummary(STAY);
			jdbc.update("UPDATE member SET thumbnail_image_url = CONCAT('https://cdn.example.com/', id, '.png') "
				+ "WHERE id IN (1201, 1202, 1203)");
			var summary = detailReader.read(STAY).reviewSummary();

			jdbc.update("UPDATE member SET status = 'DELETED' WHERE id = 1201");
			jdbc.update("UPDATE member SET status = 'DORMANT' WHERE id = 1202");

			assertThat(firstPage().reviews())
				.extracting(ReviewResponseDto.ReviewInfo::id, review -> review.reviewer().nickname(),
					review -> review.reviewer().thumbnailImageUrl())
				.containsExactly(
					tuple(203L, "회원 1203", "https://cdn.example.com/1203.png"),
					tuple(202L, "회원 1202", "https://cdn.example.com/1202.png"),
					tuple(201L, "탈퇴한 회원", null));
			assertThat(detailReader.read(STAY).reviewSummary()).isEqualTo(summary);
		}

		private Comparator<StoredReview> order(ReviewSortType sort) {
			Comparator<StoredReview> latest = Comparator.comparing(StoredReview::reviewedAt)
				.thenComparing(StoredReview::id).reversed();
			return switch (sort) {
				case LATEST -> latest;
				case HIGHEST_RATING -> Comparator.comparing(StoredReview::rating).reversed().thenComparing(latest);
				case LOWEST_RATING -> Comparator.comparing(StoredReview::rating).thenComparing(latest);
			};
		}

		private record StoredReview(long id, int rating, Instant reviewedAt) {
		}
	}

	@Nested
	@DisplayName("평점 집계와 이벤트")
	class SummaryTest {

		// 동시에 쓰는 회원은 반복마다 새 ID
		// 초기화가 리뷰 행을 지운 회원 ID를 다시 쓰면 유일 키 검사가 그 주변 간격까지 잠가 교착 가능
		private static long nextMember = 5_000;

		@Test
		@DisplayName("작성·평점 수정·삭제는 그 숙소의 집계에만 반영되고 네 화면이 같은 값을 보여 준다")
		void showsTheSameSummaryOnEveryScreen() {
			fixture.insertReservation(502, OTHER_GUEST, STAY, "CONFIRMED", NOW);
			fixture.insertReservation(503, THIRD_GUEST, STAY, "CONFIRMED", NOW);
			fixture.insertReservation(504, GUEST, OTHER_STAY, "CONFIRMED", NOW);
			long wishlistId = insertWishlist();
			service.createReview(OTHER_STAY, 1, "다른 숙소", GUEST);

			long first = service.createReview(STAY, 5, "첫 리뷰", GUEST);
			long second = service.createReview(STAY, 4, "둘째 리뷰", OTHER_GUEST);
			long third = service.createReview(STAY, 4, "셋째 리뷰", THIRD_GUEST);
			assertShownEverywhere(wishlistId, 3, "4.33");

			service.updateReview(third, null, 2, THIRD_GUEST);
			assertShownEverywhere(wishlistId, 3, "3.67");

			service.deleteReview(first, GUEST);
			assertShownEverywhere(wishlistId, 2, "3.00");

			service.deleteReview(second, OTHER_GUEST);
			service.deleteReview(third, THIRD_GUEST);
			assertShownEverywhere(wishlistId, 0, "0");
			assertThat(detailReader.read(OTHER_STAY).reviewSummary().averageRating()).isEqualByComparingTo("1");
			fixture.assertSummaryMatchesPublishedReviews(OTHER_STAY);
		}

		@RepeatedTest(5)
		@DisplayName("집계가 없는 숙소의 첫 리뷰 여러 건이 동시에 들어와도 모두 저장되고 집계 하나로 합쳐진다")
		void mergesConcurrentFirstReviews() throws Exception {
			assertThat(runConcurrently(creationsByNewMembers(10))).containsOnly("created");

			assertThat(reviewCount()).isEqualTo(10);
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@RepeatedTest(5)
		@DisplayName("하나뿐인 리뷰를 지우는 사이에 새 리뷰들이 들어와도 모두 성공하고 집계는 새 리뷰와 같다")
		void keepsNewReviewsWhileTheOnlyReviewIsDeleted() throws Exception {
			long only = create();
			List<Callable<String>> actions = creationsByNewMembers(4);
			actions.add(() -> {
				service.deleteReview(only, GUEST);
				return "deleted";
			});

			assertThat(runConcurrently(actions)).containsExactly("created", "created", "created", "created",
				"deleted");

			assertThat(fixture.reviewStatus(only)).isEqualTo("DELETE");
			assertThat(jdbc.queryForList("SELECT rating FROM review WHERE status = 'PUBLISHED' AND member_id <> ? "
				+ "ORDER BY rating", Integer.class, GUEST)).containsExactly(1, 2, 3, 4);
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		private List<Callable<String>> creationsByNewMembers(int count) {
			List<Callable<String>> actions = new ArrayList<>();
			for (int index = 0; index < count; index++) {
				long member = nextMember++;
				int rating = 1 + index % 5;
				fixture.insertMember(member);
				fixture.insertReservation(600 + index, member, STAY, "CONFIRMED", NOW);
				actions.add(() -> {
					service.createReview(STAY, rating, "작성", member);
					return "created";
				});
			}
			return actions;
		}

		@RepeatedTest(5)
		@DisplayName("여러 회원의 작성·평점 수정·삭제가 겹쳐도 모두 성공하고 집계는 남은 게시 리뷰와 같다")
		void keepsSummaryUnderMixedConcurrentChanges() throws Exception {
			List<Callable<String>> actions = new ArrayList<>();
			for (int index = 0; index < 9; index++) {
				long member = nextMember++;
				int rating = 1 + index % 5;
				fixture.insertMember(member);
				fixture.insertReservation(600 + index, member, STAY, "CONFIRMED", NOW);
				if (index % 3 == 0) {
					actions.add(() -> {
						service.createReview(STAY, rating, "작성", member);
						return "completed";
					});
					continue;
				}
				boolean updates = index % 3 == 1;
				long id = service.createReview(STAY, rating, "작성", member);
				actions.add(() -> {
					if (updates) {
						service.updateReview(id, null, rating == 1 ? 5 : 1, member);
					} else {
						service.deleteReview(id, member);
					}
					return "completed";
				});
			}

			assertThat(runConcurrently(actions)).containsOnly("completed");

			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review WHERE status = 'PUBLISHED'", Integer.class))
				.isEqualTo(6);
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@Test
		@DisplayName("작성·평점 변경·삭제는 검색 갱신과 상세 캐시 무효화 이벤트를 남기고, 본문만 바꾸거나 같은 평점을 보내면 남기지 않는다")
		void recordsEventsOnlyWhenTheSummaryCanChange() {
			long id = create();
			assertSummaryEventsRecorded();

			List<Map<String, Object>> summary = jdbc.queryForList("SELECT * FROM accommodation_review_summary");
			service.updateReview(id, "본문만 수정", null, GUEST);
			service.updateReview(id, "같은 평점", 3, GUEST);
			assertThat(events()).isEmpty();
			assertThat(jdbc.queryForList("SELECT * FROM accommodation_review_summary")).isEqualTo(summary);

			service.updateReview(id, null, 5, GUEST);
			assertSummaryEventsRecorded();

			service.deleteReview(id, GUEST);
			assertSummaryEventsRecorded();
		}

		@Test
		@DisplayName("평균(소수 둘째 자리)이 그대로인 평점 변경은 집계만 바꾸고 검색 갱신·상세 캐시 무효화 이벤트를 남기지 않으며, 평균이 바뀌면 남긴다")
		void recordsEventsOnlyWhenTheAverageChanges() {
			for (long id = 1001; id <= 1300; id++) {
				insertReview(id, STAY, 4, "PUBLISHED", NOW);
			}
			recalculateSummary(STAY);

			// 1,201 / 300 = 4.0033이라 평균 4.00 그대로
			service.updateReview(1001L, null, 5, 2001L);
			assertThat(events()).isEmpty();
			fixture.assertSummaryMatchesPublishedReviews(STAY);

			// 1,198 / 300 = 3.9933이라 평균 3.99
			service.updateReview(1002L, null, 1, 2002L);
			assertSummaryEventsRecorded();
			fixture.assertSummaryMatchesPublishedReviews(STAY);
		}

		@Test
		@DisplayName("이벤트를 남기지 못하면 작성·평점 변경·삭제와 집계도 함께 취소한다")
		void rollsBackWithFailedEvent() {
			failEventPublication();
			assertThatThrownBy(() -> create()).isInstanceOf(IllegalStateException.class);
			assertThat(reviewCount()).isZero();
			fixture.assertSummaryMatchesPublishedReviews(STAY);
			assertThat(events()).isEmpty();

			insertReview(201, STAY, 3, "PUBLISHED", NOW);
			recalculateSummary(STAY);
			assertThatThrownBy(() -> service.updateReview(201L, null, 5, 1201L))
				.isInstanceOf(IllegalStateException.class);
			assertThatThrownBy(() -> service.deleteReview(201L, 1201L)).isInstanceOf(IllegalStateException.class);

			assertStored(201, 3, "리뷰 201");
			assertThat(fixture.reviewStatus(201)).isEqualTo("PUBLISHED");
			fixture.assertSummaryMatchesPublishedReviews(STAY);
			assertThat(events()).isEmpty();
		}

		@Test
		@DisplayName("예약 상세의 can_write_review가 true면 바로 쓸 수 있고, 쓰면 false, 지우면 다시 true다")
		void matchesCanWriteReview() {
			fixture.insertReservation(502, GUEST, STAY, "CANCELLED", NOW);
			fixture.insertReservation(503, GUEST, OTHER_STAY, "CONFIRMED", NOW.plusSeconds(1));
			assertThat(canWriteReview(501)).isTrue();
			assertThat(canWriteReview(502)).isFalse();
			assertThat(canWriteReview(503)).isFalse();

			long id = create();
			assertThat(canWriteReview(501)).isFalse();

			service.deleteReview(id, GUEST);
			assertThat(canWriteReview(501)).isTrue();
			assertThat(create()).isPositive();
		}

		private boolean canWriteReview(long reservationId) {
			return reservationQueryService.getMyReservationDetail(fixture.reservationUid(reservationId), GUEST)
				.canWriteReview();
		}

		private long insertWishlist() {
			jdbc.update("INSERT INTO wishlist (id, name, member_id, status, created_at, updated_at) "
				+ "VALUES (701, '여행', ?, 'ACTIVE', NOW(6), NOW(6))", OTHER_GUEST);
			jdbc.update(
				"INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, created_at, updated_at) "
					+ "VALUES (801, 701, ?, NOW(6), NOW(6))",
				STAY);
			return 701L;
		}

		/** 숙소 상세, 검색 색인 문서, 최근 본 숙소, 위시리스트가 읽는 리뷰 수와 평균 */
		private void assertShownEverywhere(long wishlistId, int count, String average) {
			var detail = detailReader.read(STAY).reviewSummary();
			var document = documentBuilder.buildAccommodationDocument(fixture.accommodationUid(STAY));
			var viewed = accommodationReader.readWithAddressAndReviewSummaryByIdInAndStatusNot(
				List.of(STAY), AccommodationStatus.DELETED).getFirst();
			var saved = wishlistReader.readPublishedAccommodations(
				wishlistId, new CursorRequest.CursorPageRequest(20, null, null)).getContent().getFirst();

			List<AccommodationResponseDto.ReviewSummary> shown = List.of(
				new AccommodationResponseDto.ReviewSummary(detail.totalCount(), detail.averageRating()),
				new AccommodationResponseDto.ReviewSummary(document.reviewCount(),
					BigDecimal.valueOf(document.averageRating())),
				AccommodationResponseDto.ReviewSummary.of(viewed.totalReviewCount(), viewed.averageRating()),
				AccommodationResponseDto.ReviewSummary.of(saved.reviewCount(), saved.averageRating()));
			assertThat(shown).allSatisfy(summary -> {
				assertThat(summary.totalCount()).isEqualTo(count);
				assertThat(summary.averageRating()).isEqualByComparingTo(average);
			});
		}

		private void assertSummaryEventsRecorded() {
			assertThat(events()).containsExactlyInAnyOrder(
				"ACCOMMODATION_SEARCH_REFRESH_REQUESTED/" + fixture.accommodationUid(STAY),
				"ACCOMMODATION_DETAIL_CACHE_INVALIDATION_REQUESTED/" + STAY);
			assertThat(jdbc.queryForList("SELECT payload->>'$.payload.reason' FROM outbox "
				+ "WHERE event_type = 'ACCOMMODATION_DETAIL_CACHE_INVALIDATION_REQUESTED'", String.class))
				.containsExactly("REVIEW");
			clearEvents();
		}
	}

	/** 트랜잭션 프록시 안쪽의 스파이에 실패 설정(프록시에 걸면 트랜잭션 밖 호출로 거절됨) */
	private void failEventPublication() {
		AccommodationDetailCacheInvalidationPublisher target = AopTestUtils.getTargetObject(cacheInvalidation);
		willThrow(new IllegalStateException("outbox failure")).given(target).publish(any(), any());
	}

	private long create() {
		return service.createReview(STAY, 3, "좋은 숙소", GUEST);
	}

	private void moveTo(Instant now) {
		given(clock.instant()).willReturn(now);
		given(clock.getZone()).willReturn(ZoneOffset.UTC);
	}

	private void assertRejected(ThrowingCallable action, ErrorType expected) {
		assertThatThrownBy(action).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}

	private void assertStored(long id, int rating, String content) {
		assertThat(jdbc.queryForMap("SELECT rating, content FROM review WHERE id = ?", id))
			.containsEntry("rating", rating).containsEntry("content", content);
	}

	private long reviewCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM review", Long.class);
	}

	/** outbox에 남은 이벤트를 "종류/대상 ID"로 읽음 */
	private List<String> events() {
		return jdbc.queryForList("SELECT CONCAT(event_type, '/', aggregate_id) FROM outbox", String.class);
	}

	private void clearEvents() {
		jdbc.update("DELETE FROM outbox");
	}

	private ReviewResponseDto.ReviewInfos firstPage() {
		return page(STAY, null, 20, ReviewSortType.LATEST);
	}

	private ReviewResponseDto.ReviewInfos page(long accommodationId, String cursor, int size, ReviewSortType sort) {
		var request = new CursorRequest.ReviewCursorPageRequest(size, null, null, null);
		if (cursor != null) {
			var data = decoder.decode(cursor, ReviewCursorData.class);
			request = new CursorRequest.ReviewCursorPageRequest(size, data.id(), data.lastCreatedAt(),
				data.lastRating());
		}
		return ReviewResponseDto.ReviewInfos.from(service.getReviews(accommodationId, request, sort));
	}

	private List<Long> ids(ReviewResponseDto.ReviewInfos page) {
		return page.reviews().stream().map(ReviewResponseDto.ReviewInfo::id).toList();
	}

	/** 작성자가 저마다 다른 리뷰(회원 ID는 리뷰 ID + 1000) */
	private void insertReview(long id, long accommodationId, int rating, String status, Instant createdAt) {
		fixture.insertMember(id + 1000);
		jdbc.update(
			"INSERT INTO review (id, accommodation_id, member_id, rating, content, status, created_at, updated_at) "
				+ "VALUES (?, ?, ?, ?, ?, ?, ?, NOW(6))",
			id, accommodationId, id + 1000, rating, "리뷰 " + id, status,
			utc(createdAt));
	}

	private void insertImage(long id, long reviewId) {
		jdbc.update("INSERT INTO review_image (id, review_id, image_url, created_at, updated_at) "
			+ "VALUES (?, ?, ?, NOW(6), NOW(6))", id, reviewId, "https://cdn.example.com/" + id + ".png");
	}

	private void recalculateSummary(long accommodationId) {
		jdbc.update("DELETE FROM accommodation_review_summary WHERE accommodation_id = ?", accommodationId);
		jdbc.update("INSERT INTO accommodation_review_summary "
			+ "(accommodation_id, total_review_count, rating_sum, average_rating, updated_at) "
			+ "SELECT accommodation_id, COUNT(*), SUM(rating), ROUND(SUM(rating) / COUNT(*), 2), NOW(6) FROM review "
			+ "WHERE accommodation_id = ? AND status = 'PUBLISHED' GROUP BY accommodation_id", accommodationId);
	}
}
