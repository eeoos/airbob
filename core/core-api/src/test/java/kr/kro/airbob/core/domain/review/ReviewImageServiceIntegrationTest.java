package kr.kro.airbob.core.domain.review;

import static kr.kro.airbob.core.domain.review.ReviewTestFixture.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

@DisplayName("리뷰 이미지 명세 시나리오(MySQL)")
@SpringBootTest(properties = {"spring.cloud.aws.s3.enabled=false", "accommodation.detail-cache.enabled=false"})
@MockElasticsearchAndS3
@ActiveProfiles("test")
@Import(ReviewTestFixture.class)
class ReviewImageServiceIntegrationTest extends ContainerContextTest {

	private static final String CLOUDFRONT = "dummy_cloudfront.cloudfront.net/";

	/** 저장소에 있는 파일의 키 */
	private final Set<String> storedKeys = ConcurrentHashMap.newKeySet();

	@Autowired
	ReviewService reviewService;
	@Autowired
	ReviewImageService service;
	@Autowired
	ReviewTestFixture fixture;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	Clock clock;
	@MockitoBean
	S3StorageClient storage;
	@MockitoSpyBean
	ReviewImageWriter imageWriter;
	@MockitoSpyBean
	AccommodationDetailCacheInvalidationPublisher cacheInvalidation;

	private long reviewId;

	@BeforeEach
	void resetData() {
		given(clock.instant()).willReturn(NOW);
		given(clock.getZone()).willReturn(ZoneOffset.UTC);
		storedKeys.clear();
		willAnswer(invocation -> {
			storedKeys.add(invocation.getArgument(0));
			return null;
		}).given(storage).upload(any(), any(), any(), anyLong());
		willAnswer(invocation -> {
			storedKeys.remove(invocation.<String>getArgument(0));
			return null;
		}).given(storage).delete(any());
		fixture.reset();
		reviewId = reviewService.createReview(STAY, 3, "좋은 숙소", GUEST);
		jdbc.update("DELETE FROM outbox");
	}

	@Nested
	@DisplayName("업로드")
	class UploadTest {

