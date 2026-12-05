package kr.kro.airbob.core.domain.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import java.io.IOException;
import java.io.InputStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import kr.kro.airbob.client.s3.S3StorageClient;

class S3ImageUploaderTest {

	private static final String CLOUDFRONT = "https://cdn.example.com";
	private static final String BUCKET = "airbob-images";

	private final S3StorageClient s3StorageClient = mock(S3StorageClient.class);
	private final S3ImageUploader uploader = uploader();

	@Test
	void uploadStoresUnderARandomKeyAndReturnsTheCloudFrontUrl() throws Exception {
		MockMultipartFile file = new MockMultipartFile("file", "room.photo.png", "image/png", new byte[] {1, 2, 3});

		String url = uploader.upload(file, "accommodationInfos/1");

		ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
		then(s3StorageClient).should().upload(key.capture(), any(InputStream.class), eq("image/png"), eq(3L));
		assertThat(key.getValue()).matches("accommodationInfos/1/[0-9a-f-]{36}\\.png");
		assertThat(url).isEqualTo(CLOUDFRONT + "/" + key.getValue());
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

	@Test
	@DisplayName("업로드할 파일을 읽지 못하면 S3 키를 담은 IOException으로 원인을 잇고 로그는 남기지 않는다")
	void reportsTheKeyOfAnUnreadableUploadWithoutLogging() throws Exception {
		MultipartFile file = mock(MultipartFile.class);
		IOException readFailure = new IOException("stream closed");
		given(file.getOriginalFilename()).willReturn("room.png");
		given(file.getInputStream()).willThrow(readFailure);
		Logger uploaderLogger = (Logger)LoggerFactory.getLogger(S3ImageUploader.class);
		ListAppender<ILoggingEvent> logs = new ListAppender<>();
		logs.start();
		uploaderLogger.addAppender(logs);

		try {
			assertThatThrownBy(() -> uploader.upload(file, "accommodationInfos/1"))
				.isInstanceOf(IOException.class)
				.hasMessageContaining("accommodationInfos/1/")
				.hasCause(readFailure);
			assertThat(logs.list).isEmpty();
		} finally {
			uploaderLogger.detachAppender(logs);
		}
		then(s3StorageClient).shouldHaveNoInteractions();
	}

	private S3ImageUploader uploader() {
		return new S3ImageUploader(s3StorageClient, true, BUCKET, CLOUDFRONT);
	}
}
