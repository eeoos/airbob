package kr.kro.airbob.core.support.test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.awspring.cloud.s3.S3Template;
import kr.kro.airbob.core.domain.search.repository.AccommodationSearchRepository;

/**
 * 앱 전체 컨텍스트를 띄우는 테스트에서 Elasticsearch와 S3 빈을 목으로 바꾼다. 테스트 환경에는 두 외부 시스템이 없다.
 * 목은 컨텍스트의 빈이 되므로, 스텁이 필요한 테스트는 {@code @Autowired}로 받는다.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@MockitoBean(types = {ElasticsearchClient.class, ElasticsearchOperations.class, AccommodationSearchRepository.class,
	S3Template.class})
public @interface MockElasticsearchAndS3{}
