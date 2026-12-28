package kr.kro.airbob.core.domain.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("이미지의 직접 업로드 발급과 확정")
class PresignedImageUploaderTest {

	private static final String CLOUDFRONT = "https://cdn.example.com";
	private static final String DIRECTORY = "reviews/7";
	private static final String UUID_PATTERN = "[0-9a-f-]{36}";
	private static final byte[] JPEG = {(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xE0, 0, 0, 0, 0};
	private static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
	private static final UUID FIRST = UUID.fromString("00000000-0000-4000-8000-000000000001");
	private static final UUID SECOND = UUID.fromString("00000000-0000-4000-8000-000000000002");
	private static final UUID THIRD = UUID.fromString("00000000-0000-4000-8000-000000000003");

	private final S3StorageClient storage = mock(S3StorageClient.class);
	private final TransactionSteps transaction = mock(TransactionSteps.class);
	private final Clock clock = Clock.fixed(Instant.parse("2026-12-28T03:00:00.987654Z"), ZoneOffset.UTC);
	private final PresignedImageUploader uploader = uploader(true);

	@Test
	@DisplayName("발급은 파일마다 다른 ID로 대상 아래의 임시 키를 만들고, 알린 형식과 크기를 10분짜리 주소로 서명한다")
	void issuesUploadsInOrder() {
		given(storage.signUpload(anyString(), anyString(), anyLong(), any()))
			.willAnswer(call -> "https://storage/" + call.getArgument(0));

		ImageUploads issued = uploader.issue(DIRECTORY,
			List.of(new NewImageUpload("image/jpeg", 1_000), new NewImageUpload("image/png", 2_000)));

		assertThat(issued.uploads()).hasSize(2)
			.allSatisfy(upload -> assertThat(upload.uploadUrl())
				.isEqualTo("https://storage/uploads/reviews/7/" + upload.uploadId()));
		assertThat(issued.uploads()).extracting(ImageUpload::uploadId).doesNotHaveDuplicates();
		then(storage).should().signUpload(temporaryKey(issued.uploads().get(0).uploadId()), "image/jpeg", 1_000,
			Duration.ofMinutes(10));
		then(storage).should().signUpload(temporaryKey(issued.uploads().get(1).uploadId()), "image/png", 2_000,
			Duration.ofMinutes(10));
	}

	@Test
	@DisplayName("만료 시각은 서명 전 시각의 초 단위에서 10분 뒤라, 주소가 실제로 만료되는 때보다 늦지 않다")
	void reportsExpiryInWholeSeconds() {
		ImageUploads issued = uploader.issue(DIRECTORY, List.of(new NewImageUpload("image/jpeg", 1_000)));

		assertThat(issued.expiresAt()).isEqualTo(Instant.parse("2026-12-28T03:10:00Z"));
	}

	@Test
	@DisplayName("쓰기가 꺼져 있으면 저장소를 부르지 않고 발급과 확정을 모두 거절한다")
	void rejectsEverythingWhenWritesAreDisabled() {
		PresignedImageUploader disabled = uploader(false);
		List<NewImageUpload> files = List.of(new NewImageUpload("image/jpeg", 1_000));

		assertThatThrownBy(() -> disabled.issue(DIRECTORY, files))
			.isInstanceOf(IllegalStateException.class).hasMessageContaining("S3 writes are disabled");
		assertThatThrownBy(() -> disabled.confirm(DIRECTORY, List.of(FIRST), Function.identity()))
			.isInstanceOf(IllegalStateException.class).hasMessageContaining("S3 writes are disabled");

		then(storage).shouldHaveNoInteractions();
		then(transaction).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("확정은 모든 파일을 검사한 뒤 새 이름으로 복사하고, 저장이 커밋된 다음에 임시 파일을 지운다")
	void confirmsInOrder() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubUpload(SECOND, "image/png", PNG);
		stubCopySuccess();

		List<String> attached = uploader.confirm(DIRECTORY, List.of(FIRST, SECOND), Function.identity());

		assertThat(attached).hasSize(2);
		assertThat(attached.get(0)).matches(CLOUDFRONT + "/reviews/7/" + UUID_PATTERN + "\\.jpg")
			.doesNotContain(FIRST.toString());
		assertThat(attached.get(1)).matches(CLOUDFRONT + "/reviews/7/" + UUID_PATTERN + "\\.png")
			.doesNotContain(SECOND.toString());
		InOrder order = inOrder(storage, transaction);
		then(storage).should(order).readHead(temporaryKey(FIRST), 8);
		then(storage).should(order).readHead(temporaryKey(SECOND), 8);
		then(storage).should(order).copyIfUnchanged(temporaryKey(FIRST), eTag(FIRST), key(attached.get(0)),
			"image/jpeg");
		then(storage).should(order).copyIfUnchanged(temporaryKey(SECOND), eTag(SECOND), key(attached.get(1)),
			"image/png");
		then(transaction).should(order).begin();
		then(transaction).should(order).commit();
		then(storage).should(order).delete(temporaryKey(FIRST));
		then(storage).should(order).delete(temporaryKey(SECOND));
		then(storage).shouldHaveNoMoreInteractions();
	}

	@Test
	@DisplayName("뒤쪽 파일이 이미지가 아니면 I003으로 거절하고 앞쪽 파일도 복사하지 않는다")
	void copiesNothingWhenAnyFileIsNotAnImage() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubUpload(SECOND, "image/jpeg", "<html></html>".getBytes(StandardCharsets.UTF_8));

		assertRejected(List.of(FIRST, SECOND), ErrorType.INVALID_IMAGE_FORMAT);

		assertNothingWritten();
	}

