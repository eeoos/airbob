package kr.kro.airbob.core.domain.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("이미지 파일 검사")
class ImageFileValidatorTest {

	private static final int MAX_SIZE = 10 * 1024 * 1024;
	private static final byte[] JPEG = {(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xE0};
	private static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

	static Stream<Arguments> acceptedFiles() {
		return Stream.of(
			Arguments.of("JPEG", file("image/jpeg", JPEG)),
			Arguments.of("PNG", file("image/png", PNG)),
			Arguments.of("Content-Type은 JPEG, 내용은 PNG", file("image/jpeg", PNG)),
			Arguments.of("정확히 10MiB", file("image/png", Arrays.copyOf(PNG, MAX_SIZE))));
	}

	static Stream<Arguments> rejectedFiles() {
		return Stream.of(
			Arguments.of("빈 파일", file("image/png", new byte[0]), ErrorType.EMPTY_IMAGE_FILE),
			Arguments.of("형식도 틀린 빈 파일", file("text/plain", new byte[0]), ErrorType.EMPTY_IMAGE_FILE),
			Arguments.of("10MiB 초과", file("image/png", Arrays.copyOf(PNG, MAX_SIZE + 1)),
				ErrorType.UPLOAD_SIZE_EXCEEDED),
			Arguments.of("Content-Type이 GIF", file("image/gif", PNG), ErrorType.INVALID_IMAGE_FORMAT),
			Arguments.of("Content-Type 없음", file(null, PNG), ErrorType.INVALID_IMAGE_FORMAT),
			Arguments.of("이름만 PNG인 HTML", file("image/png", "<html></html>".getBytes()),
				ErrorType.INVALID_IMAGE_FORMAT),
			Arguments.of("서명이 중간에 끊긴 PNG", file("image/png", Arrays.copyOf(PNG, 7)),
				ErrorType.INVALID_IMAGE_FORMAT),
			Arguments.of("2바이트 JPEG", file("image/jpeg", Arrays.copyOf(JPEG, 2)), ErrorType.INVALID_IMAGE_FORMAT));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("acceptedFiles")
	@DisplayName("Content-Type과 파일 앞부분이 모두 JPEG나 PNG이고 10MiB 이하면 받는다")
	void acceptsImages(String label, MultipartFile file) {
		assertThatCode(() -> ImageFileValidator.validate(file)).doesNotThrowAnyException();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rejectedFiles")
	@DisplayName("빈 파일(I007), 10MiB 초과(I009), JPEG·PNG가 아닌 파일(I003)은 이 순서로 확인해 거절한다")
	void rejectsOtherFiles(String label, MultipartFile file, ErrorType expected) {
		assertThatThrownBy(() -> ImageFileValidator.validate(file)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}

	static Stream<Arguments> rejectedAnnouncements() {
		return Stream.of(
			Arguments.of("0바이트", "image/jpeg", 0, ErrorType.EMPTY_IMAGE_FILE),
			Arguments.of("음수 크기", "image/jpeg", -1, ErrorType.EMPTY_IMAGE_FILE),
			Arguments.of("10MiB보다 1바이트 큼", "image/jpeg", MAX_SIZE + 1, ErrorType.UPLOAD_SIZE_EXCEEDED),
			Arguments.of("GIF", "image/gif", 1, ErrorType.INVALID_IMAGE_FORMAT),
			Arguments.of("형식 없음", null, 1, ErrorType.INVALID_IMAGE_FORMAT));
	}

	@ParameterizedTest(name = "{0} {1}바이트")
	@CsvSource({"image/jpeg, 1", "image/png, 10485760"})
	@DisplayName("알린 형식이 JPEG나 PNG이고 크기가 1바이트부터 10MiB까지면 받는다")
	void acceptsAnnouncedFiles(String contentType, long size) {
		assertThatCode(() -> ImageFileValidator.validate(new NewImageUpload(contentType, size)))
			.doesNotThrowAnyException();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rejectedAnnouncements")
	@DisplayName("알린 크기가 1보다 작으면 I007, 10MiB를 넘으면 I009, 형식이 JPEG·PNG가 아니면 I003으로 거절한다")
	void rejectsAnnouncedFiles(String label, String contentType, long size, ErrorType expected) {
		assertThatThrownBy(() -> ImageFileValidator.validate(new NewImageUpload(contentType, size)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}

	static Stream<Arguments> rejectedObjects() {
		return Stream.of(
			Arguments.of("텍스트", new ObjectHead("plain te".getBytes(), 1_000, "image/jpeg", "etag"),
				ErrorType.INVALID_IMAGE_FORMAT),
			Arguments.of("Content-Type이 GIF", new ObjectHead(PNG, 1_000, "image/gif", "etag"),
				ErrorType.INVALID_IMAGE_FORMAT),
			Arguments.of("10MiB 초과", new ObjectHead(PNG, MAX_SIZE + 1, "image/png", "etag"),
				ErrorType.UPLOAD_SIZE_EXCEEDED));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rejectedObjects")
	@DisplayName("저장소에 올라온 파일은 발급할 때의 검사에 더해 앞부분의 서명까지 확인해 거절한다")
	void rejectsUploadedObjects(String label, ObjectHead head, ErrorType expected) {
		assertThatThrownBy(() -> ImageFileValidator.validate(head)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}

	@Test
	@DisplayName("저장소에 올라온 JPEG와 PNG는 받는다")
	void acceptsUploadedObjects() {
		assertThatCode(() -> {
			ImageFileValidator.validate(new ObjectHead(JPEG, 1_000, "image/jpeg", "etag"));
			ImageFileValidator.validate(new ObjectHead(PNG, MAX_SIZE, "image/png", "etag"));
		}).doesNotThrowAnyException();
	}

	@Test
	@DisplayName("파일을 읽지 못하면 원인을 이은 UncheckedIOException을 던진다")
	void reportsUnreadableFile() throws Exception {
		MultipartFile file = mock(MultipartFile.class);
		IOException readFailure = new IOException("stream closed");
		given(file.getSize()).willReturn(1L);
		given(file.getContentType()).willReturn("image/png");
		given(file.getInputStream()).willThrow(readFailure);

		assertThatThrownBy(() -> ImageFileValidator.validate(file))
			.isInstanceOf(UncheckedIOException.class).hasCause(readFailure);
	}

	private static MultipartFile file(String contentType, byte[] content) {
		return new MockMultipartFile("images", "image.png", contentType, content);
	}
}
