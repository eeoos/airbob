package kr.kro.airbob.core.domain.coupon.promotion;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.core.domain.image.ImageFileValidator;
import kr.kro.airbob.core.domain.image.ImageUploads;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.domain.image.PresignedImageUploader;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import lombok.RequiredArgsConstructor;

/** 관리자의 이벤트 이미지 업로드 */
@Service
@RequiredArgsConstructor
public class PromotionImageService {

	private final PromotionReader promotionReader;
	private final S3ImageUploader s3ImageUploader;
	private final PresignedImageUploader presignedImageUploader;
	private final PlatformTransactionManager transactionManager;

	/** 파일 검사와 이벤트 확인을 마친 뒤 이미지 한 장의 업로드 주소 발급, 이벤트의 이미지는 확정할 때까지 그대로 */
	public ImageUploads issueImageUpload(Long promotionId, NewImageUpload file) {
		ImageFileValidator.validate(file);
		promotionReader.read(promotionId);
		return presignedImageUploader.issue(toDirName(promotionId), List.of(file));
	}

	/**
	 * 이미지를 저장소에 올려 이벤트의 이미지를 바꾸고 새 주소 반환
	 * 파일 검사와 이벤트 확인을 업로드 전에 마쳐, 받을 수 없는 요청이면 아무것도 올리지 않음
	 * 파일 전송은 트랜잭션 밖에서 해 몇 초 걸려도 DB 연결을 잡지 않음
	 * 앞 이미지의 파일은 바꾼 것이 커밋된 뒤 지움(실패는 기록만)
	 */
	public String uploadImage(Long promotionId, MultipartFile image) {
		ImageFileValidator.validate(image);
		promotionReader.read(promotionId);
		String imageUrl = s3ImageUploader.upload(image, toDirName(promotionId));
		String replacedImageUrl = replaceImage(promotionId, imageUrl);
		if (replacedImageUrl != null) {
			s3ImageUploader.delete(replacedImageUrl);
		}
		return imageUrl;
	}

	/**
	 * 이벤트 행을 잠가 동시에 온 수정이나 업로드와 서로의 변경을 지우지 않음
	 * 이미지를 바꾸기 전에 실패하면 커밋되지 않은 것이 확실하므로 올린 파일 삭제
	 * 바꾼 뒤의 실패는 커밋됐는데 DB 응답만 잃었을 수 있어, 이벤트가 쓰는 파일을 지우지 않도록 남김
	 */
	private String replaceImage(Long promotionId, String imageUrl) {
		AtomicBoolean replaced = new AtomicBoolean();
		try {
			return new TransactionTemplate(transactionManager).execute(status -> {
				String replacedImageUrl = promotionReader.readForUpdate(promotionId).replaceImage(imageUrl);
				replaced.set(true);
				return replacedImageUrl;
			});
		} catch (RuntimeException e) {
			if (!replaced.get()) {
				s3ImageUploader.delete(imageUrl);
			}
			throw e;
		}
	}

	private static String toDirName(Long promotionId) {
		return "promotions/" + promotionId;
	}
}
