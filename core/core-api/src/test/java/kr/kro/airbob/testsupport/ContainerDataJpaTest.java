package kr.kro.airbob.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.core.annotation.AliasFor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;

/**
 * 공유 MySQL·Redis 컨테이너를 쓰는 @DataJpaTest
 * 테스트 DB 교체를 꺼 실제 MySQL 사용, 컨텍스트 생성 전 컨테이너 주소를 속성으로 등록, 각 테스트 클래스 시작 전 DB·Redis 정리
 * 클래스가 끝나면 컨텍스트를 닫음, 재사용 이득이 없고 캐시된 컨텍스트가 DB 연결과 메모리 상태를 쥐어서(코딩 컨벤션 "테스트")
 * properties·showSql은 @DataJpaTest의 같은 속성으로 전달
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Tag("context")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(initializers = SharedContainers.PropertiesInitializer.class)
@ExtendWith(SharedContainers.CleanupExtension.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public @interface ContainerDataJpaTest{

	@AliasFor(annotation = DataJpaTest.class)
	String[] properties() default {};

	@AliasFor(annotation = DataJpaTest.class)
	boolean showSql() default true;
}
