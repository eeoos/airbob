package kr.kro.airbob.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.test.context.bean.override.mockito.MockitoBean;

import io.awspring.cloud.s3.S3Template;
import software.amazon.awssdk.services.s3.S3Client;

/** 이미지 저장소의 파일을 보지 않는 테스트에서 S3 빈을 목으로 교체, 실제 저장소를 호출하지 않음 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@MockitoBean(types = {S3Template.class, S3Client.class})
public @interface MockS3{}
