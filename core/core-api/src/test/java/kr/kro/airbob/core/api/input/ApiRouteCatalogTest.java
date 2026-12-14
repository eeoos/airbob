package kr.kro.airbob.core.api.input;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * 매핑 객체로 만든 경로 목록이 MVC 매핑의 PathPattern을 그대로 쓰는지와 문자열 패턴 매핑의 처리
 * 서버 없이 매핑 설정만 바꿔 확인할 수 있어 스프링 컨텍스트 없는 단위 테스트
 */
@DisplayName("API 경로 목록")
class ApiRouteCatalogTest {

	@Test
	@DisplayName("매핑의 PathPattern을 그대로 써 대소문자를 구분하지 않는 파서의 /api/v1/hello는 /api/v1/Hello에도 GET·HEAD를 허용한다")
	void usesPathPatternsOfMappings() throws NoSuchMethodException {
		PathPatternParser parser = new PathPatternParser();
		parser.setCaseSensitive(false);
		RequestMappingInfo.BuilderConfiguration options = new RequestMappingInfo.BuilderConfiguration();
		options.setPatternParser(parser);
		RequestMappingInfo mapping = RequestMappingInfo.paths("/api/v1/hello")
			.methods(RequestMethod.GET)
			.options(options)
			.build();

		ApiRouteCatalog catalog = ApiRouteCatalog.from(Map.of(mapping, handler()));

		MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/Hello");
		assertThat(catalog.findAllowedMethods(request)).containsExactly("GET");
		assertThat(catalog.findAllowHeaderMethods(request)).containsExactly(HttpMethod.GET, HttpMethod.HEAD);
		assertThat(catalog.isUnsupportedMethod(request)).isTrue();
	}

	@Test
	@DisplayName("PathPattern 없이 문자열 패턴으로 매칭하는 /api/v1 매핑은 MVC와 다르게 판정할 수 있어 목록을 만들 때 실패한다")
	void rejectsApiMappingsWithoutPathPatterns() {
		RequestMappingInfo mapping = createStringPatternMapping("/api/v1/string");

		assertThatThrownBy(() -> ApiRouteCatalog.from(Map.of(mapping, handler())))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("PathPattern");
	}

	@Test
	@DisplayName("/api/v1 밖의 문자열 패턴 매핑(/error)은 건너뛰어 목록을 만들고 그 경로의 허용 메서드는 없다")
	void skipsStringPatternMappingsOutsideApi() throws NoSuchMethodException {
		RequestMappingInfo mapping = createStringPatternMapping("/error");

		ApiRouteCatalog catalog = ApiRouteCatalog.from(Map.of(mapping, handler()));

		assertThat(catalog.findAllowedMethods(new MockHttpServletRequest("PUT", "/error"))).isEmpty();
	}

	/**
	 * PathPattern 대신 문자열 패턴(AntPathMatcher)으로 매칭하는 GET 매핑
	 * Spring 7에서 제거 예정인 설정을 시작 실패 분기 확인을 위해 일부러 사용
	 */
	@SuppressWarnings("removal")
	private static RequestMappingInfo createStringPatternMapping(String pattern) {
		RequestMappingInfo.BuilderConfiguration options = new RequestMappingInfo.BuilderConfiguration();
		options.setPathMatcher(new AntPathMatcher());
		return RequestMappingInfo.paths(pattern).methods(RequestMethod.GET).options(options).build();
	}

	private static HandlerMethod handler() throws NoSuchMethodException {
		return new HandlerMethod(new RouteStub(), RouteStub.class.getDeclaredMethod("handle"));
	}

	// 경로 목록은 매핑의 패턴과 메서드만 보므로 인자 없는 자리 표시 핸들러
	private static final class RouteStub {

		void handle() {}
	}
}
