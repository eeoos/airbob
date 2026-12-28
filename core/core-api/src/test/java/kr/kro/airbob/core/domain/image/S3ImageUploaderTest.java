package kr.kro.airbob.core.domain.image;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.client.s3.S3StorageClient;

class S3ImageUploaderTest {

	private static final String CLOUDFRONT = "https://cdn.example.com";
	private static final String BUCKET = "airbob-images";

	private final S3StorageClient s3StorageClient = mock(S3StorageClient.class);
	private final S3ImageUploader uploader = uploader();

	@Test
	@DisplayName("검증하지 않은 Content-Type이면 복사하지 않고 IllegalArgumentException으로 거절한다")
	void rejectsUnvalidatedContentTypes() {
		ObjectHead head = new ObjectHead(new byte[] {1}, 1, "image/gif", "etag");

		assertThatThrownBy(() -> uploader.copy("uploads/reviews/7/abc", head, "reviews/7"))
			.isInstanceOf(IllegalArgumentException.class);
		then(s3StorageClient).shouldHaveNoInteractions();
	}

	@Test
	void deleteTurnsACloudFrontUrlIntoItsKey() {
		uploader.delete(CLOUDFRONT + "/reviews/7/abc.png");

		then(s3StorageClient).should().delete("reviews/7/abc.png");
	}

	@Test
	void deleteTurnsALegacyS3UrlIntoItsPath() {
		uploader.delete("https://" + BUCKET + ".s3.ap-northeast-2.amazonaws.com/reviews/7/abc.png");

		then(s3StorageClient).should().delete("reviews/7/abc.png");
	}

	@Test
	void deleteIgnoresUrlsOutsideTheBucket() {
		uploader.delete("https://elsewhere.example.com/reviews/7/abc.png");

		then(s3StorageClient).should(never()).delete(anyString());
	}

	private S3ImageUploader uploader() {
		return new S3ImageUploader(s3StorageClient, true, BUCKET, CLOUDFRONT);
	}
}
