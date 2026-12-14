package kr.kro.airbob.core.domain.accommodation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCacheInvalidationReason;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationSearchRefreshRequester;
import kr.kro.airbob.core.domain.image.ImageStorageTransactionEvents.ImageDeletionRequested;
import kr.kro.airbob.core.domain.image.ImageStorageTransactionEvents.ImageUploaded;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AccommodationImageService {

	public static final int MAX_IMAGE_SIZE = 10 * 1024 * 1024;
	public static final String IMAGE_JPEG = "image/jpeg";
	public static final String IMAGE_PNG = "image/png";

	private final AccommodationReader accommodationReader;
	private final AccommodationImageReader accommodationImageReader;
	private final AccommodationImageWriter accommodationImageWriter;
	private final S3ImageUploader s3ImageUploader;
	private final ApplicationEventPublisher applicationEventPublisher;
	private final AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;
	private final AccommodationSearchRefreshRequester searchRefreshPublisher;

	/**
	 * 이미지를 저장소에 올려 숙소에 붙이고 이번 요청으로 추가한 이미지 반환
	 * 모든 파일의 빈 파일·크기·형식 검사를 숙소 조회(소유권)와 업로드 전에 마쳐, 하나라도 틀리면 아무것도 올리지 않음
	 */
	@Transactional
	public List<StoredImage> uploadImages(
		Long accommodationId,
		List<MultipartFile> images,
		Long memberId) {
		images.forEach(this::validateImageFile);
		Accommodation accommodation = accommodationReader.readOwned(accommodationId, memberId);

		List<String> imageUrls = new ArrayList<>();

		for (MultipartFile image : images) {
			String imageUrl;
			try {
				String dirName = "accommodationInfos/" + accommodationId;
				imageUrl = s3ImageUploader.upload(image, dirName);
			} catch (IOException e) {
				throw new CoreException(ErrorType.IMAGE_UPLOAD_FAILED, e);
			}
			// 이후 DB 저장이나 outbox 발행이 실패하면 방금 업로드한 객체를 롤백 시 정리한다.
			applicationEventPublisher.publishEvent(new ImageUploaded(imageUrl));

			imageUrls.add(imageUrl);
		}

		List<StoredImage> uploadedImages = accommodationImageWriter.addAll(accommodation, imageUrls);

		boolean thumbnailChanged = accommodationImageWriter.refreshThumbnail(accommodation);
		publishReindexEventIfNeeded(accommodation, thumbnailChanged);
		cacheInvalidationPublisher.publish(
			accommodationId, AccommodationDetailCacheInvalidationReason.IMAGE);

		return uploadedImages;
	}

	@Transactional
	public void deleteImage(Long accommodationId, Long imageId, Long memberId) {
		Accommodation accommodation = accommodationReader.readOwned(accommodationId, memberId);

		AccommodationImage image = accommodationImageReader.readById(imageId);

		// 남의 숙소 이미지는 없는 이미지와 같은 404(I004), 본인의 다른 숙소 이미지만 400(C009)
		if (!image.getAccommodation().getId().equals(accommodationId)) {
			throw new CoreException(image.getAccommodation().getMember().getId().equals(memberId)
				? ErrorType.INVALID_INPUT
				: ErrorType.IMAGE_NOT_FOUND);
		}

		accommodationImageWriter.delete(image);

		boolean thumbnailChanged = image.getImageUrl().equals(accommodation.getThumbnailUrl())
			&& accommodationImageWriter.refreshThumbnail(accommodation);
		publishReindexEventIfNeeded(accommodation, thumbnailChanged);
		// DB 롤백 시 원본 객체가 유실되지 않도록 실제 삭제는 커밋 이후로 미룬다.
		applicationEventPublisher.publishEvent(new ImageDeletionRequested(image.getImageUrl()));

		cacheInvalidationPublisher.publish(
			accommodationId, AccommodationDetailCacheInvalidationReason.IMAGE);
	}

	private void validateImageFile(MultipartFile file) {
		if (file.isEmpty()) {
			throw new CoreException(ErrorType.EMPTY_IMAGE_FILE);
		}

		if (file.getSize() > MAX_IMAGE_SIZE) {
			throw new CoreException(ErrorType.UPLOAD_SIZE_EXCEEDED);
		}

		String contentType = file.getContentType();
		if (contentType == null || (!contentType.equals(IMAGE_JPEG) && !contentType.equals(IMAGE_PNG))) {
			throw new CoreException(ErrorType.INVALID_IMAGE_FORMAT);
		}
	}

	private void publishReindexEventIfNeeded(
		Accommodation accommodation,
		boolean thumbnailChanged) {
		if (thumbnailChanged && accommodation.getStatus() == AccommodationStatus.PUBLISHED) {
			searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
		}
	}
}
