package kr.kro.airbob.test.api;

import static org.springframework.restdocs.operation.preprocess.Preprocessors.preprocessRequest;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.preprocessResponse;
import static org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint;

import java.util.Locale;

import org.springframework.restdocs.mockmvc.MockMvcRestDocumentation;
import org.springframework.restdocs.snippet.Snippet;
import org.springframework.test.web.servlet.ResultHandler;
import org.springframework.web.method.HandlerMethod;

/**
 * REST Docs 스니펫 작성 도우미
 * 스니펫 id는 요청을 처리한 컨트롤러 메서드에서 생성, 손으로 적은 id와 실제 API의 어긋남 방지
 */
public final class RestDocsUtils {

	private RestDocsUtils() {}

	/**
	 * 요청을 처리한 컨트롤러 메서드의 스니펫 작성
	 * id는 {@link #toSnippetId(Object)}의 결과
	 */
	public static ResultHandler documentHandler(Snippet... snippets) {
		return result -> {
			String operation = toSnippetId(result.getHandler());
			DocumentedErrors.registerOperation(operation);
			MockMvcRestDocumentation.document(operation, preprocessRequest(prettyPrint()),
				preprocessResponse(prettyPrint()), snippets).handle(result);
		};
	}

	/**
	 * {@code WishlistAccommodationController#getMembership}이면 {@code wishlist-accommodation/get-membership}
	 */
	public static String toSnippetId(Object handler) {
		if (!(handler instanceof HandlerMethod method)) {
			throw new IllegalArgumentException("Only a controller handler method can be documented: " + handler);
		}
		String controller = method.getBeanType().getSimpleName().replaceFirst("Controller$", "");
		return toKebabCase(controller) + "/" + toKebabCase(method.getMethod().getName());
	}

	private static String toKebabCase(String camelCase) {
		return camelCase.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
	}
}
