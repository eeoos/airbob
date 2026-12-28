package kr.kro.airbob.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.awspring.cloud.s3.S3Template;
import kr.kro.airbob.core.domain.search.AccommodationDocumentReader;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * 앱 전체 컨텍스트를 띄우는 테스트에서 Elasticsearch와 S3 빈을 목으로 교체(테스트 환경에는 두 외부 시스템이 없음)
 * 목은 컨텍스트의 빈이 되므로 스텁이 필요한 테스트는 {@code @Autowired}로 받음
 * Elasticsearch 클라이언트는 색인 저장용과 검색 조회 전용(비동기) 둘이라 이름으로 교체, 검색 조회 전용은 {@code @Qualifier}로 받음
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@MockitoBean(types = {ElasticsearchOperations.class, S3Template.class, S3Client.class})
@MockitoBean(name = "elasticsearchClient", types = ElasticsearchClient.class)
@MockitoBean(name = AccommodationDocumentReader.SEARCH_CLIENT, types = ElasticsearchAsyncClient.class)
public @interface MockElasticsearchAndS3{}
