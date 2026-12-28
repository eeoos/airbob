package kr.kro.airbob.core.api.controller.v1.image.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import kr.kro.airbob.core.domain.image.Image;
import kr.kro.airbob.core.domain.image.ImageUpload;
import kr.kro.airbob.core.domain.image.ImageUploads;
import kr.kro.airbob.core.domain.image.StoredImage;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ImageResponseDto {

	@Builder
	public record ImageInfo(
		Long id,
		String imageUrl) {
		public static ImageInfo from(Image image) {
			return ImageInfo.builder()
				.id(image.getId())
				.imageUrl(image.getImageUrl())
				.build();
		}

		public static ImageInfo from(StoredImage image) {
			return new ImageInfo(image.id(), image.imageUrl());
		}
	}

	@Builder
	public record ImageUploadResult(
		List<ImageInfo> uploadedImages) {
		public static ImageUploadResult from(List<ImageInfo> imageInfos) {
			return ImageUploadResult.builder()
				.uploadedImages(imageInfos)
				.build();
		}
	}

	/** 요청한 파일 순서의 업로드 주소와 함께 만료되는 시각 */
	public record IssueImageUploads(
		List<ImageUploadInfo> uploads,
		Instant expiresAt) {
		public static IssueImageUploads from(ImageUploads issued) {
			return new IssueImageUploads(issued.uploads().stream().map(ImageUploadInfo::from).toList(),
				issued.expiresAt());
		}
	}

	public record ImageUploadInfo(
		UUID uploadId,
		String uploadUrl) {
		public static ImageUploadInfo from(ImageUpload upload) {
			return new ImageUploadInfo(upload.uploadId(), upload.uploadUrl());
		}
	}
}
