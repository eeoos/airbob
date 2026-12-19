package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import jakarta.persistence.EntityManager;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.SharedContainers;

@DisplayName("숙소 이미지 명세 시나리오(MySQL)")
@SpringBootTest(properties = {"spring.cloud.aws.s3.enabled=false", "accommodation.detail-cache.enabled=false"})
@MockElasticsearchAndS3
@ActiveProfiles("test")
class AccommodationImageServiceIntegrationTest extends ContainerContextTest {

	private static final String CLOUDFRONT = "https://images.airbob.test/";
	private static final String OK = "ok";

	/** 저장소에 있는 파일의 키 */
	private final Set<String> storedKeys = ConcurrentHashMap.newKeySet();

	@Autowired
	AccommodationImageService service;
	@Autowired
	AccommodationCommandService commandService;
	@Autowired
	AccommodationRepository accommodationRepository;
	@Autowired
	MemberRepository memberRepository;
	@Autowired
	PlatformTransactionManager transactionManager;
	@Autowired
	EntityManager entityManager;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	S3StorageClient storage;
	@MockitoSpyBean
	AccommodationImageWriter imageWriter;
	@MockitoSpyBean
	AccommodationReader accommodationReader;
	@MockitoSpyBean
	AccommodationWriter accommodationWriter;

	private long host;
	private long outboxBaseline;

	@BeforeEach
	void resetStorage() {
		storedKeys.clear();
		willAnswer(invocation -> {
			storedKeys.add(invocation.getArgument(0));
			return null;
		}).given(storage).upload(any(), any(), any(), anyLong());
		willAnswer(invocation -> {
			storedKeys.remove(invocation.<String>getArgument(0));
			return null;
		}).given(storage).delete(any());
		host = createMember();
		outboxBaseline = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM outbox", Long.class);
	}

	@Nested
	@DisplayName("업로드")
	class UploadTest {

		@Test
		@DisplayName("기존 이미지에 더하고 이번에 추가한 이미지만 보낸 순서대로 돌려주며, 대표 이미지와 이력은 그대로다")
		void addsToExistingImagesInPartOrder() {
			long id = accommodation("DRAFT");
			long existing = existingImages(id, 1).getFirst();
			String thumbnail = thumbnail(id);
			int histories = histories(id);

			List<StoredImage> uploaded = service.uploadImages(id,
				List.of(image("a.html"), image("b.png"), image("c.png")), host);

			assertThat(uploaded).hasSize(3).extracting(StoredImage::id).isSorted().doesNotContain(existing);
			assertThat(imageIds(id)).hasSize(4).containsAll(uploaded.stream().map(StoredImage::id).toList());
			assertThat(thumbnail(id)).isEqualTo(thumbnail);
			assertThat(histories(id)).isEqualTo(histories);
			assertThat(storedKeys).allMatch(key -> key.startsWith("accommodationInfos/" + id + "/")
				&& key.endsWith(".png"));
			assertStorageMatchesLinks(id, 4);
		}

		@ParameterizedTest
		@ValueSource(strings = {"DRAFT", "UNPUBLISHED"})
		@DisplayName("게시되지 않은 숙소의 첫 사진은 대표 이미지가 되고 이력을 남기지만, 검색 갱신과 상세 캐시 비우기는 남기지 않는다")
		void recordsThumbnailChangeWithoutEventsWhenNotPublished(String status) {
			long id = accommodation(status);
			int histories = histories(id);

			List<StoredImage> uploaded = service.uploadImages(id, images(2), host);

			assertThat(thumbnail(id)).isEqualTo(uploaded.getFirst().imageUrl());
			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(currentHistory(id)).containsEntry("change_type", "UPDATE")
				.containsEntry("thumbnail_url", uploaded.getFirst().imageUrl());
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
		}

		@Test
		@DisplayName("게시 숙소에 대표가 아닌 사진을 더하면 상세 캐시만 비우고 검색 갱신은 요청하지 않는다")
		void invalidatesOnlyTheCacheForNonThumbnailImages() {
			long id = accommodation("PUBLISHED");
			existingImages(id, 1);

			service.uploadImages(id, images(1), host);

			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isOne();
		}

