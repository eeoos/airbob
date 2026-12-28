package kr.kro.airbob.core.domain.review;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.image.ImageFileValidator;
import kr.kro.airbob.core.domain.image.ImageUploads;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.domain.image.PresignedImageUploader;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ReviewImageService {

	private static final int MAX_IMAGES_PER_REVIEW = 10;

	private final ReviewReader reviewReader;
	private final ReviewImageReader reviewImageReader;
	private final ReviewImageWriter reviewImageWriter;
	private final PresignedImageUploader presignedImageUploader;
	private final S3ImageUploader s3ImageUploader;
	private final PlatformTransactionManager transactionManager;

	/**
	 * 브라우저가 이미지를 저장소에 직접 올릴 주소를 파일마다 발급, 리뷰의 이미지는 그대로
	 * 모든 파일의 형식과 크기를 리뷰 조회(작성자 확인)보다 먼저 검사해, 하나라도 틀리면 아무 주소도 발급하지 않음
	 */
	public ImageUploads issueImageUploads(Long reviewId, List<NewImageUpload> files, Long memberId) {
		files.forEach(ImageFileValidator::validate);
		validateAttachable(reviewId, files.size(), memberId);
		return presignedImageUploader.issue(toDirName(reviewId), files);
	}

	/**
	 * 올라온 파일을 검사해 리뷰에 붙이고 이번에 붙인 이미지를 업로드 ID 순서로 반환
	 * 남의 리뷰로 온 요청이 저장소까지 가지 않게 리뷰와 이미지 수부터 확인
	 * 파일은 트랜잭션 밖에서 옮겨 몇 초 걸려도 DB 연결을 잡지 않음
	 */
	public List<StoredImage> confirmImages(Long reviewId, List<UUID> uploadIds, Long memberId) {
		validateAttachable(reviewId, uploadIds.size(), memberId);
		return presignedImageUploader.confirm(toDirName(reviewId), uploadIds,
			imageUrls -> attach(reviewId, imageUrls, memberId));
	}

	/**
	 * 게시 리뷰부터 확인(없거나 남의 리뷰, 삭제된 리뷰면 404 V001), 그다음 이미지(없거나 남의 이미지면 404 I004)
	 * 본인의 다른 리뷰 이미지면 400(C009)
	 * 첫 조회가 리뷰 행 잠금이라 같은 이미지를 동시에 지워도 늦은 요청은 이미 지워진 상태를 봄
	 * 저장소 파일은 삭제가 커밋된 뒤 트랜잭션 밖에서 한 번만 지움(실패는 기록만)
	 * 커밋이 실패하거나 결과를 모르면 파일을 남김
	 */
	public void deleteReviewImage(Long reviewId, Long imageId, Long memberId) {
		String imageUrl = new TransactionTemplate(transactionManager).execute(status -> {
			reviewReader.readPublishedByAuthorForUpdate(reviewId, memberId);
			ReviewImage image = reviewImageReader.readByAuthor(imageId, memberId);
			if (!image.getReview().getId().equals(reviewId)) {
				throw new CoreException(ErrorType.INVALID_INPUT);
			}
			reviewImageWriter.delete(image);
			return image.getImageUrl();
		});
		s3ImageUploader.delete(imageUrl);
	}

	private void validateAttachable(Long reviewId, int addedCount, Long memberId) {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setReadOnly(true);
		transaction.executeWithoutResult(status -> {
			reviewReader.readPublishedByAuthor(reviewId, memberId);
			validateImageCount(reviewId, addedCount);
		});
	}

	/** 파일을 옮기는 사이 리뷰가 삭제되거나 이미지가 늘 수 있어, 리뷰를 잠그고 다시 확인한 뒤 저장 */
	private List<StoredImage> attach(Long reviewId, List<String> imageUrls, Long memberId) {
		Review review = reviewReader.readPublishedByAuthorForUpdate(reviewId, memberId);
		validateImageCount(reviewId, imageUrls.size());
		return reviewImageWriter.addAll(review, imageUrls);
	}

	private void validateImageCount(Long reviewId, int addedCount) {
		if (reviewImageReader.countByReviewId(reviewId) + addedCount > MAX_IMAGES_PER_REVIEW) {
			throw new CoreException(ErrorType.IMAGE_LIMIT_EXCEEDED);
		}
	}

	/** 최종 파일의 경로이자, 다른 리뷰의 업로드와 임시 파일을 나누는 경로 */
	private static String toDirName(Long reviewId) {
		return "reviews/" + reviewId;
	}
}
