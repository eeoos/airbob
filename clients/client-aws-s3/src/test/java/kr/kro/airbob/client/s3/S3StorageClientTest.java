package kr.kro.airbob.client.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.function.Consumer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import io.awspring.cloud.s3.ObjectMetadata;
import io.awspring.cloud.s3.S3Template;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@DisplayName("S3 storage client")
class S3StorageClientTest {

	private final S3Template s3Template = mock(S3Template.class);
	private final S3Client s3Client = mock(S3Client.class);
	private final S3StorageClient client = new S3StorageClient(s3Template, s3Client, "airbob-images");

	@Test
	void uploadSendsTheStreamToTheBucketWithContentTypeAndLength() {
		InputStream content = new ByteArrayInputStream(new byte[] {1, 2, 3});

		client.upload("reviews/7/abc.png", content, "image/png", 3L);

		ArgumentCaptor<ObjectMetadata> metadata = ArgumentCaptor.forClass(ObjectMetadata.class);
		then(s3Template).should().upload(eq("airbob-images"), eq("reviews/7/abc.png"), eq(content), metadata.capture());
		assertThat(metadata.getValue().getContentType()).isEqualTo("image/png");
		assertThat(metadata.getValue().getContentLength()).isEqualTo(3L);
	}

	@Test
	void deleteRemovesTheKeyFromTheBucket() {
		client.delete("reviews/7/abc.png");

		then(s3Template).should().deleteObject("airbob-images", "reviews/7/abc.png");
	}

	@Test
	@DisplayName("앞부분을 읽다가 권한 없음(403)을 받으면 없는 파일로 보지 않고 그대로 던진다")
	void readHeadPropagatesOtherFailures() {
		S3Exception denied = failure(403);
		given(s3Client.getObjectAsBytes(anyGetRequest())).willThrow(denied);

		assertThatThrownBy(() -> client.readHead("uploads/reviews/7/abc", 8)).isSameAs(denied);
	}

	@ParameterizedTest
	@ValueSource(ints = {403, 500, 503})
	@DisplayName("복사하다가 받은 다른 실패(403, 5xx)는 바뀐 파일로 보지 않고 그대로 던진다")
	void copyPropagatesOtherFailures(int statusCode) {
		S3Exception failure = failure(statusCode);
		given(s3Client.copyObject(anyCopyRequest())).willThrow(failure);

		assertThatThrownBy(() -> client.copyIfUnchanged("uploads/reviews/7/abc", "etag", "reviews/7/abc.png",
			"image/png")).isSameAs(failure);
	}

	private static Consumer<GetObjectRequest.Builder> anyGetRequest() {
		return any();
	}

	private static Consumer<CopyObjectRequest.Builder> anyCopyRequest() {
		return any();
	}

	private static S3Exception failure(int statusCode) {
		return (S3Exception)S3Exception.builder().statusCode(statusCode).message("failure").build();
	}
}
