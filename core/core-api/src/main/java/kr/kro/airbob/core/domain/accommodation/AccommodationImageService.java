package kr.kro.airbob.core.domain.accommodation;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCacheInvalidationReason;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationSearchRefreshRequester;
import kr.kro.airbob.core.domain.image.ImageFileValidator;
import kr.kro.airbob.core.domain.image.ImageUploads;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.domain.image.PresignedImageUploader;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.persistence.history.ChangeType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AccommodationImageService {

	private static final int MAX_IMAGES_PER_ACCOMMODATION = 30;

	private final AccommodationReader accommodationReader;
	private final AccommodationWriter accommodationWriter;
	private final AccommodationImageReader accommodationImageReader;
	private final AccommodationImageWriter accommodationImageWriter;
	private final PresignedImageUploader presignedImageUploader;
	private final S3ImageUploader s3ImageUploader;
	private final PlatformTransactionManager transactionManager;
	private final AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;
	private final AccommodationSearchRefreshRequester searchRefreshPublisher;

	/**
	 * 브라우저가 이미지를 저장소에 직접 올릴 주소를 파일마다 발급, 숙소의 이미지는 그대로
	 * 모든 파일의 형식과 크기를 숙소 확인(소유권)보다 먼저 검사해, 하나라도 틀리면 아무 주소도 발급하지 않음
	 */
	public ImageUploads issueImageUploads(Long accommodationId, List<NewImageUpload> files, Long memberId) {
		files.forEach(ImageFileValidator::validate);
		validateAttachable(accommodationId, files.size(), memberId);
		return presignedImageUploader.issue(toDirName(accommodationId), files);
	}

	/**
	 * 올라온 파일을 검사해 숙소에 붙이고 이번에 붙인 이미지를 업로드 ID 순서로 반환
	 * 남의 숙소로 온 요청이 저장소까지 가지 않게 숙소와 이미지 수부터 확인
	 * 파일은 트랜잭션 밖에서 옮겨 몇 초 걸려도 DB 연결과 숙소 행을 잡지 않음
	 */
	public List<StoredImage> confirmImages(Long accommodationId, List<UUID> uploadIds, Long memberId) {
		validateAttachable(accommodationId, uploadIds.size(), memberId);
		return presignedImageUploader.confirm(toDirName(accommodationId), uploadIds,
			imageUrls -> attach(accommodationId, imageUrls, memberId));
	}

	/**
	 * 숙소부터 확인(없거나 남의 숙소, 삭제된 숙소면 404 A001), 그다음 이미지(없거나 남의 숙소 이미지면 404 I004)
	 * 본인의 다른 숙소 이미지면 400(C009), 게시 중인 숙소의 마지막 이미지면 409(A013)
	 * 소유 확인은 잠금 없이 먼저 해 남의 숙소 요청이 숙소 행을 잠그지 않음
	 * 삭제 트랜잭션의 첫 조회가 숙소 행 잠금이라 같은 숙소의 다른 변경과 차례로 처리
	 * 저장소 파일은 삭제가 커밋된 뒤 트랜잭션 밖에서 한 번만 지움(실패는 기록만)
	 * 커밋이 실패하거나 결과를 모르면 파일을 남김
	 */
	public void deleteImage(Long accommodationId, Long imageId, Long memberId) {
		readOnly(() -> validateOwned(accommodationId, memberId));
		String imageUrl = new TransactionTemplate(transactionManager).execute(
			status -> detach(accommodationId, imageId, memberId));
		s3ImageUploader.delete(imageUrl);
	}

	private void validateAttachable(Long accommodationId, int addedCount, Long memberId) {
		readOnly(() -> {
			validateOwned(accommodationId, memberId);
			validateImageCount(accommodationId, addedCount);
		});
	}

	private void readOnly(Runnable check) {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setReadOnly(true);
		transaction.executeWithoutResult(status -> check.run());
	}

	private void validateOwned(Long accommodationId, Long memberId) {
		if (!accommodationReader.existsOwned(accommodationId, memberId)) {
			throw new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND);
		}
	}

	/** 파일을 옮기는 사이 숙소가 삭제되거나 이미지가 늘 수 있어, 숙소를 잠그고 다시 확인한 뒤 저장 */
	private List<StoredImage> attach(Long accommodationId, List<String> imageUrls, Long memberId) {
		Accommodation accommodation = accommodationReader.readOwnedForUpdate(accommodationId, memberId);
		validateImageCount(accommodationId, imageUrls.size());
		List<StoredImage> images = accommodationImageWriter.addAll(accommodation, imageUrls);
		applyImageChange(accommodation, accommodationImageWriter.refreshThumbnail(accommodation));
		return images;
	}

	/** 이미지 연결을 지우고, 커밋 뒤 지울 파일 주소 반환 */
	private String detach(Long accommodationId, Long imageId, Long memberId) {
		Accommodation accommodation = accommodationReader.readOwnedForUpdate(accommodationId, memberId);
		AccommodationImage image = accommodationImageReader.readById(imageId);

		// 남의 숙소 이미지는 없는 이미지와 같은 404(I004), 본인의 다른 숙소 이미지만 400(C009)
		if (!image.getAccommodation().getId().equals(accommodationId)) {
			throw new CoreException(image.getAccommodation().getMember().getId().equals(memberId)
				? ErrorType.INVALID_INPUT
				: ErrorType.IMAGE_NOT_FOUND);
		}
		if (accommodation.getStatus() == AccommodationStatus.PUBLISHED
			&& accommodationImageReader.countByAccommodationId(accommodationId) <= 1) {
			throw new CoreException(ErrorType.ACCOMMODATION_LAST_IMAGE_DELETION_DENIED);
		}

		accommodationImageWriter.delete(image);
		boolean thumbnailChanged = image.getImageUrl().equals(accommodation.getThumbnailUrl())
			&& accommodationImageWriter.refreshThumbnail(accommodation);
		applyImageChange(accommodation, thumbnailChanged);
		return image.getImageUrl();
	}

	private void validateImageCount(Long accommodationId, int addedCount) {
		if (accommodationImageReader.countByAccommodationId(accommodationId)
			+ addedCount > MAX_IMAGES_PER_ACCOMMODATION) {
			throw new CoreException(ErrorType.IMAGE_LIMIT_EXCEEDED);
		}
	}

	/**
	 * 대표 이미지가 바뀌면 숙소 이력에 남김
	 * 게시 숙소만 공개 상세 캐시를 비우고, 그중 대표 이미지가 바뀐 경우만 검색 문서 갱신 요청
	 */
	private void applyImageChange(Accommodation accommodation, boolean thumbnailChanged) {
		if (thumbnailChanged) {
			accommodationWriter.recordHistory(accommodation, ChangeType.UPDATE, "대표 이미지 변경");
		}
		if (accommodation.getStatus() != AccommodationStatus.PUBLISHED) {
			return;
		}
		if (thumbnailChanged) {
			searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
		}
		cacheInvalidationPublisher.publish(
			accommodation.getId(), AccommodationDetailCacheInvalidationReason.IMAGE);
	}

	/** 최종 파일의 경로이자, 다른 숙소의 업로드와 임시 파일을 나누는 경로 */
	private static String toDirName(Long accommodationId) {
		return "accommodationInfos/" + accommodationId;
	}
}
