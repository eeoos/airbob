package kr.kro.airbob.core.domain.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("이미지 파일 검사")
class ImageFileValidatorTest {

	private static final int MAX_SIZE = 10 * 1024 * 1024;
	private static final byte[] JPEG = {(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xE0};
	private static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

	static Stream<Arguments> rejectedAnnouncements() {
		return Stream.of(
			Arguments.of("0바이트", "image/jpeg", 0, ErrorType.EMPTY_IMAGE_FILE),
			Arguments.of("음수 크기", "image/jpeg", -1, ErrorType.EMPTY_IMAGE_FILE),
			Arguments.of("형식도 틀린 0바이트", "image/gif", 0, ErrorType.EMPTY_IMAGE_FILE),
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
			Arguments.of("이름만 PNG인 HTML", uploaded("<html></".getBytes(), "image/png")),
			Arguments.of("서명이 중간에 끊긴 PNG", uploaded(Arrays.copyOf(PNG, 7), "image/png")),
			Arguments.of("2바이트 JPEG", uploaded(Arrays.copyOf(JPEG, 2), "image/jpeg")),
			Arguments.of("Content-Type이 GIF", uploaded(PNG, "image/gif")),
			Arguments.of("Content-Type 없음", uploaded(PNG, null)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rejectedObjects")
	@DisplayName("저장소에 올라온 파일은 Content-Type과 앞부분의 서명이 모두 JPEG나 PNG가 아니면 I003으로 거절한다")
	void rejectsUploadedObjects(String label, ObjectHead head) {
		assertThatThrownBy(() -> ImageFileValidator.validate(head)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_IMAGE_FORMAT));
	}

	@Test
	@DisplayName("저장소에 올라온 파일도 10MiB를 넘으면 I009로 거절한다")
	void rejectsOversizedObjects() {
		assertThatThrownBy(() -> ImageFileValidator.validate(new ObjectHead(PNG, MAX_SIZE + 1, "image/png", "etag")))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.UPLOAD_SIZE_EXCEEDED));
	}

	static Stream<Arguments> acceptedObjects() {
		return Stream.of(
			Arguments.of("JPEG", uploaded(JPEG, "image/jpeg")),
			Arguments.of("정확히 10MiB인 PNG", new ObjectHead(PNG, MAX_SIZE, "image/png", "etag")),
			Arguments.of("Content-Type은 JPEG, 내용은 PNG", uploaded(PNG, "image/jpeg")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("acceptedObjects")
	@DisplayName("저장소에 올라온 파일의 Content-Type과 앞부분이 모두 JPEG나 PNG이고 10MiB 이하면 받는다")
	void acceptsUploadedObjects(String label, ObjectHead head) {
		assertThatCode(() -> ImageFileValidator.validate(head)).doesNotThrowAnyException();
	}

	private static ObjectHead uploaded(byte[] firstBytes, String contentType) {
		return new ObjectHead(firstBytes, 1_000, contentType, "etag");
	}
}
