package kr.kro.airbob.client.s3;

import java.io.InputStream;
import java.time.Duration;
import java.util.Optional;

import io.awspring.cloud.s3.ObjectMetadata;
import io.awspring.cloud.s3.S3Template;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.MetadataDirective;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * S3 버킷 하나의 객체 전송: 키로 올리기, 올릴 주소 서명, 앞부분 읽기, 복사, 삭제
 *
 * <p>키 이름과 공개 주소는 정하지 않음, 둘 사이의 변환은 부르는 쪽 몫
 * S3 실패는 {@link io.awspring.cloud.s3.S3Exception}이나 AWS SDK의 런타임 예외로 전달
 */
public class S3StorageClient {

	private static final int NOT_FOUND = 404;
	private static final int PRECONDITION_FAILED = 412;

	private final S3Template s3Template;
	private final S3Client s3Client;
	private final String bucket;

	public S3StorageClient(S3Template s3Template, S3Client s3Client, String bucket) {
		this.s3Template = s3Template;
		this.s3Client = s3Client;
		this.bucket = bucket;
	}

	public void upload(String key, InputStream content, String contentType, long contentLength) {
		s3Template.upload(bucket, key, content, toMetadata(contentType, contentLength));
	}

	/**
	 * 서명한 형식과 크기의 파일만 PUT으로 받는 주소, 저장소를 부르지 않음
	 */
	public String signUpload(String key, String contentType, long contentLength, Duration validFor) {
		return s3Template.createSignedPutURL(bucket, key, validFor, toMetadata(contentType, contentLength), null)
			.toString();
	}

	/**
	 * 범위 읽기 한 번으로 앞의 length바이트와 객체의 정보를 함께 읽음, 객체가 없으면 빈 값
	 */
	public Optional<ObjectHead> readHead(String key, int length) {
		try {
			ResponseBytes<GetObjectResponse> object = s3Client.getObjectAsBytes(
				get -> get.bucket(bucket).key(key).range("bytes=0-" + (length - 1)));
			GetObjectResponse response = object.response();
			return Optional.of(new ObjectHead(object.asByteArray(), parseTotalSize(response.contentRange()),
				response.contentType(), response.eTag()));
		} catch (NoSuchKeyException exception) {
			return Optional.empty();
		}
	}

	/**
	 * 원본의 ETag가 그대로일 때만 복사, 그사이 바뀌었거나 지워졌으면 복사하지 않고 false
	 * 원본의 메타데이터는 옮기지 않고 Content-Type만 새로 적음
	 */
	public boolean copyIfUnchanged(String sourceKey, String eTag, String targetKey, String contentType) {
		try {
			s3Client.copyObject(copy -> copy
				.sourceBucket(bucket).sourceKey(sourceKey).copySourceIfMatch(eTag)
				.destinationBucket(bucket).destinationKey(targetKey)
				.metadataDirective(MetadataDirective.REPLACE).contentType(contentType));
			return true;
		} catch (S3Exception exception) {
			if (exception.statusCode() == PRECONDITION_FAILED || exception.statusCode() == NOT_FOUND) {
				return false;
			}
			throw exception;
		}
	}

	public void delete(String key) {
		s3Template.deleteObject(bucket, key);
	}

	/** Content-Range(bytes 0-7/1000)의 전체 크기 */
	private static long parseTotalSize(String contentRange) {
		return Long.parseLong(contentRange.substring(contentRange.lastIndexOf('/') + 1));
	}

	private static ObjectMetadata toMetadata(String contentType, long contentLength) {
		return ObjectMetadata.builder()
			.contentType(contentType)
			.contentLength(contentLength)
			.build();
	}
}
