package kr.kro.airbob.core.domain.review;

import java.util.ArrayList;
import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.core.domain.image.ImageFileValidator;
import kr.kro.airbob.core.domain.image.ImageStorageTransactionEvents.ImageUploaded;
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
	private final S3ImageUploader s3ImageUploader;
	private final ApplicationEventPublisher applicationEventPublisher;
	private final PlatformTransactionManager transactionManager;

	/**
	 * 이미지를 저장소에 올려 리뷰에 붙이고 이번 요청으로 추가한 이미지 반환
	 * 모든 파일의 빈 파일·크기·형식 검사를 리뷰 조회(작성자 확인)와 업로드 전에 마쳐, 하나라도 틀리면 아무것도 올리지 않음
	 * 파일 전송은 트랜잭션 밖에서 해 몇 초 걸려도 DB 연결을 잡지 않음
	 * 그사이 리뷰가 삭제되거나 이미지가 늘 수 있어, 저장할 때 리뷰를 잠그고 다시 확인
	 */
	public List<StoredImage> uploadReviewImages(Long reviewId, List<MultipartFile> images, Long memberId) {
		images.forEach(ImageFileValidator::validate);
		validateUploadable(reviewId, images.size(), memberId);
		return attach(reviewId, transfer(images, "reviews/" + reviewId), memberId);
	}

	/**
	 * 게시 리뷰부터 확인(없거나 남의 리뷰, 삭제·숨김 리뷰면 404 V001), 그다음 이미지(없거나 남의 이미지면 404 I004)
	 * 본인의 다른 리뷰 이미지면 400(C009)
	 * 첫 조회가 리뷰 행 잠금이라 같은 이미지를 동시에 지워도 늦은 요청은 이미 지워진 상태를 봄
	 */
	@Transactional
	public void deleteReviewImage(Long reviewId, Long imageId, Long memberId) {
		reviewReader.readPublishedByAuthorForUpdate(reviewId, memberId);
		ReviewImage image = reviewImageReader.readByAuthor(imageId, memberId);
		if (!image.getReview().getId().equals(reviewId)) {
			throw new CoreException(ErrorType.INVALID_INPUT);
		}
		reviewImageWriter.delete(image);
	}

	private void validateUploadable(Long reviewId, int addedCount, Long memberId) {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setReadOnly(true);
		transaction.executeWithoutResult(status -> {
			reviewReader.readPublishedByAuthor(reviewId, memberId);
			validateImageCount(reviewId, addedCount);
		});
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
	 * 저장이 롤백되면 올린 파일 삭제(ImageStorageTransactionEventListener)
	 * 커밋 결과를 알 수 없는 실패에서는 연결이 저장됐을 수 있어 파일을 지우지 않음
	 */
	private List<StoredImage> attach(Long reviewId, List<String> imageUrls, Long memberId) {
		try {
			return new TransactionTemplate(transactionManager).execute(status -> {
				imageUrls.forEach(imageUrl -> applicationEventPublisher.publishEvent(new ImageUploaded(imageUrl)));
				Review review = reviewReader.readPublishedByAuthorForUpdate(reviewId, memberId);
				validateImageCount(reviewId, imageUrls.size());
				return reviewImageWriter.addAll(review, imageUrls);
			});
		} catch (CannotCreateTransactionException e) {
			// 트랜잭션을 시작하지 못하면 롤백 이벤트도 없어 직접 삭제
			imageUrls.forEach(s3ImageUploader::delete);
			throw e;
		}
	}

	private void validateImageCount(Long reviewId, int addedCount) {
		if (reviewImageReader.countByReviewId(reviewId) + addedCount > MAX_IMAGES_PER_REVIEW) {
			throw new CoreException(ErrorType.IMAGE_LIMIT_EXCEEDED);
		}
	}
}
