package kr.kro.airbob.core.api.controller.v1.image.request;

import java.util.List;
import java.util.UUID;

import org.hibernate.validator.constraints.UniqueElements;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.support.validation.ListSizeFirst;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 숙소와 리뷰가 함께 쓰는 이미지 업로드 요청 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ImageRequestDto {

	// 붙일 수 있는 사진 수(숙소 30장, 리뷰 10장)가 아니라 항목 검증에 드는 메모리와 시간을 막는 상한
	// 사진 수를 조금 넘긴 요청은 여기서 걸리지 않고 IMAGE_LIMIT_EXCEEDED로 거절
	private static final int LIST_MAX_SIZE = 100;

	public record IssueImageUploads(
		@NotEmpty(message = "파일을 1개 이상 보내야 합니다.") @Size(max = LIST_MAX_SIZE, groups = ListSizeFirst.ListSize.class, message = "{max}개 이하여야 합니다.") List<@NotNull @Valid ImageFileInfo> files) {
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
		@NotEmpty(message = "업로드 ID를 1개 이상 보내야 합니다.") @Size(max = LIST_MAX_SIZE, groups = ListSizeFirst.ListSize.class, message = "{max}개 이하여야 합니다.") @UniqueElements(message = "같은 업로드 ID를 두 번 보낼 수 없습니다.") List<@NotNull UUID> uploadIds) {
	}
}