		@Test
		@DisplayName("원래 이름이 같은 두 파일을 차례로 올리면 서로 다른 저장 키로 남고 앞 파일은 덮어쓰거나 지우지 않는다")
		void keepsBothFilesWithTheSameOriginalName() {
			long id = accommodation("DRAFT");

			StoredImage first = service.uploadImages(id, List.of(image("room.png")), host).getFirst();
			StoredImage second = service.uploadImages(id, List.of(image("room.png")), host).getFirst();

			assertThat(second.imageUrl()).isNotEqualTo(first.imageUrl());
			String firstKey = first.imageUrl().substring(CLOUDFRONT.length());
			then(storage).should(times(1)).upload(eq(firstKey), any(), any(), anyLong());
			then(storage).should(never()).delete(firstKey);
			assertStorageMatchesLinks(id, 2);
		}

		@Test
		@DisplayName("30장을 넘게 되는 업로드는 409(I010)로 거절하고 파일을 하나도 올리지 않으며, 30장까지는 받는다")
		void limitsImagesPerAccommodation() {
			long id = accommodation("DRAFT");
			existingImages(id, 29);

			assertRejected(() -> service.uploadImages(id, images(2), host), ErrorType.IMAGE_LIMIT_EXCEEDED);
			then(storage).should(never()).upload(any(), any(), any(), anyLong());
			service.uploadImages(id, images(1), host);

			assertThat(imageIds(id)).hasSize(30);
			assertStorageMatchesLinks(id, 30);
		}

		@Test
		@DisplayName("29장인 숙소에 동시에 한 장씩 올리면 하나만 성공하고 하나는 409(I010)이며 그 파일은 지운다")
		void limitsImagesOfConcurrentUploads() throws Exception {
			long id = accommodation("DRAFT");
			existingImages(id, 29);
			CyclicBarrier bothTransferring = new CyclicBarrier(2);
			onEachUpload(() -> awaitBoth(bothTransferring));

			assertThat(runConcurrently(List.of(() -> uploadOne(id), () -> uploadOne(id))))
				.containsExactlyInAnyOrder(OK, "I010");

			assertStorageMatchesLinks(id, 30);
		}

		@Test
		@DisplayName("사진이 없는 게시 숙소에 동시에 올린 두 업로드는 모두 성공하고, 대표는 ID가 작은 이미지이며 대표가 바뀐 한 번만 이력과 검색 갱신을 남긴다")
		void keepsImagesOfConcurrentFirstUploads() throws Exception {
			long id = accommodation("PUBLISHED");
			CyclicBarrier bothTransferring = new CyclicBarrier(2);
			onEachUpload(() -> awaitBoth(bothTransferring));

			assertThat(runConcurrently(List.of(() -> uploadOne(id), () -> uploadOne(id)))).containsOnly(OK);

			assertThat(imageIds(id)).hasSize(2);
			assertThat(thumbnail(id)).isEqualTo(imageUrl(imageIds(id).getFirst()));
			assertThat(status(id)).isEqualTo("PUBLISHED");
			assertStorageMatchesLinks(id, 2);
			assertThat(histories(id)).isOne();
			assertThat(searchEvents(id)).isOne();
			assertThat(cacheEvents(id)).isEqualTo(2);
		}

		@Test
		@DisplayName("파일을 보내는 동안에는 트랜잭션을 열어 두지 않는다")
		void transfersOutsideTransaction() {
			long id = accommodation("DRAFT");
			List<Boolean> transactionActive = new ArrayList<>();
			onEachUpload(() -> transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive()));

			service.uploadImages(id, images(2), host);

			assertThat(transactionActive).containsExactly(false, false);
		}

		@Test
		@DisplayName("두 번째 파일에서 저장소가 실패하면 이번에 올린 파일만 지우고 이미지를 하나도 붙이지 않는다")
		void removesUploadedFilesWhenLaterUploadFails() {
			long id = accommodation("DRAFT");
			existingImages(id, 1);
			AtomicInteger uploads = new AtomicInteger();
			willAnswer(invocation -> {
				storedKeys.add(invocation.getArgument(0));
				if (uploads.incrementAndGet() == 2) {
					throw new IllegalStateException("storage failure");
				}
				return null;
			}).given(storage).upload(any(), any(), any(), anyLong());

			assertThatThrownBy(() -> service.uploadImages(id, images(3), host))
				.isInstanceOf(IllegalStateException.class).hasMessage("storage failure");

			assertStorageMatchesLinks(id, 1);
		}

		@Test
		@DisplayName("파일을 모두 올린 뒤 이미지 저장이 되돌려지면 이번에 올린 파일만 지운다")
		void removesUploadedFilesWhenSavingFails() {
			long id = accommodation("DRAFT");
			existingImages(id, 1);
			willAnswer(invocation -> {
				invocation.callRealMethod();
				throw new IllegalStateException("database failure");
			}).given(imageWriter).addAll(any(), any());

			assertThatThrownBy(() -> service.uploadImages(id, images(2), host))
				.isInstanceOf(IllegalStateException.class).hasMessage("database failure");

			assertStorageMatchesLinks(id, 1);
		}

