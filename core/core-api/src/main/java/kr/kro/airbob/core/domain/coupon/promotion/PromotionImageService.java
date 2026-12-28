package kr.kro.airbob.core.domain.coupon.promotion;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.image.ImageFileValidator;
import kr.kro.airbob.core.domain.image.ImageUploads;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.domain.image.PresignedImageUploader;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import lombok.RequiredArgsConstructor;

/** 관리자가 저장소에 직접 올리는 이벤트 이미지의 발급과 확정 */
@Service
@RequiredArgsConstructor
public class PromotionImageService {

	private final PromotionReader promotionReader;
	private final PresignedImageUploader presignedImageUploader;
	private final S3ImageUploader s3ImageUploader;

	/** 파일 검사와 이벤트 확인을 마친 뒤 이미지 한 장의 업로드 주소 발급, 이벤트의 이미지는 확정할 때까지 그대로 */
	public ImageUploads issueImageUpload(Long promotionId, NewImageUpload file) {
		ImageFileValidator.validate(file);
		promotionReader.read(promotionId);
		return presignedImageUploader.issue(toDirName(promotionId), List.of(file));
	}

	/**
	 * 올라온 파일을 검사해 이벤트의 이미지로 바꾸고 새 주소 반환
	 * 이벤트가 없으면 저장소를 부르지 않고 거절
	 * 파일을 옮기는 동안 온 수정이나 삭제와 겹치지 않게, 저장할 때 이벤트 행을 잠그고 다시 읽음
	 * 앞 이미지의 파일은 바꾼 것이 커밋된 뒤 지움(실패는 기록만), 커밋됐는지 모르면 이벤트가 쓰고 있을 수 있어 남김
	 */
	public String confirmImage(Long promotionId, UUID uploadId) {
		promotionReader.read(promotionId);
		ImageReplacement replacement = presignedImageUploader.confirm(toDirName(promotionId), List.of(uploadId),
			imageUrls -> replaceImage(promotionId, imageUrls.getFirst()));
		replacement.previousImageUrl().ifPresent(s3ImageUploader::delete);
		return replacement.imageUrl();
	}

	private ImageReplacement replaceImage(Long promotionId, String imageUrl) {
		return new ImageReplacement(imageUrl,
			Optional.ofNullable(promotionReader.readForUpdate(promotionId).replaceImage(imageUrl)));
	}

	private static String toDirName(Long promotionId) {
		return "promotions/" + promotionId;
	}

	/** 새 이미지와 더 쓰지 않는 앞 이미지의 주소, 처음 붙인 이미지면 앞 이미지는 빈 값 */
	private record ImageReplacement(
		String imageUrl,
		Optional<String> previousImageUrl) {
	}
}
