package kr.kro.airbob.core.api.controller.v1.image.request;

import java.util.List;
import java.util.UUID;

import org.hibernate.validator.constraints.UniqueElements;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 숙소와 리뷰가 함께 쓰는 이미지 업로드 요청 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ImageRequestDto {

	public record IssueImageUploads(
		@NotEmpty(message = "파일을 1개 이상 보내야 합니다.") List<@NotNull @Valid ImageFileInfo> files) {
		public List<NewImageUpload> toNewImageUploads() {
			return files.stream().map(ImageFileInfo::toNewImageUpload).toList();
		}
	}

	// 받을 수 있는 형식과 크기는 ImageFileValidator가 판정
	public record ImageFileInfo(
		@NotNull String contentType,
		@NotNull Long size) {
		public NewImageUpload toNewImageUpload() {
			return new NewImageUpload(contentType, size);
		}
	}

	public record ConfirmImages(
		@NotEmpty(message = "업로드 ID를 1개 이상 보내야 합니다.") @UniqueElements(message = "같은 업로드 ID를 두 번 보낼 수 없습니다.") List<@NotNull UUID> uploadIds) {
	}
}
