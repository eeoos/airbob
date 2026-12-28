package kr.kro.airbob.core.domain.image;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.client.s3.S3StorageClient;

@ExtendWith(MockitoExtension.class)
class S3ImageUploaderGuardTest {

	@Mock
	private S3StorageClient s3StorageClient;

	@Test
	void disabledUploaderRejectsCopyBeforeTouchingS3() {
		S3ImageUploader uploader = new S3ImageUploader(s3StorageClient, false, "airbob-images",
			"https://cdn.example.com");
		ObjectHead head = new ObjectHead(new byte[] {1}, 1, "image/png", "etag");

		assertThatThrownBy(() -> uploader.copy("uploads/lab/image", head, "lab"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("S3 writes are disabled");

		then(s3StorageClient).shouldHaveNoInteractions();
	}

	@Test
	void disabledUploaderIgnoresDeleteBeforeTouchingS3() {
		S3ImageUploader uploader = new S3ImageUploader(s3StorageClient, false, "airbob-images",
			"https://cdn.example.com");

		uploader.delete("https://cdn.example.com/lab/image.png");

		then(s3StorageClient).shouldHaveNoInteractions();
	}
}
