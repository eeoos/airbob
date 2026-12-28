package kr.kro.airbob.core.domain.image;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;

import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 숙소·리뷰·쿠폰 이벤트에 올리는 이미지 파일의 공통 검사 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ImageFileValidator {

	private static final int MAX_IMAGE_SIZE = 10 * 1024 * 1024;
	private static final byte[] JPEG_SIGNATURE = {(byte)0xFF, (byte)0xD8, (byte)0xFF};
	private static final byte[] PNG_SIGNATURE = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

	/** 형식 검사에 필요한 파일 앞부분의 바이트 수 */
	static final int SIGNATURE_LENGTH = PNG_SIGNATURE.length;

	/** 앱이 직접 받은 파일의 형식·크기와 서명 검사 */
	public static void validate(MultipartFile file) {
		validate(file.getContentType(), file.getSize());
		validateSignature(readFirstBytes(file));
	}

	/** 올리기 전에 알린 형식과 크기의 검사, 내용은 올라온 뒤 확정할 때 검사 */
	public static void validate(NewImageUpload file) {
		validate(file.contentType(), file.size());
	}

	/** 저장소에 올라온 파일의 형식·크기와 서명 검사 */
	static void validate(ObjectHead head) {
		validate(head.contentType(), head.size());
		validateSignature(head.firstBytes());
	}

	/** 빈 파일은 EMPTY_IMAGE_FILE, 10MiB 초과는 UPLOAD_SIZE_EXCEEDED, JPEG·PNG가 아니면 INVALID_IMAGE_FORMAT */
	private static void validate(String contentType, long size) {
		if (size < 1) {
			throw new CoreException(ErrorType.EMPTY_IMAGE_FILE);
		}
		if (size > MAX_IMAGE_SIZE) {
			throw new CoreException(ErrorType.UPLOAD_SIZE_EXCEEDED);
		}
		if (!"image/jpeg".equals(contentType) && !"image/png".equals(contentType)) {
			throw new CoreException(ErrorType.INVALID_IMAGE_FORMAT);
		}
	}

	/**
	 * Content-Type은 보내는 쪽이 적는 값이라 파일 앞부분의 서명도 확인
	 * 둘 다 JPEG나 PNG이기만 하면 되고 서로 같은 형식인지는 보지 않음
	 */
	private static void validateSignature(byte[] firstBytes) {
		if (!startsWith(firstBytes, JPEG_SIGNATURE) && !startsWith(firstBytes, PNG_SIGNATURE)) {
			throw new CoreException(ErrorType.INVALID_IMAGE_FORMAT);
		}
	}

	private static byte[] readFirstBytes(MultipartFile file) {
		try (InputStream content = file.getInputStream()) {
			return content.readNBytes(SIGNATURE_LENGTH);
		} catch (IOException e) {
			throw new UncheckedIOException("Failed to read the signature of the uploaded image", e);
		}
	}

	private static boolean startsWith(byte[] firstBytes, byte[] signature) {
		return firstBytes.length >= signature.length
			&& Arrays.equals(firstBytes, 0, signature.length, signature, 0, signature.length);
	}
}
