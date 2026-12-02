package kr.kro.airbob.test.api;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * 최상위 테스트 클래스 시작 시 문서화 주인 지정, 종료 시 그 클래스가 문서화한 operation의 오류 표 작성
 * {@code @Nested} 클래스는 감싸는 클래스의 주인을 그대로 사용
 */
public class DocumentedErrorsExtension implements BeforeAllCallback, AfterAllCallback {

	@Override
	public void beforeAll(ExtensionContext context) {
		if (isTopLevel(context)) {
			DocumentedErrors.begin(context.getRequiredTestClass());
		}
	}

	@Override
	public void afterAll(ExtensionContext context) throws IOException {
		if (isTopLevel(context)) {
			DocumentedErrors.writeFor(context.getRequiredTestClass(), getSnippetsDirectory());
		}
	}

	/**
	 * Spring REST Docs 기본 출력 경로와 같은 작업 디렉터리 기준 {@code build/generated-snippets}
	 * MockMvc 스니펫과 오류 표가 같은 디렉터리에 생기도록 테스트를 모듈 디렉터리에서 실행하는 전제
	 */
	public static Path getSnippetsDirectory() {
		return Path.of("build/generated-snippets");
	}

	private static boolean isTopLevel(ExtensionContext context) {
		return context.getRequiredTestClass().getEnclosingClass() == null;
	}
}