		@Test
		@DisplayName("대표 이미지 변경이 커밋 직전 DB 반영에서 거절되면 이미지를 붙이지 않고 이번에 올린 파일을 지운다")
		void removesUploadedFilesWhenTheThumbnailUpdateFails() {
			long id = accommodation("DRAFT");
			jdbc.execute("""
				CREATE TRIGGER accommodation_image_reject_thumbnail BEFORE UPDATE ON accommodation FOR EACH ROW
				BEGIN
					IF NOT (NEW.thumbnail_url <=> OLD.thumbnail_url) THEN
						SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced thumbnail failure';
					END IF;
				END
				""");
			try {
				assertThatThrownBy(() -> service.uploadImages(id, images(2), host))
					.isInstanceOf(DataAccessException.class);
			} finally {
				jdbc.execute("DROP TRIGGER IF EXISTS accommodation_image_reject_thumbnail");
			}

			assertThat(thumbnail(id)).isNull();
			assertStorageMatchesLinks(id, 0);
		}

		@Test
		@DisplayName("이미지가 커밋됐는데 DB 응답만 잃으면 요청은 실패하지만 연결된 파일은 지우지 않는다")
		void keepsFilesWhenTheCommitResponseIsLost() {
			long id = accommodation("DRAFT");
			willAnswer(invocation -> {
				invocation.callRealMethod();
				commitAndKillConnection();
				return null;
			}).given(AopTestUtils.<AccommodationWriter>getTargetObject(accommodationWriter)).flush();

			assertThatThrownBy(() -> service.uploadImages(id, images(2), host))
				.isInstanceOf(DataAccessException.class);

			assertThat(thumbnail(id)).isEqualTo(imageUrl(imageIds(id).getFirst()));
			assertStorageMatchesLinks(id, 2);
		}

		@Test
		@DisplayName("파일을 보내는 사이에 숙소가 삭제되면 404(A001)이고 이미지와 파일을 남기지 않으며 숙소는 DELETED다")
		void rejectsWhenTheAccommodationIsDeletedDuringTransfer() {
			long id = accommodation("PUBLISHED");
			existingImages(id, 1);
			AtomicBoolean once = new AtomicBoolean();
			onEachUpload(() -> {
				if (once.compareAndSet(false, true)) {
					CompletableFuture.runAsync(() -> commandService.deleteAccommodation(id, host))
						.orTimeout(10, TimeUnit.SECONDS).join();
				}
			});

			assertRejected(() -> service.uploadImages(id, images(1), host), ErrorType.ACCOMMODATION_NOT_FOUND);

			assertThat(status(id)).isEqualTo("DELETED");
			assertStorageMatchesLinks(id, 1);
		}

		@Test
		@DisplayName("남의 숙소와 삭제된 숙소에는 파일을 보내기 전에 404(A001)로 거절한다")
		void rejectsBeforeTransferWhenNotOwned() {
			long id = accommodation("DRAFT");
			long deleted = accommodation("DELETED");

			assertRejected(() -> service.uploadImages(id, images(1), createMember()),
				ErrorType.ACCOMMODATION_NOT_FOUND);
			assertRejected(() -> service.uploadImages(deleted, images(1), host), ErrorType.ACCOMMODATION_NOT_FOUND);

			then(storage).shouldHaveNoInteractions();
		}

