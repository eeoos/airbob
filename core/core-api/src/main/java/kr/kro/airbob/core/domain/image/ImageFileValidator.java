package kr.kro.airbob.core.domain.image;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;

import org.springframework.web.multipart.MultipartFile;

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

	/**
	 * 빈 파일은 EMPTY_IMAGE_FILE, 10MiB 초과는 UPLOAD_SIZE_EXCEEDED, JPEG·PNG가 아니면 INVALID_IMAGE_FORMAT
	 * Content-Type은 보내는 쪽이 적는 값이라 파일 앞부분의 서명도 확인
	 * 둘 다 JPEG나 PNG이기만 하면 되고 서로 같은 형식인지는 보지 않음
	 */
	public static void validate(MultipartFile file) {
		if (file.isEmpty()) {
			throw new CoreException(ErrorType.EMPTY_IMAGE_FILE);
		}
		if (file.getSize() > MAX_IMAGE_SIZE) {
			throw new CoreException(ErrorType.UPLOAD_SIZE_EXCEEDED);
		}
		if (!hasImageContentType(file) || !hasImageSignature(file)) {
			throw new CoreException(ErrorType.INVALID_IMAGE_FORMAT);
		}
	}

	private static boolean hasImageContentType(MultipartFile file) {
		return "image/jpeg".equals(file.getContentType()) || "image/png".equals(file.getContentType());
	}

	private static boolean hasImageSignature(MultipartFile file) {
		try (InputStream content = file.getInputStream()) {
			byte[] head = content.readNBytes(PNG_SIGNATURE.length);
			return startsWith(head, JPEG_SIGNATURE) || startsWith(head, PNG_SIGNATURE);
		} catch (IOException e) {
			throw new UncheckedIOException("Failed to read the signature of the uploaded image", e);
		}
	}

	private static boolean startsWith(byte[] head, byte[] signature) {
		return head.length >= signature.length
			&& Arrays.equals(head, 0, signature.length, signature, 0, signature.length);
	}
}
