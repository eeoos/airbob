package kr.kro.airbob;

import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.ContextConfiguration;

import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 공유 MySQL·Redis 컨테이너를 쓰는 @SpringBootTest 테스트의 기반
 * 컨텍스트 생성 전 컨테이너 주소를 속성으로 등록, 각 테스트 클래스 시작 전 DB·Redis 정리
 * 컨테이너를 쓰지 않는 ContextTest 하위 클래스(업로드 HTTP 테스트 등)는 바꾸지 않으려고 ContextTest와 분리
 */
@ContextConfiguration(initializers = SharedContainers.PropertiesInitializer.class)
@ExtendWith(SharedContainers.CleanupExtension.class)
public abstract class ContainerContextTest extends ContextTest {}