	@Test
	@DisplayName("뒤쪽 파일이 저장소에 없으면 I011로 거절하고 앞쪽 파일도 복사하지 않는다")
	void copiesNothingWhenAnyFileIsMissing() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		given(storage.readHead(temporaryKey(SECOND), 8)).willReturn(Optional.empty());

		assertRejected(List.of(FIRST, SECOND), ErrorType.UPLOADED_IMAGE_NOT_FOUND);

		assertNothingWritten();
	}

	@Test
	@DisplayName("검사한 뒤 바뀐 파일이 있으면 I011로 거절하고, 먼저 복사한 파일과 응답을 잃은 사이 복사됐을지 모를 그 파일을 지우고 임시 파일은 남긴다")
	void removesCopiedFilesWhenALaterFileHasChanged() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubUpload(SECOND, "image/jpeg", JPEG);
		given(storage.copyIfUnchanged(eq(temporaryKey(FIRST)), anyString(), anyString(), anyString()))
			.willReturn(true);
		given(storage.copyIfUnchanged(eq(temporaryKey(SECOND)), anyString(), anyString(), anyString()))
			.willReturn(false);

		assertRejected(List.of(FIRST, SECOND), ErrorType.UPLOADED_IMAGE_NOT_FOUND);

		List<String> copied = copiedKeys(2);
		then(storage).should().delete(copied.get(0));
		then(storage).should().delete(copied.get(1));
		then(storage).should(never()).delete(startsWith("uploads/"));
		then(transaction).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("복사하다 저장소가 실패하면 먼저 복사한 파일과 복사됐을지 모를 그 파일을 지우고 예외를 그대로 던진다")
	void removesCopiedFilesWhenTheStorageFails() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubUpload(SECOND, "image/jpeg", JPEG);
		stubUpload(THIRD, "image/jpeg", JPEG);
		IllegalStateException failure = new IllegalStateException("storage failure");
		given(storage.copyIfUnchanged(eq(temporaryKey(FIRST)), anyString(), anyString(), anyString()))
			.willReturn(true);
		given(storage.copyIfUnchanged(eq(temporaryKey(SECOND)), anyString(), anyString(), anyString()))
			.willThrow(failure);

		assertThatThrownBy(() -> uploader.confirm(DIRECTORY, List.of(FIRST, SECOND, THIRD), Function.identity()))
			.isSameAs(failure);

		List<String> copied = copiedKeys(2);
		then(storage).should().delete(copied.get(0));
		then(storage).should().delete(copied.get(1));
		then(storage).should(never()).delete(startsWith("uploads/"));
		then(transaction).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("저장하다 실패하면 롤백하고 복사한 파일을 지우며, 다시 확정할 수 있게 임시 파일은 남긴다")
	void removesCopiedFilesWhenAttachingFails() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubCopySuccess();
		CoreException failure = new CoreException(ErrorType.IMAGE_LIMIT_EXCEEDED);

		assertThatThrownBy(() -> uploader.confirm(DIRECTORY, List.of(FIRST), imageUrls -> {
			throw failure;
		})).isSameAs(failure);

		then(transaction).should().rollback();
		String copied = copiedKeys(1).getFirst();
		then(storage).should().delete(copied);
		then(storage).should(never()).delete(temporaryKey(FIRST));
	}

	@Test
	@DisplayName("저장을 마친 뒤 커밋 직전의 작업이 실패해 롤백되면 복사한 파일을 지우고 임시 파일은 남긴다")
	void removesCopiedFilesWhenRolledBackJustBeforeCommit() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubCopySuccess();
		IllegalStateException failure = new IllegalStateException("lock timeout before commit");

		assertThatThrownBy(() -> uploader.confirm(DIRECTORY, List.of(FIRST), imageUrls -> {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void beforeCommit(boolean readOnly) {
					throw failure;
				}
			});
			return imageUrls;
		})).isSameAs(failure);

		then(transaction).should(never()).commit();
		String copied = copiedKeys(1).getFirst();
		then(storage).should().delete(copied);
		then(storage).should(never()).delete(temporaryKey(FIRST));
	}

	@Test
	@DisplayName("커밋 때로 미뤄진 변경을 DB가 거절하면 복사한 파일을 지우고 임시 파일은 남긴다")
	void removesCopiedFilesWhenDeferredChangesAreRejected() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubCopySuccess();
		DataIntegrityViolationException failure = new DataIntegrityViolationException("rejected update");
		willThrow(failure).given(transaction).flush();

		assertThatThrownBy(() -> uploader.confirm(DIRECTORY, List.of(FIRST), Function.identity())).isSameAs(failure);

		then(transaction).should(never()).commit();
		String copied = copiedKeys(1).getFirst();
		then(storage).should().delete(copied);
		then(storage).should(never()).delete(temporaryKey(FIRST));
	}

	@Test
	@DisplayName("이미 열린 트랜잭션 안에서 확정을 부르면 저장소를 부르지 않고 거절한다")
	void rejectsConfirmationInsideAnotherTransaction() {
		TransactionTemplate outer = new TransactionTemplate(new StepTransactionManager(transaction));

		assertThatThrownBy(
			() -> outer.execute(status -> uploader.confirm(DIRECTORY, List.of(FIRST), Function.identity())))
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("Image confirmation must run outside a transaction");

		then(storage).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("트랜잭션을 시작하지 못하면 복사한 파일을 지우고 임시 파일은 남긴다")
	void removesCopiedFilesWhenTheTransactionCannotStart() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubCopySuccess();
		CannotCreateTransactionException failure = new CannotCreateTransactionException("no connection");
		willThrow(failure).given(transaction).begin();

		assertThatThrownBy(() -> uploader.confirm(DIRECTORY, List.of(FIRST), Function.identity())).isSameAs(failure);

		String copied = copiedKeys(1).getFirst();
		then(storage).should().delete(copied);
		then(storage).should(never()).delete(temporaryKey(FIRST));
	}

	static Stream<RuntimeException> commitFailures() {
		return Stream.of(
			new TransactionSystemException("commit failed"),
			// Spring은 이 예외를 롤백으로 알리지만, 커밋된 뒤 응답만 잃었을 수 있음
			new DataAccessResourceFailureException("connection lost during commit"));
	}

	@ParameterizedTest
	@MethodSource("commitFailures")
	@DisplayName("커밋을 시도한 뒤의 실패는 커밋됐을 수 있으므로 복사본과 임시 파일을 모두 남긴다")
	void keepsFilesWhenTheCommitWasAttempted(RuntimeException failure) {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubCopySuccess();
		willThrow(failure).given(transaction).commit();

		assertThatThrownBy(() -> uploader.confirm(DIRECTORY, List.of(FIRST), Function.identity())).isSameAs(failure);

		then(storage).should(never()).delete(anyString());
	}

	@Test
	@DisplayName("임시 파일을 지우지 못해도 나머지를 마저 지우고 확정은 성공한다")
	void succeedsEvenIfTemporaryFilesRemain() {
		stubUpload(FIRST, "image/jpeg", JPEG);
		stubUpload(SECOND, "image/jpeg", JPEG);
		stubCopySuccess();
		willThrow(new IllegalStateException("storage failure")).given(storage).delete(temporaryKey(FIRST));
		AtomicReference<List<String>> attached = new AtomicReference<>();

		String result = uploader.confirm(DIRECTORY, List.of(FIRST, SECOND), imageUrls -> {
			attached.set(imageUrls);
			return "saved";
		});

		assertThat(result).isEqualTo("saved");
		assertThat(attached.get()).hasSize(2);
		then(storage).should().delete(temporaryKey(SECOND));
		then(storage).should(never()).delete(startsWith("reviews/"));
	}

	private PresignedImageUploader uploader(boolean writeEnabled) {
		return new PresignedImageUploader(storage,
			new S3ImageUploader(storage, writeEnabled, "airbob-images", CLOUDFRONT),
			new StepTransactionManager(transaction),
			clock);
	}

	private void stubUpload(UUID uploadId, String contentType, byte[] firstBytes) {
		given(storage.readHead(temporaryKey(uploadId), 8))
			.willReturn(Optional.of(new ObjectHead(firstBytes, 1_000, contentType, eTag(uploadId))));
	}

	private void stubCopySuccess() {
		given(storage.copyIfUnchanged(anyString(), anyString(), anyString(), anyString())).willReturn(true);
	}

	private void assertRejected(List<UUID> uploadIds, ErrorType expected) {
		assertThatThrownBy(() -> uploader.confirm(DIRECTORY, uploadIds, Function.identity()))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}

	private void assertNothingWritten() {
		then(storage).should(never()).copyIfUnchanged(anyString(), anyString(), anyString(), anyString());
		then(storage).should(never()).delete(anyString());
		then(transaction).shouldHaveNoInteractions();
	}

	private List<String> copiedKeys(int count) {
		ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
		then(storage).should(times(count))
			.copyIfUnchanged(anyString(), anyString(), keys.capture(), anyString());
		return keys.getAllValues();
	}

	private static String temporaryKey(UUID uploadId) {
		return "uploads/reviews/7/" + uploadId;
	}

	private static String eTag(UUID uploadId) {
		return "\"" + uploadId + "\"";
	}

	private static String key(String imageUrl) {
		return imageUrl.substring(CLOUDFRONT.length() + 1);
	}

	private interface TransactionSteps {

		void begin();

		void flush();

		void commit();

		void rollback();
	}

	/** 커밋 앞뒤의 동기화는 실제 관리자와 같고, 시작·flush·커밋·롤백만 목으로 넘기는 트랜잭션 관리자 */
	private static final class StepTransactionManager extends AbstractPlatformTransactionManager {

		private final transient TransactionSteps steps;

		private StepTransactionManager(TransactionSteps steps) {
			this.steps = steps;
		}

		@Override
		protected Object doGetTransaction() {
			return new SmartTransactionObject() {
				@Override
				public boolean isRollbackOnly() {
					return false;
				}

				@Override
				public void flush() {
					steps.flush();
				}
			};
		}

		@Override
		protected void doBegin(Object transaction, TransactionDefinition definition) {
			steps.begin();
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
			steps.commit();
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
			steps.rollback();
		}
	}
}
