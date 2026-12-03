package kr.kro.airbob.test.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 모든 API에 같은 규칙으로 걸리는 공통 오류(인증, 권한, 요청 형식)의 operation별 {@code common-errors.adoc}
 * 일괄 검사 테스트가 operation마다 응답을 단언한 뒤 접근 조건 문장과 오류 행으로 작성
 * API별 오류 표({@link DocumentedErrors})와 파일을 나눠 operation 하나를 두 테스트가 함께 문서화
 */
public final class CommonErrors {

	static final String FILE_NAME = "common-errors.adoc";

	private CommonErrors() {}

	public static void write(Path snippets, String operation, String access, List<ErrorRow> errors)
		throws IOException {
		Path file = snippets.resolve(operation).resolve(FILE_NAME);
		Files.createDirectories(file.getParent());
		Files.writeString(file, errors.isEmpty() ? access + "\n" : access + "\n\n" + ErrorTable.render(errors));
	}
}
