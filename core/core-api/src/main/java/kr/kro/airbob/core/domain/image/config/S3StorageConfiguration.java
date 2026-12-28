package kr.kro.airbob.core.domain.image.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.awspring.cloud.s3.S3Template;
import kr.kro.airbob.client.s3.S3StorageClient;
import software.amazon.awssdk.services.s3.S3Client;

/** S3Template과 S3Client는 spring-cloud-aws 자동 구성(core-api의 spring-cloud-aws-starter-s3)의 빈 */
@Configuration(proxyBeanMethods = false)
public class S3StorageConfiguration {

	@Bean
	public S3StorageClient s3StorageClient(S3Template s3Template, S3Client s3Client,
		@Value("${cloud.aws.s3.bucket}")
		String bucket) {
		return new S3StorageClient(s3Template, s3Client, bucket);
	}
}
