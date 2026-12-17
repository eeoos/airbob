package kr.kro.airbob.core.domain.accommodation;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCacheInvalidationReason;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationSearchRefreshRequester;
import kr.kro.airbob.core.domain.image.ImageFileValidator;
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
	private final S3ImageUploader s3ImageUploader;
	private final PlatformTransactionManager transactionManager;
	private final AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;
	private final AccommodationSearchRefreshRequester searchRefreshPublisher;

	/**
	 * 이미지를 저장소에 올려 숙소에 붙이고 이번 요청으로 추가한 이미지 반환
	 * 모든 파일의 빈 파일·크기·형식 검사를 숙소 확인(소유권)과 업로드 전에 마쳐, 하나라도 틀리면 아무것도 올리지 않음
	 * 파일 전송은 트랜잭션 밖에서 해 몇 초 걸려도 DB 연결과 숙소 행을 잡지 않음
	 * 그사이 숙소가 삭제되거나 이미지가 늘 수 있어, 저장할 때 숙소를 잠그고 다시 확인
	 */
	public List<StoredImage> uploadImages(Long accommodationId, List<MultipartFile> images, Long memberId) {
		images.forEach(ImageFileValidator::validate);
		validateUploadable(accommodationId, images.size(), memberId);
		return attach(accommodationId, transfer(images, "accommodationInfos/" + accommodationId), memberId);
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

	private void validateUploadable(Long accommodationId, int addedCount, Long memberId) {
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

	/** 중간에 실패하면 먼저 올린 파일 삭제 */
	private List<String> transfer(List<MultipartFile> images, String dirName) {
		List<String> imageUrls = new ArrayList<>();
		try {
			images.forEach(image -> imageUrls.add(s3ImageUploader.upload(image, dirName)));
			return imageUrls;
		} catch (RuntimeException e) {
			imageUrls.forEach(s3ImageUploader::delete);
			throw e;
		}
	}

	/**
	 * 모든 변경을 DB로 보내기 전에 실패하면 커밋되지 않은 것이 확실하므로 올린 파일 삭제
	 * 대표 이미지 UPDATE처럼 커밋 때로 미뤄지는 변경도 먼저 보내, 그 거절도 커밋 전 실패로 처리
	 * 그 뒤의 실패는 커밋됐는데 DB 응답만 잃었을 수 있어, 연결된 파일을 지우지 않도록 남김
	 */
	private List<StoredImage> attach(Long accommodationId, List<String> imageUrls, Long memberId) {
		AtomicBoolean saved = new AtomicBoolean();
		try {
			return new TransactionTemplate(transactionManager).execute(status -> {
				Accommodation accommodation = accommodationReader.readOwnedForUpdate(accommodationId, memberId);
				validateImageCount(accommodationId, imageUrls.size());
				List<StoredImage> images = accommodationImageWriter.addAll(accommodation, imageUrls);
				applyImageChange(accommodation, accommodationImageWriter.refreshThumbnail(accommodation));
				accommodationWriter.flush();
				saved.set(true);
				return images;
			});
		} catch (RuntimeException e) {
			if (!saved.get()) {
				imageUrls.forEach(s3ImageUploader::delete);
			}
			throw e;
		}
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
}
