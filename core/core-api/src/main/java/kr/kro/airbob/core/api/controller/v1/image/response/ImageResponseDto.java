package kr.kro.airbob.core.api.controller.v1.image.response;

import java.util.List;

import kr.kro.airbob.core.domain.image.Image;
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

}
