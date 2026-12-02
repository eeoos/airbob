package kr.kro.airbob.test.api;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * REST Docs 테스트의 공통 부모
 * {@code restdocs} 태그로 일반 {@code test} 태스크에서 제외하고 {@code restDocsTest} 태스크에서 실행
 * 최상위 테스트 클래스 종료 시 그 클래스가 확인한 오류를 operation별 표로 작성({@link DocumentedErrors})
 */
@Tag("restdocs")
@ExtendWith(DocumentedErrorsExtension.class)
public abstract class RestDocsTest {}