		@Test
		@DisplayName("기존 이미지에 더하고 이번에 추가한 이미지만 돌려주며, 리뷰·집계·이벤트는 바꾸지 않는다")
		void addsToExistingImages() {
			long existing = service.uploadReviewImages(reviewId, images(1), GUEST).getFirst().id();
			Map<String, Object> review = jdbc.queryForMap("SELECT * FROM review WHERE id = ?", reviewId);

			List<StoredImage> uploaded = service.uploadReviewImages(reviewId, List.of(image("a.html"), image("b.png")),
				GUEST);

			assertThat(uploaded).hasSize(2).extracting(StoredImage::id).doesNotContain(existing);
			assertThat(shownImages()).hasSize(3).containsAll(uploaded)
				.isSortedAccordingTo(Comparator.comparing(StoredImage::id));
			assertThat(storedKeys).allMatch(key -> key.startsWith("reviews/" + reviewId + "/") && key.endsWith(".png"));
			assertStorageMatchesLinks(3);
			assertThat(jdbc.queryForMap("SELECT * FROM review WHERE id = ?", reviewId)).isEqualTo(review);
			fixture.assertSummaryMatchesPublishedReviews(STAY);
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class)).isZero();
		}

		@Test
		@DisplayName("10장까지 받고, 넘게 되는 요청은 409(I010)로 거절하며 파일을 하나도 올리지 않는다")
		void limitsImagesPerReview() {
			service.uploadReviewImages(reviewId, images(9), GUEST);
			assertRejected(() -> service.uploadReviewImages(reviewId, images(2), GUEST),
				ErrorType.IMAGE_LIMIT_EXCEEDED);
			service.uploadReviewImages(reviewId, images(1), GUEST);

			assertRejected(() -> service.uploadReviewImages(reviewId, images(1), GUEST),
				ErrorType.IMAGE_LIMIT_EXCEEDED);

			assertStorageMatchesLinks(10);
			then(storage).should(times(10)).upload(any(), any(), any(), anyLong());
		}

		@Test
		@DisplayName("9장인 리뷰에 동시에 한 장씩 올리면 하나만 성공하고 하나는 409(I010)이며 그 파일은 지운다")
		void limitsImagesOfConcurrentUploads() throws Exception {
			service.uploadReviewImages(reviewId, images(9), GUEST);
			CyclicBarrier bothTransferring = new CyclicBarrier(2);
			onEachUpload(() -> await(bothTransferring));

			assertThat(runConcurrently(List.of(this::uploadOne, this::uploadOne)))
				.containsExactlyInAnyOrder("uploaded", "I010");

			assertStorageMatchesLinks(10);
		}

		private void await(CyclicBarrier barrier) {
			try {
				barrier.await(10, TimeUnit.SECONDS);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}

		@Test
		@DisplayName("동시에 올린 사진은 모두 남는다")
		void keepsImagesOfConcurrentUploads() throws Exception {
			assertThat(runConcurrently(List.of(this::uploadOne, this::uploadOne, this::uploadOne)))
				.containsOnly("uploaded");

			assertStorageMatchesLinks(3);
		}

		private String uploadOne() {
			service.uploadReviewImages(reviewId, images(1), GUEST);
			return "uploaded";
		}

		@Test
		@DisplayName("파일을 보내는 동안에는 트랜잭션을 열어 두지 않는다")
		void transfersOutsideTransaction() {
			List<Boolean> transactionActive = new ArrayList<>();
			onEachUpload(() -> transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive()));

			service.uploadReviewImages(reviewId, images(2), GUEST);

			assertThat(transactionActive).containsExactly(false, false);
		}

		@Test
		@DisplayName("두 번째 파일이 저장된 뒤 저장소 응답을 잃어도 이번에 올린 파일을 모두 지우고 이미지를 하나도 연결하지 않는다")
		void removesUploadedFilesWhenLaterUploadFails() {
			service.uploadReviewImages(reviewId, images(1), GUEST);
			AtomicInteger uploads = new AtomicInteger();
			willAnswer(invocation -> {
				storedKeys.add(invocation.getArgument(0));
				if (uploads.incrementAndGet() == 2) {
					throw new IllegalStateException("storage failure");
				}
				return null;
			}).given(storage).upload(any(), any(), any(), anyLong());

			assertThatThrownBy(() -> service.uploadReviewImages(reviewId, images(3), GUEST))
				.isInstanceOf(IllegalStateException.class).hasMessage("storage failure");

			assertStorageMatchesLinks(1);
		}

		@Test
		@DisplayName("파일을 모두 올린 뒤 이미지를 저장하지 못하면 이번에 올린 파일만 지운다")
		void removesUploadedFilesWhenSavingFails() {
			service.uploadReviewImages(reviewId, images(1), GUEST);
			willAnswer(invocation -> {
				invocation.callRealMethod();
				throw new IllegalStateException("database failure");
			}).given(imageWriter).addAll(any(), any());

			assertThatThrownBy(() -> service.uploadReviewImages(reviewId, images(2), GUEST))
				.isInstanceOf(IllegalStateException.class).hasMessage("database failure");

			assertStorageMatchesLinks(1);
		}

		@Test
		@DisplayName("이미지가 커밋됐는데 DB 응답만 잃으면 요청은 실패하지만 연결된 파일은 지우지 않는다")
		void keepsFilesWhenTheCommitResponseIsLost() {
			willAnswer(invocation -> {
				Object saved = invocation.callRealMethod();
				commitAndKillConnection();
				return saved;
			}).given(imageWriter).addAll(any(), any());

			assertThatThrownBy(() -> service.uploadReviewImages(reviewId, images(2), GUEST))
				.isInstanceOf(DataAccessException.class);

			assertStorageMatchesLinks(2);
		}

		/** 지금 트랜잭션의 DB 연결에서 먼저 커밋하고 그 연결을 끊어, 이어지는 커밋 호출을 실패시킴 */
		private void commitAndKillConnection() {
			Long connectionId = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
			jdbc.execute((ConnectionCallback<Void>)connection -> {
				connection.commit();
				return null;
			});
			CompletableFuture.runAsync(() -> jdbc.execute("KILL " + connectionId))
				.orTimeout(10, TimeUnit.SECONDS).join();
		}

		@Test
		@DisplayName("파일을 보내는 사이에 리뷰가 삭제되면 404(V001)이고 이미지와 파일을 남기지 않는다")
		void rejectsWhenTheReviewIsDeletedDuringTransfer() {
			onEachUpload(() -> deleteReviewInAnotherThread());

			assertRejected(() -> service.uploadReviewImages(reviewId, images(1), GUEST), ErrorType.REVIEW_NOT_FOUND);

			assertThat(fixture.reviewStatus(reviewId)).isEqualTo("DELETE");
			assertStorageMatchesLinks(0);
		}

		private void deleteReviewInAnotherThread() {
			CompletableFuture.runAsync(() -> reviewService.deleteReview(reviewId, GUEST))
				.orTimeout(10, TimeUnit.SECONDS).join();
		}

		@Test
		@DisplayName("삭제된 본인 리뷰에는 파일을 보내기 전에 404(V001)로 거절한다")
		void rejectsDeletedReview() {
			jdbc.update("UPDATE review SET status = 'DELETE'");

			assertRejected(() -> service.uploadReviewImages(reviewId, images(1), GUEST), ErrorType.REVIEW_NOT_FOUND);
			assertStorageMatchesLinks(0);
			then(storage).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("이미지 삭제")
	class DeleteImageTest {

		@Test
		@DisplayName("그 이미지의 연결과 파일만 지우고 리뷰·집계·이벤트는 바꾸지 않으며, 다시 지우면 404(I004)다")
		void removesOnlyTheImage() {
			List<StoredImage> uploaded = service.uploadReviewImages(reviewId, images(2), GUEST);
			Map<String, Object> review = jdbc.queryForMap("SELECT * FROM review WHERE id = ?", reviewId);

			service.deleteReviewImage(reviewId, uploaded.getFirst().id(), GUEST);

			assertThat(shownImages()).containsExactly(uploaded.getLast());
			assertStorageMatchesLinks(1);
			assertThat(jdbc.queryForMap("SELECT * FROM review WHERE id = ?", reviewId)).isEqualTo(review);
			fixture.assertSummaryMatchesPublishedReviews(STAY);
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class)).isZero();
			assertRejected(() -> service.deleteReviewImage(reviewId, uploaded.getFirst().id(), GUEST),
				ErrorType.IMAGE_NOT_FOUND);
		}

		@RepeatedTest(5)
		@DisplayName("같은 이미지를 동시에 지우면 하나는 성공하고 하나는 404(I004)다")
		void deletesOnce() throws Exception {
			long imageId = service.uploadReviewImages(reviewId, images(1), GUEST).getFirst().id();

			assertThat(runConcurrently(Collections.nCopies(2, () -> {
				service.deleteReviewImage(reviewId, imageId, GUEST);
				return "deleted";
			}))).containsExactlyInAnyOrder("deleted", "I004");

			assertStorageMatchesLinks(0);
		}

		@Test
		@DisplayName("이미지 삭제가 저장되지 않으면 파일도 남긴다")
		void keepsTheFileWhenDeletionRollsBack() {
			long imageId = service.uploadReviewImages(reviewId, images(1), GUEST).getFirst().id();
			willAnswer(invocation -> {
				invocation.callRealMethod();
				throw new IllegalStateException("database failure");
			}).given(imageWriter).delete(any());

			assertThatThrownBy(() -> service.deleteReviewImage(reviewId, imageId, GUEST))
				.isInstanceOf(IllegalStateException.class);

			assertStorageMatchesLinks(1);
		}

		@Test
		@DisplayName("파일은 삭제가 커밋된 뒤 트랜잭션 밖에서 지우고, 저장소가 실패해도 연결을 지웠으면 성공한다")
		void succeedsWhenTheStorageFails() {
			long imageId = service.uploadReviewImages(reviewId, images(1), GUEST).getFirst().id();
			List<Boolean> transactionActive = new ArrayList<>();
			willAnswer(invocation -> {
				transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
				throw new IllegalStateException("storage failure");
			}).given(storage).delete(any());

			service.deleteReviewImage(reviewId, imageId, GUEST);

			assertThat(transactionActive).containsExactly(false);
			assertThat(shownImages()).isEmpty();
		}

		@Test
		@DisplayName("본인 리뷰 경로에 남의 이미지나 없는 이미지는 404(I004), 본인의 다른 리뷰 이미지는 400(C009)이다")
		void distinguishesOthersImagesFromOwnImagesOfAnotherReview() {
			fixture.insertReservation(502, GUEST, OTHER_STAY, "CONFIRMED", NOW);
			fixture.insertReservation(503, OTHER_GUEST, STAY, "CONFIRMED", NOW);
			long ownOtherReview = reviewService.createReview(OTHER_STAY, 4, "다른 숙소", GUEST);
			long othersReview = reviewService.createReview(STAY, 4, "다른 회원", OTHER_GUEST);
			long ownOtherImage = service.uploadReviewImages(ownOtherReview, images(1), GUEST).getFirst().id();
			long othersImage = service.uploadReviewImages(othersReview, images(1), OTHER_GUEST).getFirst().id();

			for (long imageId : List.of(othersImage, 999_999L, 0L, -1L)) {
				assertRejected(() -> service.deleteReviewImage(reviewId, imageId, GUEST), ErrorType.IMAGE_NOT_FOUND);
			}
			assertRejected(() -> service.deleteReviewImage(reviewId, ownOtherImage, GUEST), ErrorType.INVALID_INPUT);
			assertStorageMatchesLinks(2);
		}

		@Test
		@DisplayName("남의 리뷰와 숙소 호스트의 요청, 없는 리뷰 경로는 이미지가 있든 없든 404(V001)다")
		void checksTheReviewBeforeTheImage() {
			long imageId = service.uploadReviewImages(reviewId, images(1), GUEST).getFirst().id();

			for (long requester : List.of(OTHER_GUEST, HOST)) {
				for (long image : List.of(imageId, 999_999L)) {
					assertRejected(() -> service.deleteReviewImage(reviewId, image, requester),
						ErrorType.REVIEW_NOT_FOUND);
				}
				assertRejected(() -> service.uploadReviewImages(reviewId, images(1), requester),
					ErrorType.REVIEW_NOT_FOUND);
			}
			assertRejected(() -> service.deleteReviewImage(reviewId + 100, imageId, GUEST), ErrorType.REVIEW_NOT_FOUND);
			assertStorageMatchesLinks(1);
		}
	}

	@Nested
	@DisplayName("리뷰 삭제")
	class DeleteReviewTest {

		@Test
		@DisplayName("리뷰를 지우면 그 리뷰의 이미지와 파일을 모두 지우고, 이어진 이미지 삭제는 404(V001)다")
		void removesItsImages() {
			fixture.insertReservation(502, OTHER_GUEST, STAY, "CONFIRMED", NOW);
			long othersReview = reviewService.createReview(STAY, 4, "다른 회원", OTHER_GUEST);
			List<StoredImage> others = service.uploadReviewImages(othersReview, images(1), OTHER_GUEST);
			long imageId = service.uploadReviewImages(reviewId, images(2), GUEST).getFirst().id();

			reviewService.deleteReview(reviewId, GUEST);

			assertThat(shownImages()).isEqualTo(others);
			assertStorageMatchesLinks(1);
			assertRejected(() -> service.deleteReviewImage(reviewId, imageId, GUEST), ErrorType.REVIEW_NOT_FOUND);
		}

		@Test
		@DisplayName("리뷰 이미지 파일은 리뷰 삭제가 커밋된 뒤 트랜잭션 밖에서 하나씩 지운다")
		void deletesFilesAfterCommit() {
			service.uploadReviewImages(reviewId, images(2), GUEST);
			List<Boolean> transactionActive = new ArrayList<>();
			willAnswer(invocation -> {
				transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
				storedKeys.remove(invocation.<String>getArgument(0));
				return null;
			}).given(storage).delete(any());

			reviewService.deleteReview(reviewId, GUEST);

			assertThat(transactionActive).containsExactly(false, false);
			assertStorageMatchesLinks(0);
		}

		@Test
		@DisplayName("리뷰 삭제가 저장되지 않으면 이미지와 파일도 남긴다")
		void keepsImagesWhenDeletionRollsBack() {
			service.uploadReviewImages(reviewId, images(2), GUEST);
			failEventPublication();

			assertThatThrownBy(() -> reviewService.deleteReview(reviewId, GUEST))
				.isInstanceOf(IllegalStateException.class);

			assertThat(fixture.reviewStatus(reviewId)).isEqualTo("PUBLISHED");
			assertStorageMatchesLinks(2);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {"UNPUBLISHED", "DELETED"})
	@DisplayName("숙소가 게시 중단·삭제여도 본인 리뷰의 이미지를 올리고 지울 수 있다")
	void changesImagesAfterTheStayIsWithdrawn(String status) {
		fixture.changeAccommodationStatus(STAY, status);

		long imageId = service.uploadReviewImages(reviewId, images(2), GUEST).getFirst().id();
		service.deleteReviewImage(reviewId, imageId, GUEST);

		assertStorageMatchesLinks(1);
	}

	/** 트랜잭션 프록시 안쪽의 스파이에 실패 설정(프록시에 걸면 트랜잭션 밖 호출로 거절됨) */
	private void failEventPublication() {
		AccommodationDetailCacheInvalidationPublisher target = AopTestUtils.getTargetObject(cacheInvalidation);
		willThrow(new IllegalStateException("outbox failure")).given(target).publish(any(), any());
	}

	private static MultipartFile image(String fileName) {
		return new MockMultipartFile("images", fileName, "image/png",
			new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1});
	}

	private static List<MultipartFile> images(int count) {
		return IntStream.range(0, count).mapToObj(index -> image("review-" + index + ".png")).toList();
	}

	/** 업로드마다 동작을 실행한 뒤 파일 저장, 동작이 실패하면 저장하지 않음 */
	private void onEachUpload(Runnable action) {
		willAnswer(invocation -> {
			action.run();
			storedKeys.add(invocation.getArgument(0));
			return null;
		}).given(storage).upload(any(), any(), any(), anyLong());
	}

	/** 게시 숙소의 목록에 보이는 모든 이미지 */
	private List<StoredImage> shownImages() {
		return reviewService.getReviews(STAY, new CursorRequest.ReviewCursorPageRequest(20, null, null, null),
			ReviewSortType.LATEST).reviews().stream().flatMap(review -> review.images().stream()).toList();
	}

	/** DB에 연결된 이미지와 저장소의 파일이 정확히 같은지 단언 */
	private void assertStorageMatchesLinks(int count) {
		List<String> linkedKeys = jdbc.queryForList("SELECT image_url FROM review_image", String.class).stream()
			.map(url -> url.substring(CLOUDFRONT.length()))
			.toList();
		assertThat(linkedKeys).hasSize(count);
		assertThat(storedKeys).containsExactlyInAnyOrderElementsOf(linkedKeys);
	}

	private void assertRejected(ThrowingCallable action, ErrorType expected) {
		assertThatThrownBy(action).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}
}
