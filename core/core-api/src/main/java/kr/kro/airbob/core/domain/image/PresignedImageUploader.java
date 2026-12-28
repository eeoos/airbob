package kr.kro.airbob.core.domain.image;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 브라우저가 저장소에 직접 올리는 이미지의 발급과 확정, 숙소·리뷰·쿠폰 이벤트가 함께 사용
 * 브라우저는 공개하지 않는 임시 경로에만 올리고, 최종 경로에는 앱이 검사한 파일만 복사
 * 발급 기록은 저장하지 않음, 임시 키를 대상의 경로와 업로드 ID로 만들어 다른 대상의 업로드는 찾지 못함
 * 확정하지 않은 임시 파일은 버킷의 만료 규칙이 삭제
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PresignedImageUploader {

	private static final Duration UPLOAD_VALIDITY = Duration.ofMinutes(10);

	private final S3StorageClient s3StorageClient;
	private final S3ImageUploader s3ImageUploader;
	private final PlatformTransactionManager transactionManager;
	private final Clock clock;

	/**
	 * 파일마다 알린 형식과 크기만 받는 업로드 주소 발급
	 * 파일의 형식·크기와 대상은 부르는 쪽이 먼저 확인
	 */
	public ImageUploads issue(String dirName, List<NewImageUpload> files) {
		s3ImageUploader.requireWriteEnabled();
		// 서명보다 먼저 읽고 초 아래를 버려, 알려 준 시각이 실제 만료보다 늦지 않음
		Instant expiresAt = clock.instant().truncatedTo(ChronoUnit.SECONDS).plus(UPLOAD_VALIDITY);
		List<ImageUpload> uploads = files.stream().map(file -> issue(dirName, file)).toList();
		return new ImageUploads(uploads, expiresAt);
	}

	/**
	 * 올라온 파일을 모두 검사한 뒤 최종 경로로 복사하고, 그 조회 주소(업로드 ID 순서)를 attach로 저장
	 * 대상과 사진 수는 부르는 쪽이 먼저 확인
	 * attach는 여기서 연 트랜잭션 안에서 실행, 파일을 옮기는 동안 대상이 바뀔 수 있어 행을 잠그고 다시 확인할 자리
	 * 하나라도 틀리면 아무것도 붙이지 않고, 다시 확정할 수 있게 임시 파일은 남김
	 * 이미 열린 트랜잭션에 참여하면 실제 커밋 전에 임시 파일을 지우게 되므로 거절
	 */
	public <T> T confirm(String dirName, List<UUID> uploadIds, Function<List<String>, T> attach) {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Image confirmation must run outside a transaction");
		}
		s3ImageUploader.requireWriteEnabled();
		List<String> temporaryKeys = uploadIds.stream().map(uploadId -> toTemporaryKey(dirName, uploadId)).toList();
		List<UploadedImage> images = temporaryKeys.stream().map(this::readValid).toList();
		T attached = attachInTransaction(copyAll(dirName, images), attach);
		temporaryKeys.forEach(this::deleteTemporaryFile);
		return attached;
	}

	private ImageUpload issue(String dirName, NewImageUpload file) {
		UUID uploadId = UUID.randomUUID();
		String uploadUrl = s3StorageClient.signUpload(toTemporaryKey(dirName, uploadId), file.contentType(),
			file.size(),
			UPLOAD_VALIDITY);
		return new ImageUpload(uploadId, uploadUrl);
	}

	private UploadedImage readValid(String temporaryKey) {
		ObjectHead head = s3StorageClient.readHead(temporaryKey, ImageFileValidator.SIGNATURE_LENGTH)
			.orElseThrow(() -> new CoreException(ErrorType.UPLOADED_IMAGE_NOT_FOUND));
		ImageFileValidator.validate(head);
		return new UploadedImage(temporaryKey, head);
	}

	/** 중간에 실패하면 먼저 복사한 파일 삭제 */
	private List<String> copyAll(String dirName, List<UploadedImage> images) {
		List<String> imageUrls = new ArrayList<>();
		try {
			images.forEach(image -> imageUrls.add(s3ImageUploader.copy(image.temporaryKey(), image.head(), dirName)));
			return List.copyOf(imageUrls);
		} catch (RuntimeException e) {
			imageUrls.forEach(s3ImageUploader::delete);
			throw e;
		}
	}

	/**
	 * 커밋을 시도하기 전에 실패하면 커밋되지 않은 것이 확실하므로 복사한 파일 삭제
	 * 커밋 때로 미뤄지는 변경도 먼저 DB로 보내, 그 거절도 커밋 전 실패로 처리
	 * 시도한 뒤의 실패는 커밋됐는데 DB 응답만 잃었을 수 있어, 연결된 파일을 지우지 않도록 남김
	 * 응답을 잃은 커밋도 Spring은 롤백으로 알리는 경우가 있어 afterCompletion의 결과로는 판단하지 않음
	 */
	private <T> T attachInTransaction(List<String> imageUrls, Function<List<String>, T> attach) {
		AtomicBoolean commitAttempted = new AtomicBoolean();
		try {
			return new TransactionTemplate(transactionManager).execute(status -> {
				T attached = attach.apply(imageUrls);
				// attach가 등록한 커밋 직전 작업이 모두 끝난 뒤 불리도록 마지막에 등록
				TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
					@Override
					public void beforeCommit(boolean readOnly) {
						status.flush();
						commitAttempted.set(true);
					}
				});
				return attached;
			});
		} catch (RuntimeException e) {
			if (!commitAttempted.get()) {
				imageUrls.forEach(s3ImageUploader::delete);
			}
			throw e;
		}
	}

	/** 한 번만 시도, 남은 파일은 만료 규칙이 삭제하므로 확정은 성공으로 처리 */
	private void deleteTemporaryFile(String temporaryKey) {
		try {
			s3StorageClient.delete(temporaryKey);
		} catch (RuntimeException e) {
			log.warn("Failed to delete the confirmed temporary image: {}", temporaryKey, e);
		}
	}

	private static String toTemporaryKey(String dirName, UUID uploadId) {
		return "uploads/" + dirName + "/" + uploadId;
	}

	private record UploadedImage(
		String temporaryKey,
		ObjectHead head) {
	}
}
