package kr.kro.airbob.core.domain.review;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ReviewImageService {

	public static final int MAX_IMAGE_SIZE = 10 * 1024 * 1024;
	public static final String IMAGE_JPEG = "image/jpeg";
	public static final String IMAGE_PNG = "image/png";

	private final ReviewReader reviewReader;
	private final ReviewImageReader reviewImageReader;
	private final ReviewImageWriter reviewImageWriter;
	private final S3ImageUploader s3ImageUploader;

	/**
	 * 이미지를 저장소에 올려 리뷰에 붙이고 이번 요청으로 추가한 이미지 반환
	 * 모든 파일의 빈 파일·크기·형식 검사를 리뷰 조회(작성자 확인)와 업로드 전에 마쳐, 하나라도 틀리면 아무것도 올리지 않음
	 */
	@Transactional
	public List<StoredImage> uploadReviewImages(Long reviewId, List<MultipartFile> images, Long memberId) {
		images.forEach(this::validateImageFile);
		Review review = reviewReader.readPublishedByAuthor(reviewId, memberId);

		List<String> imageUrls = new ArrayList<>();

		for (MultipartFile image : images) {
			try {
				String dirName = "reviews/" + reviewId;
				imageUrls.add(s3ImageUploader.upload(image, dirName));
			} catch (IOException e) {
				throw new CoreException(ErrorType.IMAGE_UPLOAD_FAILED, e);
			}
		}

		return reviewImageWriter.addAll(review, imageUrls);
	}

	/**
	 * 리뷰부터 확인(없거나 남의 리뷰면 404 V001), 그다음 이미지(없거나 남의 이미지면 404 I004)
	 * 본인의 다른 리뷰 이미지면 400(C009), 삭제·숨김 리뷰의 이미지도 작성자는 지울 수 있음
	 */
	@Transactional
	public void deleteReviewImage(Long reviewId, Long imageId, Long memberId) {
		reviewReader.readByAuthor(reviewId, memberId);
		ReviewImage image = reviewImageReader.readByAuthor(imageId, memberId);

		if (!image.getReview().getId().equals(reviewId)) {
			throw new CoreException(ErrorType.INVALID_INPUT);
		}

		s3ImageUploader.delete(image.getImageUrl());

		reviewImageWriter.delete(image);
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
}
