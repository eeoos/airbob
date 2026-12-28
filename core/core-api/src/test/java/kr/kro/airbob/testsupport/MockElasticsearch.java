package kr.kro.airbob.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import kr.kro.airbob.core.domain.search.AccommodationDocumentReader;

/**
 * 앱 전체 컨텍스트를 띄우는 테스트에서 Elasticsearch 빈만 목으로 교체
 * 이미지 저장소는 {@link ImageStorageContainer}를 쓰거나 {@link MockS3}를 함께 붙임, 둘 다 목이면 {@link MockElasticsearchAndS3}
 * 클라이언트는 색인 저장용과 검색 조회 전용(비동기) 둘이라 이름으로 교체, 검색 조회 전용은 {@code @Qualifier}로 받음
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@MockitoBean(types = ElasticsearchOperations.class)
@MockitoBean(name = "elasticsearchClient", types = ElasticsearchClient.class)
@MockitoBean(name = AccommodationDocumentReader.SEARCH_CLIENT, types = ElasticsearchAsyncClient.class)
public @interface MockElasticsearch{}
