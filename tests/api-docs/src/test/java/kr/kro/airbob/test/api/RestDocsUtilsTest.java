package kr.kro.airbob.test.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;

class RestDocsUtilsTest {

	@Test
	@DisplayName("스니펫 id는 Controller를 뗀 컨트롤러 이름과 메서드 이름을 kebab-case로 잇는다")
	void snippetIdJoinsControllerAndMethodInKebabCase() throws NoSuchMethodException {
		HandlerMethod handler = new HandlerMethod(new WishlistAccommodationController(), "getMembership");

		assertThat(RestDocsUtils.toSnippetId(handler)).isEqualTo("wishlist-accommodation/get-membership");
	}

	@Test
	@DisplayName("핸들러 메서드가 아니면 스니펫 id를 만들지 않고 실패한다")
	void snippetIdRejectsNonHandlerMethod() {
		assertThatThrownBy(() -> RestDocsUtils.toSnippetId(null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	static class WishlistAccommodationController {

		public void getMembership() {}
	}
}