		private String uploadOne(long id) {
			service.uploadImages(id, images(1), host);
			return OK;
		}
	}

	@Nested
	@DisplayName("삭제")
	class DeleteTest {

		@Test
		@DisplayName("대표가 아닌 이미지를 지우면 그 연결과 파일만 지우고, 게시 숙소면 상세 캐시만 비우며 다시 지우면 404(I004)다")
		void removesOnlyTheImage() {
			long id = accommodation("PUBLISHED");
			List<Long> images = existingImages(id, 3);
			String thumbnail = thumbnail(id);
			int histories = histories(id);

			service.deleteImage(id, images.get(1), host);

			assertThat(imageIds(id)).containsExactly(images.get(0), images.get(2));
			assertStorageMatchesLinks(id, 2);
			assertThat(thumbnail(id)).isEqualTo(thumbnail);
			assertThat(histories(id)).isEqualTo(histories);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isOne();
			assertRejected(() -> service.deleteImage(id, images.get(1), host), ErrorType.IMAGE_NOT_FOUND);
		}

		@Test
		@DisplayName("게시 숙소의 대표 이미지를 지우면 남은 것 중 가장 작은 ID가 대표가 되고, 이력과 검색 갱신·상세 캐시 비우기를 남긴다")
		void replacesTheThumbnail() {
			long id = accommodation("PUBLISHED");
			List<Long> images = existingImages(id, 3);
			int histories = histories(id);

			service.deleteImage(id, images.getFirst(), host);

			assertThat(thumbnail(id)).isEqualTo(imageUrl(images.get(1)));
			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(currentHistory(id)).containsEntry("change_type", "UPDATE")
				.containsEntry("thumbnail_url", imageUrl(images.get(1)));
			assertThat(searchEvents(id)).isOne();
			assertThat(cacheEvents(id)).isOne();
		}

		@Test
		@DisplayName("게시되지 않은 숙소의 마지막 이미지를 지우면 대표 이미지는 null이고 검색 갱신·상세 캐시 비우기를 남기지 않는다")
		void clearsTheThumbnailOfUnpublishedAccommodation() {
			long id = accommodation("DRAFT");
			long image = existingImages(id, 1).getFirst();

			service.deleteImage(id, image, host);

			assertThat(thumbnail(id)).isNull();
			assertThat(imageIds(id)).isEmpty();
			assertThat(currentHistory(id)).containsEntry("change_type", "UPDATE").containsEntry("thumbnail_url", null);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
		}

		@Test
		@DisplayName("게시 숙소의 마지막 이미지는 409(A013)로 거절하고 이미지·파일·게시 상태를 그대로 둔다")
		void keepsTheLastImageOfPublishedAccommodation() {
			long id = accommodation("PUBLISHED");
			long image = existingImages(id, 1).getFirst();

			assertRejected(() -> service.deleteImage(id, image, host),
				ErrorType.ACCOMMODATION_LAST_IMAGE_DELETION_DENIED);

			assertThat(status(id)).isEqualTo("PUBLISHED");
			assertStorageMatchesLinks(id, 1);
		}

		@Test
		@DisplayName("남의 숙소 경로는 그 숙소의 이미지가 있든 없든 404(A001)이고 이미지는 그대로다")
		void checksTheAccommodationBeforeTheImage() {
			long othersAccommodation = accommodation("DRAFT", createMember());
			long othersImage = existingImages(othersAccommodation, 1).getFirst();

			assertRejected(() -> service.deleteImage(othersAccommodation, othersImage, host),
				ErrorType.ACCOMMODATION_NOT_FOUND);
			assertRejected(() -> service.deleteImage(othersAccommodation, 999_999_999L, host),
				ErrorType.ACCOMMODATION_NOT_FOUND);

			assertStorageMatchesLinks(othersAccommodation, 1);
		}

		@Test
		@DisplayName("본인 숙소 경로에 없는 이미지와 남의 숙소 이미지는 404(I004), 본인의 다른 숙소 이미지는 400(C009)이다")
		void distinguishesOthersImagesFromOwnImagesOfAnotherAccommodation() {
			long id = accommodation("DRAFT");
			long ownOther = accommodation("DRAFT");
			long ownOtherImage = existingImages(ownOther, 1).getFirst();
			long othersImage = existingImages(accommodation("DRAFT", createMember()), 1).getFirst();

			for (long imageId : List.of(othersImage, 999_999_999L, 0L, -1L)) {
				assertRejected(() -> service.deleteImage(id, imageId, host), ErrorType.IMAGE_NOT_FOUND);
			}
			assertRejected(() -> service.deleteImage(id, ownOtherImage, host), ErrorType.INVALID_INPUT);

			assertThat(imageIds(ownOther)).containsExactly(ownOtherImage);
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_image WHERE id = ?", Integer.class,
				othersImage)).isOne();
		}

		@Test
		@DisplayName("파일은 삭제가 커밋된 뒤 트랜잭션 밖에서 지우고, 저장소가 실패해도 삭제는 성공한다")
		void deletesTheFileAfterCommit() {
			long id = accommodation("DRAFT");
			List<Long> images = existingImages(id, 2);
			List<Boolean> transactionActive = new ArrayList<>();
			willAnswer(invocation -> {
				transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
				throw new IllegalStateException("storage failure");
			}).given(storage).delete(any());

			service.deleteImage(id, images.getLast(), host);

			assertThat(transactionActive).containsExactly(false);
			assertThat(imageIds(id)).containsExactly(images.getFirst());
		}

		@Test
		@DisplayName("숙소를 지워도(논리 삭제) 이미지 행과 파일은 그대로 남는다")
		void keepsImagesOfDeletedAccommodation() {
			long id = accommodation("PUBLISHED");
			List<Long> images = existingImages(id, 2);

			commandService.deleteAccommodation(id, host);

			assertThat(status(id)).isEqualTo("DELETED");
			assertThat(imageIds(id)).isEqualTo(images);
			assertStorageMatchesLinks(id, 2);
			then(storage).should(never()).delete(any());
		}

		@Test
		@DisplayName("이미지 삭제가 되돌려지면 연결과 파일을 모두 남긴다")
		void keepsTheFileWhenDeletionRollsBack() {
			long id = accommodation("DRAFT");
			long image = existingImages(id, 1).getFirst();
			willAnswer(invocation -> {
				invocation.callRealMethod();
				throw new IllegalStateException("database failure");
			}).given(imageWriter).delete(any());

			assertThatThrownBy(() -> service.deleteImage(id, image, host)).isInstanceOf(IllegalStateException.class);

			assertStorageMatchesLinks(id, 1);
		}

		@Test
		@DisplayName("삭제가 커밋됐는지 모르는 실패에서는 파일을 지우지 않는다")
		void keepsTheFileWhenTheCommitResponseIsLost() {
			long id = accommodation("DRAFT");
			List<Long> images = existingImages(id, 2);
			String deletedKey = imageUrl(images.getLast()).substring(CLOUDFRONT.length());
			willAnswer(invocation -> {
				invocation.callRealMethod();
				entityManager.flush();
				commitAndKillConnection();
				return null;
			}).given(imageWriter).delete(any());

			assertThatThrownBy(() -> service.deleteImage(id, images.getLast(), host))
				.isInstanceOf(DataAccessException.class);

			assertThat(imageIds(id)).containsExactly(images.getFirst());
			assertThat(storedKeys).contains(deletedKey);
		}
	}

	@Nested
	@DisplayName("같은 숙소의 다른 변경과 겹침")
	class OverlapTest {

		@Test
		@DisplayName("같은 이미지 삭제 둘이 겹치면 하나는 성공하고 하나는 404(I004)다")
		void deletesTheSameImageOnce() throws Exception {
			long id = accommodation("PUBLISHED");
			long image = existingImages(id, 2).getFirst();

			assertThat(overlap(() -> deleteImage(id, image), () -> deleteImage(id, image)))
				.containsExactly(OK, "I004");

			assertThat(imageIds(id)).hasSize(1);
		}

		@Test
		@DisplayName("대표 이미지와 다음 이미지를 겹쳐 지워도 둘 다 성공하고 대표는 남은 이미지다")
		void keepsTheThumbnailOnARemainingImage() throws Exception {
			for (boolean thumbnailFirst : List.of(true, false)) {
				long id = accommodation("PUBLISHED");
				List<Long> images = existingImages(id, 3);
				Callable<String> deleteThumbnail = () -> deleteImage(id, images.get(0));
				Callable<String> deleteNext = () -> deleteImage(id, images.get(1));

				assertThat(thumbnailFirst ? overlap(deleteThumbnail, deleteNext) : overlap(deleteNext, deleteThumbnail))
					.containsOnly(OK);

				assertThat(imageIds(id)).containsExactly(images.get(2));
				assertThat(thumbnail(id)).isEqualTo(imageUrl(images.get(2)));
			}
		}

		@Test
		@DisplayName("게시 숙소의 남은 두 이미지를 겹쳐 지우면 뒤의 요청은 409(A013)이고 한 장이 남는다")
		void keepsOneImageOfPublishedAccommodation() throws Exception {
			long id = accommodation("PUBLISHED");
			List<Long> images = existingImages(id, 2);

			assertThat(overlap(() -> deleteImage(id, images.get(0)), () -> deleteImage(id, images.get(1))))
				.containsExactly(OK, "A013");

			assertThat(imageIds(id)).containsExactly(images.get(1));
			assertThat(thumbnail(id)).isEqualTo(imageUrl(images.get(1)));
		}

		@Test
		@DisplayName("대표 이미지 삭제와 업로드가 겹쳐도 둘 다 성공하고 대표는 남은 것 중 가장 작은 ID다")
		void keepsTheSmallestRemainingImageAsThumbnailWithUpload() throws Exception {
			for (boolean deleteFirst : List.of(true, false)) {
				long id = accommodation("PUBLISHED");
				List<Long> images = existingImages(id, 2);
				Callable<String> delete = () -> deleteImage(id, images.get(0));
				Callable<String> upload = () -> upload(id);

				assertThat(deleteFirst ? overlap(delete, upload) : overlap(upload, delete)).containsOnly(OK);

				assertThat(imageIds(id)).hasSize(2).startsWith(images.get(1));
				assertThat(thumbnail(id)).isEqualTo(imageUrl(images.get(1)));
			}
		}

		@Test
		@DisplayName("대표 이미지 삭제와 게시 중단이 겹쳐도 둘 다 성공하고 UNPUBLISHED가 남는다")
		void keepsUnpublished() throws Exception {
			for (boolean imageFirst : List.of(true, false)) {
				long id = accommodation("PUBLISHED");
				List<Long> images = existingImages(id, 2);
				Callable<String> delete = () -> deleteImage(id, images.get(0));
				Callable<String> unpublish = () -> {
					commandService.unpublishAccommodation(id, host);
					return OK;
				};

				assertThat(imageFirst ? overlap(delete, unpublish) : overlap(unpublish, delete)).containsOnly(OK);

				assertThat(status(id)).isEqualTo("UNPUBLISHED");
				assertThat(thumbnail(id)).isEqualTo(imageUrl(images.get(1)));
			}
		}

		@Test
		@DisplayName("대표 이미지 삭제와 숙소 삭제가 겹치면 어느 순서든 DELETED이고, 숙소 삭제가 먼저면 이미지 삭제는 404(A001)다")
		void keepsDeletedWithImageDeletion() throws Exception {
			long imageFirst = accommodation("PUBLISHED");
			List<Long> firstImages = existingImages(imageFirst, 2);
			assertThat(
				overlap(() -> deleteImage(imageFirst, firstImages.get(0)), () -> deleteAccommodation(imageFirst)))
				.containsExactly(OK, OK);
			assertThat(status(imageFirst)).isEqualTo("DELETED");

			long accommodationFirst = accommodation("PUBLISHED");
			List<Long> secondImages = existingImages(accommodationFirst, 2);
			assertThat(overlap(() -> deleteAccommodation(accommodationFirst),
				() -> deleteImage(accommodationFirst, secondImages.get(0)))).containsExactly(OK, "A001");
			assertThat(status(accommodationFirst)).isEqualTo("DELETED");
			assertStorageMatchesLinks(accommodationFirst, 2);
		}

		@Test
		@DisplayName("업로드와 숙소 삭제가 겹치면 어느 순서든 DELETED이고, 숙소 삭제가 먼저면 업로드는 404(A001)이며 파일을 남기지 않는다")
		void keepsDeletedWithUpload() throws Exception {
			long uploadFirst = accommodation("PUBLISHED");
			assertThat(overlap(() -> upload(uploadFirst), () -> deleteAccommodation(uploadFirst)))
				.containsExactly(OK, OK);
			assertThat(status(uploadFirst)).isEqualTo("DELETED");

			long deleteFirst = accommodation("PUBLISHED");
			existingImages(deleteFirst, 1);
			assertThat(overlap(() -> deleteAccommodation(deleteFirst), () -> upload(deleteFirst)))
				.containsExactly(OK, "A001");
			assertThat(status(deleteFirst)).isEqualTo("DELETED");
			assertStorageMatchesLinks(deleteFirst, 1);
		}

		@Test
		@DisplayName("첫 사진 업로드와 요금 수정이 겹쳐도 둘 다 남는다")
		void keepsBothThePriceAndTheFirstImage() throws Exception {
			for (boolean uploadFirst : List.of(true, false)) {
				long id = accommodation("DRAFT");
				Callable<String> upload = () -> upload(id);
				Callable<String> changePrice = () -> {
					commandService.updateAccommodation(id, new AccommodationUpdate(
						new AccommodationPatch(null, null, 200_000L, null, null, null, null), null, null, null), host);
					return OK;
				};

				assertThat(uploadFirst ? overlap(upload, changePrice) : overlap(changePrice, upload)).containsOnly(OK);

				assertThat(jdbc.queryForObject("SELECT base_price FROM accommodation WHERE id = ?", Long.class, id))
					.isEqualTo(200_000L);
				assertThat(imageIds(id)).hasSize(1);
				assertThat(thumbnail(id)).isEqualTo(imageUrl(imageIds(id).getFirst()));
			}
		}

		@Test
		@DisplayName("게시와 마지막 이미지 삭제가 겹치면 먼저 확정된 쪽을 기준으로 뒤의 요청을 거절한다")
		void judgesPublishingAndLastImageDeletionInOrder() throws Exception {
			long deleteFirst = accommodation("DRAFT");
			long firstImage = existingImages(deleteFirst, 1).getFirst();
			assertThat(overlap(() -> deleteImage(deleteFirst, firstImage), () -> publish(deleteFirst)))
				.containsExactly(OK, "A006");
			assertThat(status(deleteFirst)).isEqualTo("DRAFT");

			long publishFirst = accommodation("DRAFT");
			long secondImage = existingImages(publishFirst, 1).getFirst();
			assertThat(overlap(() -> publish(publishFirst), () -> deleteImage(publishFirst, secondImage)))
				.containsExactly(OK, "A013");
			assertThat(status(publishFirst)).isEqualTo("PUBLISHED");
			assertThat(imageIds(publishFirst)).containsExactly(secondImage);
		}

		/**
		 * first가 숙소 행을 잠근 직후 second를 다른 스레드에서 시작하고, second가 그 잠금을 기다리는 것을 본 뒤 first를 이어 감
		 * 두 결과를 [first, second] 순서로 반환, CoreException은 오류 코드로
		 */
		private List<String> overlap(Callable<String> first, Callable<String> second) throws Exception {
			AtomicBoolean started = new AtomicBoolean();
			AtomicReference<CompletableFuture<String>> later = new AtomicReference<>();
			willAnswer(invocation -> {
				Object locked = invocation.callRealMethod();
				if (started.compareAndSet(false, true)) {
					later.set(CompletableFuture.supplyAsync(() -> outcome(second)));
					await().atMost(Duration.ofSeconds(10)).until(SharedContainers::hasLockWaits);
				}
				return locked;
			}).given(AopTestUtils.<AccommodationReader>getTargetObject(accommodationReader))
				.readOwnedForUpdate(any(), any());

			String firstOutcome = outcome(first);
			return List.of(firstOutcome, later.get().get(20, TimeUnit.SECONDS));
		}

		private String deleteImage(long id, long imageId) {
			service.deleteImage(id, imageId, host);
			return OK;
		}

		private String upload(long id) {
			service.uploadImages(id, images(1), host);
			return OK;
		}

		private String deleteAccommodation(long id) {
			commandService.deleteAccommodation(id, host);
			return OK;
		}

		private String publish(long id) {
			commandService.publishAccommodation(id, host);
			return OK;
		}
	}

	private static String outcome(Callable<String> action) {
		try {
			return action.call();
		} catch (CoreException e) {
			return e.getErrorType().getCode().name();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** 동작을 한꺼번에 시작해 차례대로 결과를 모음, CoreException은 오류 코드로, 그 밖의 예외는 그대로 실패 */
	private static List<String> runConcurrently(List<Callable<String>> actions) throws Exception {
		try (var pool = Executors.newFixedThreadPool(actions.size())) {
			CountDownLatch ready = new CountDownLatch(actions.size());
			CountDownLatch start = new CountDownLatch(1);
			var futures = actions.stream().map(action -> pool.submit(() -> {
				ready.countDown();
				if (!start.await(10, TimeUnit.SECONDS)) {
					throw new IllegalStateException("start timeout");
				}
				return outcome(action);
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

	private static void awaitBoth(CyclicBarrier barrier) {
		try {
			barrier.await(10, TimeUnit.SECONDS);
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** 업로드마다 동작을 실행한 뒤 파일 저장, 동작이 실패하면 저장하지 않음 */
	private void onEachUpload(Runnable action) {
		willAnswer(invocation -> {
			action.run();
			storedKeys.add(invocation.getArgument(0));
			return null;
		}).given(storage).upload(any(), any(), any(), anyLong());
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

	private long createMember() {
		return new TransactionTemplate(transactionManager).execute(status -> memberRepository.save(Member.builder()
			.email(UUID.randomUUID() + "@example.test").nickname("호스트").password("synthetic-password-hash").build())
			.getId());
	}

	private long accommodation(String status) {
		return accommodation(status, host);
	}

	/**
	 * 게시에 필요한 정보를 모두 갖춘 숙소, 이미지는 없음
	 * LAST_INSERT_ID()가 같은 연결의 값을 읽도록 한 트랜잭션에서 준비
	 */
	private long accommodation(String status, long memberId) {
		return new TransactionTemplate(transactionManager).execute(transaction -> {
			long id = accommodationRepository
				.save(Accommodation.createAccommodation(memberRepository.findById(memberId).orElseThrow())).getId();
			jdbc.update(
				"INSERT INTO address (country, state, city, district, street, postal_code, latitude, longitude, "
					+ "updated_at) VALUES ('대한민국', '서울특별시', '서울', '마포구', '양화로', '04000', 37.5, 127.0, NOW(6))");
			long address = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
			jdbc.update("INSERT INTO occupancy_policy (max_occupancy, infant_occupancy, pet_occupancy, updated_at) "
				+ "VALUES (4, 0, 0, NOW(6))");
			long policy = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
			jdbc.update("UPDATE accommodation SET status = ?, name = '이름', description = '설명', type = 'HOUSE', "
				+ "base_price = 100000, currency = 'KRW', time_zone_id = 'Asia/Seoul', address_id = ?, "
				+ "occupancy_policy_id = ? WHERE id = ?", status, address, policy, id);
			return id;
		});
	}

	/** 저장소에 파일이 있는 이미지를 더하고 가장 작은 ID를 대표로 지정, 이미지 ID를 오름차순으로 반환 */
	private List<Long> existingImages(long id, int count) {
		for (int index = 0; index < count; index++) {
			String key = "accommodationInfos/" + id + "/existing-" + UUID.randomUUID() + ".png";
			jdbc.update("INSERT INTO accommodation_image (accommodation_id, image_url, created_at, updated_at) "
				+ "VALUES (?, ?, NOW(6), NOW(6))", id, CLOUDFRONT + key);
			storedKeys.add(key);
		}
		List<Long> ids = imageIds(id);
		jdbc.update("UPDATE accommodation SET thumbnail_url = ? WHERE id = ?", imageUrl(ids.getFirst()), id);
		return ids;
	}

	private List<Long> imageIds(long id) {
		return jdbc.queryForList("SELECT id FROM accommodation_image WHERE accommodation_id = ? ORDER BY id",
			Long.class, id);
	}

	private String imageUrl(long imageId) {
		return jdbc.queryForObject("SELECT image_url FROM accommodation_image WHERE id = ?", String.class, imageId);
	}

	private String thumbnail(long id) {
		return jdbc.queryForObject("SELECT thumbnail_url FROM accommodation WHERE id = ?", String.class, id);
	}

	private String status(long id) {
		return jdbc.queryForObject("SELECT status FROM accommodation WHERE id = ?", String.class, id);
	}

	private int histories(long id) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_history WHERE accommodation_id = ?",
			Integer.class, id);
	}

	private Map<String, Object> currentHistory(long id) {
		return jdbc.queryForMap("SELECT change_type, thumbnail_url FROM accommodation_history "
			+ "WHERE accommodation_id = ? AND valid_to = '9999-12-31 23:59:59'", id);
	}

	/** 이 테스트에서 이 숙소에 남긴 검색 갱신 요청 수(검색 이벤트의 키는 숙소 UID) */
	private int searchEvents(long id) {
		String uid = jdbc.queryForObject("SELECT BIN_TO_UUID(accommodation_uid) FROM accommodation WHERE id = ?",
			String.class, id);
		return jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE id > ? AND aggregate_id = ?", Integer.class,
			outboxBaseline, uid);
	}

	/** 이 테스트에서 이 숙소에 남긴 상세 캐시 비우기 요청 수(캐시 이벤트의 키는 숙소 ID) */
	private int cacheEvents(long id) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE id > ? AND aggregate_id = ?", Integer.class,
			outboxBaseline, String.valueOf(id));
	}

	/** 숙소에 연결된 이미지와 그 숙소 폴더의 파일이 정확히 같은지 단언 */
	private void assertStorageMatchesLinks(long id, int count) {
		List<String> linkedKeys = jdbc.queryForList("SELECT image_url FROM accommodation_image "
			+ "WHERE accommodation_id = ?", String.class, id).stream()
			.map(url -> url.substring(CLOUDFRONT.length()))
			.toList();
		assertThat(linkedKeys).hasSize(count);
		assertThat(storedKeys.stream().filter(key -> key.startsWith("accommodationInfos/" + id + "/")))
			.containsExactlyInAnyOrderElementsOf(linkedKeys);
	}

	private static MultipartFile image(String fileName) {
		return new MockMultipartFile("images", fileName, "image/png",
			new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1});
	}

	private static List<MultipartFile> images(int count) {
		return IntStream.range(0, count).mapToObj(index -> image("room-" + index + ".png")).toList();
	}

	private void assertRejected(ThrowingCallable action, ErrorType expected) {
		assertThatThrownBy(action).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}
}
