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

	static final String SNIPPETS_PROPERTY = "airbob.restdocs.snippets";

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
	 * Gradle restDocsTest가 넘기는 {@code airbob.restdocs.snippets} 디렉터리
	 * MockMvc 스니펫의 출력 경로와 같아야 하므로, 문서 테스트 기반의 {@code @AutoConfigureRestDocs(outputDir)}도 같은 경로 지정
	 */
	public static Path getSnippetsDirectory() {
		return Path.of(System.getProperty(SNIPPETS_PROPERTY, "build/generated-snippets"));
	}

	private static boolean isTopLevel(ExtensionContext context) {
		return context.getRequiredTestClass().getEnclosingClass() == null;
	}
}
