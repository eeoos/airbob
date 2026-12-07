package kr.kro.airbob;

import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestConstructor;

/**
 * 애플리케이션 컨텍스트를 띄우는 @SpringBootTest 테스트의 기반(템플릿과 같음)
 * context 태그로 unitTest에서 빠지고 contextTest에서 실행
 * 하위 클래스는 자기 @SpringBootTest 설정(속성, 앱 클래스, 웹 환경)을 그대로 둠
 */
@Tag("context")
@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
public abstract class ContextTest {}
