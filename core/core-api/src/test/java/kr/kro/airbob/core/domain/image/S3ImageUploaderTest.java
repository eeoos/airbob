package kr.kro.airbob.core.domain.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import ch.qos.logback.classic.Level;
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

	@ParameterizedTest(name = "{0} 이름의 {1} → .{2}")
	@MethodSource("fileNamesAndContentTypes")
	@DisplayName("저장 키의 확장자는 원래 파일 이름과 관계없이 검증한 Content-Type에서 정한다")
	void takesTheKeyExtensionFromTheContentType(String fileName, String contentType, String extension)
		throws Exception {
		MockMultipartFile file = new MockMultipartFile("images", fileName, contentType, new byte[] {1, 2, 3});

		String url = uploader.upload(file, "reviews/7");

		ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
		then(s3StorageClient).should().upload(key.capture(), any(InputStream.class), eq(contentType), eq(3L));
		assertThat(key.getValue()).matches("reviews/7/[0-9a-f-]{36}\\." + extension);
		assertThat(url).isEqualTo(CLOUDFRONT + "/" + key.getValue());
	}

	static Stream<Arguments> fileNamesAndContentTypes() {
		return Stream.of(
			Arguments.of("photo.jpeg", "image/jpeg", "jpg"),
			Arguments.of("photo.PNG", "image/jpeg", "jpg"),
			Arguments.of("a." + "x".repeat(200), "image/png", "png"),
			Arguments.of("x.png?a=b", "image/png", "png"),
			Arguments.of("no-extension", "image/png", "png"),
			Arguments.of(null, "image/jpeg", "jpg"));
	}

	@Test
	@DisplayName("검증하지 않은 Content-Type이면 저장하지 않고 IllegalArgumentException으로 거절한다")
	void rejectsUnvalidatedContentTypes() {
		MockMultipartFile file = new MockMultipartFile("images", "photo.gif", "image/gif", new byte[] {1});

		assertThatThrownBy(() -> uploader.upload(file, "reviews/7"))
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

	@Test
	@DisplayName("업로드할 파일을 읽지 못하면 S3 키를 담은 UncheckedIOException으로 원인을 잇고 경고·오류 로그는 남기지 않는다")
	void reportsTheKeyOfAnUnreadableUploadWithoutLogging() throws Exception {
		MultipartFile file = mock(MultipartFile.class);
		IOException readFailure = new IOException("stream closed");
		given(file.getContentType()).willReturn("image/png");
		given(file.getInputStream()).willThrow(readFailure);
		Logger uploaderLogger = (Logger)LoggerFactory.getLogger(S3ImageUploader.class);
		ListAppender<ILoggingEvent> logs = new ListAppender<>();
		logs.start();
		uploaderLogger.addAppender(logs);

		try {
			assertThatThrownBy(() -> uploader.upload(file, "accommodationInfos/1"))
				.isInstanceOf(UncheckedIOException.class)
				.hasMessageContaining("accommodationInfos/1/")
				.hasCause(readFailure);
			assertThat(logs.list).noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN));
		} finally {
			uploaderLogger.detachAppender(logs);
		}
		then(s3StorageClient).should(never()).upload(anyString(), any(), anyString(), anyLong());
	}

	@Test
	@DisplayName("저장소가 실패하면 스트림을 닫고, 저장됐을지 모를 그 파일을 지운 뒤 원래 예외를 그대로 던진다")
	void closesTheStreamAndRemovesTheFileWhenTheStorageFails() throws Exception {
		InputStream content = mock(InputStream.class);
		IllegalStateException storageFailure = new IllegalStateException("storage failure");
		MultipartFile file = mock(MultipartFile.class);
		given(file.getContentType()).willReturn("image/png");
		given(file.getInputStream()).willReturn(content);
		willThrow(storageFailure).given(s3StorageClient)
			.upload(anyString(), any(InputStream.class), anyString(), anyLong());

		assertThatThrownBy(() -> uploader.upload(file, "reviews/7")).isSameAs(storageFailure);

		then(content).should().close();
		ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
		then(s3StorageClient).should().upload(key.capture(), any(InputStream.class), anyString(), anyLong());
		then(s3StorageClient).should().delete(key.getValue());
	}

	@Test
	@DisplayName("파일을 보낸 뒤 스트림을 닫지 못하면 보낸 파일을 지우고 원인을 이은 UncheckedIOException을 던진다")
	void removesTheFileWhenTheStreamCannotBeClosed() throws Exception {
		InputStream content = mock(InputStream.class);
		IOException closeFailure = new IOException("close failure");
		MultipartFile file = mock(MultipartFile.class);
		given(file.getContentType()).willReturn("image/png");
		given(file.getInputStream()).willReturn(content);
		willThrow(closeFailure).given(content).close();

		assertThatThrownBy(() -> uploader.upload(file, "reviews/7"))
			.isInstanceOf(UncheckedIOException.class)
			.hasCause(closeFailure);

		ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
		then(s3StorageClient).should().upload(key.capture(), any(InputStream.class), anyString(), anyLong());
		then(s3StorageClient).should().delete(key.getValue());
	}

	private S3ImageUploader uploader() {
		return new S3ImageUploader(s3StorageClient, true, BUCKET, CLOUDFRONT);
	}
}
