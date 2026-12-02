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

	static final String OUTPUT_DIR = "org.springframework.restdocs.outputDir";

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
	 * REST Docs와 같은 시스템 속성 사용
	 * 없으면 REST Docs의 Gradle 기본값
	 */
	public static Path getSnippetsDirectory() {
		return Path.of(System.getProperty(OUTPUT_DIR, "build/generated-snippets"));
	}

	private static boolean isTopLevel(ExtensionContext context) {
		return context.getRequiredTestClass().getEnclosingClass() == null;
	}
}
