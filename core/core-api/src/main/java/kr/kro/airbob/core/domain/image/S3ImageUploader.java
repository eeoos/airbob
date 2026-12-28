package kr.kro.airbob.core.domain.image;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import kr.kro.airbob.client.s3.ObjectHead;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.extern.slf4j.Slf4j;

/**
 * 객체 전송은 {@link S3StorageClient}(clients:client-aws-s3)가 맡음
 * 이 어댑터는 쓰기 허용 스위치, 키 이름, 키와 CloudFront URL 사이 변환을 맡음
 */
@Slf4j
@Component
public class S3ImageUploader {

	private final S3StorageClient s3StorageClient;
	private final boolean writeEnabled;
	private final String bucket;
	private final String cloudfrontDomain;

	public S3ImageUploader(S3StorageClient s3StorageClient,
		@Value("${cloud.aws.s3.write-enabled:true}")
		boolean writeEnabled,
		@Value("${cloud.aws.s3.bucket}")
		String bucket,
		@Value("${cloud.cloudfront.domain}")
		String cloudfrontDomain) {
		this.s3StorageClient = s3StorageClient;
		this.writeEnabled = writeEnabled;
		this.bucket = bucket;
		this.cloudfrontDomain = cloudfrontDomain;
	}

	/**
	 * 파일을 저장하고 CloudFront 주소 반환
	 * 실패해도 저장소에는 저장됐을 수 있어(응답만 잃은 경우) 그 파일을 지운 뒤 예외를 던짐
	 */
	public String upload(MultipartFile multipartFile, String dirName) {
		requireWriteEnabled();

		String s3FileName = newFileName(dirName, multipartFile.getContentType());
		String fileUrl = cloudfrontDomain + "/" + s3FileName;

		try (InputStream content = multipartFile.getInputStream()) {
			s3StorageClient.upload(s3FileName, content, multipartFile.getContentType(), multipartFile.getSize());
			return fileUrl;
		} catch (IOException e) {
			delete(fileUrl);
			// 로그는 경계(ApiControllerAdvice)에서 한 번만 남기고, 어느 객체였는지는 예외 메시지로 전달
			throw new UncheckedIOException("Failed to read the file to upload to S3: " + s3FileName, e);
		} catch (RuntimeException e) {
			delete(fileUrl);
			throw e;
		}
	}

	/**
	 * 검사한 임시 파일을 새 이름의 최종 파일로 복사하고 CloudFront 주소 반환
	 * 검사한 뒤 바뀌었거나 지워졌으면 UPLOADED_IMAGE_NOT_FOUND
	 * 저장소가 실패해도 복사는 됐을 수 있어(응답만 잃은 경우) 그 파일을 지운 뒤 예외를 던짐
	 */
	String copy(String temporaryKey, ObjectHead head, String dirName) {
		requireWriteEnabled();

		String s3FileName = newFileName(dirName, head.contentType());
		String fileUrl = cloudfrontDomain + "/" + s3FileName;

		boolean copied;
		try {
			copied = s3StorageClient.copyIfUnchanged(temporaryKey, head.eTag(), s3FileName, head.contentType());
		} catch (RuntimeException e) {
			delete(fileUrl);
			throw e;
		}
		if (!copied) {
			throw new CoreException(ErrorType.UPLOADED_IMAGE_NOT_FOUND);
		}
		return fileUrl;
	}

	public void delete(String fileUrl) {
		if (!writeEnabled) {
			return;
		}

		try {
			String s3FileKey = extractS3KeyFromUrl(fileUrl);
			if (!s3FileKey.isEmpty()) {
				s3StorageClient.delete(s3FileKey);
				log.info("s3 파일 삭제 성공: {}", s3FileKey);
			} else {
				log.warn("s3 파일 삭제 시도 - 유효하지 않은 키: {}", fileUrl);
			}
		} catch (Exception e) {
			log.error("s3 파일 삭제 실패: {}", fileUrl, e);
		}
	}

	void requireWriteEnabled() {
		if (!writeEnabled) {
			throw new IllegalStateException("S3 writes are disabled in this runtime profile");
		}
	}

	private static String newFileName(String dirName, String contentType) {
		return dirName + "/" + UUID.randomUUID() + "." + resolveExtension(contentType);
	}

	// 저장 확장자는 서비스가 검증한 Content-Type(JPEG·PNG)에서 결정
	// 원래 파일 이름은 길이·문자 제한이 없어 키와 image_url(255자)에 넣지 않음
	private static String resolveExtension(String contentType) {
		if ("image/jpeg".equals(contentType)) {
			return "jpg";
		}
		if ("image/png".equals(contentType)) {
			return "png";
		}
		throw new IllegalArgumentException("Unsupported image content type");
	}

	private String extractS3KeyFromUrl(String fileUrl) {
		if (fileUrl == null || !fileUrl.startsWith(cloudfrontDomain)) {
			log.warn("유효하지 않은 이미지 URL 감지: {}", fileUrl);
			// s3 url 형식의 경우 로직
			if (fileUrl != null && fileUrl.contains(bucket) && fileUrl.contains("s3")) {
				try {
					URL url = new URL(fileUrl);
					return url.getPath().substring(1);
				} catch (MalformedURLException e) {
					log.error("잘못된 s3 URL 형식: {}", fileUrl, e);
					return "";
				}
			}
			return "";
		}
		return fileUrl.substring(cloudfrontDomain.length() + 1);
	}
}
