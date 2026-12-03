package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.beans.PropertyDescriptor;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.BindParam;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.support.BindParamNameResolver;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.ModelAttributeMethodProcessor;
import org.springframework.web.method.annotation.RequestParamMapMethodArgumentResolver;
import org.springframework.web.method.annotation.RequestParamMethodArgumentResolver;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import jakarta.servlet.http.Part;
import jakarta.validation.Valid;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.test.api.RestDocsUtils;

/**
 * 회원은 세션으로만 정하므로 회원 식별자를 쿼리로 받는 API가 없는지 핸들러 매개변수로 검사
 * 경로 변수는 제외(관리자 API의 대상 회원 등 정상 입력)
 */
class MemberIdentityInputTest extends ControllerDocsTest {

	/**
	 * 쿼리로 받으면 안 되는 이름, _와 대소문자 차이는 무시
	 * 세션 ID도 쿠키로만 받음
	 */
	private static final Set<String> IDENTITY_NAMES = Set.of("memberid", "hostid", "actormemberid", "sessionid");
	/**
	 * 모든 쿼리를 맵으로 받는 매개변수의 이름, 회원 식별자도 받을 수 있어 위반으로 판정
	 */
	private static final String ANY_QUERY_NAME = "*";

	@Autowired
	private RequestMappingHandlerMapping handlerMapping;

	@Autowired
	private RequestMappingHandlerAdapter handlerAdapter;

	@Test
	@DisplayName("어떤 /api/v1 API도 회원 식별자를 쿼리 매개변수로 받지 않는다")
	void findsNoMemberIdentityQueryInput() {
		List<String> violations = new ArrayList<>();
		handlerMapping.getHandlerMethods().forEach((mapping, handler) -> {
			if (mapping.getPatternValues().stream().noneMatch(path -> path.startsWith("/api/v1/"))) {
				return;
			}
			for (MethodParameter parameter : handler.getMethodParameters()) {
				findQueryNames(parameter).stream()
					.filter(MemberIdentityInputTest::isIdentityName)
					.forEach(name -> violations.add(RestDocsUtils.toSnippetId(handler) + " " + name));
			}
		});

		assertThat(violations).isEmpty();
	}

	@Test
	@DisplayName("MVC가 쿼리로 바인딩하는 매개변수의 이름만 모은다")
	void collectsNamesOnlyFromParametersBoundToQuery() throws Exception {
		assertThat(findQueryNames(findParameter("acceptImplicitQuery", Long.class))).containsExactly("memberId");
		assertThat(findQueryNames(findParameter("acceptExplicitQuery", Long.class))).containsExactly("member_id");
		assertThat(findQueryNames(findParameter("acceptValidObject", QueryObject.class)))
			.containsExactlyInAnyOrder("hostId", "keyword");
		assertThat(findQueryNames(findParameter("acceptCurrentMember", Long.class))).isEmpty();
		assertThat(findQueryNames(findParameter("acceptPathVariable", Long.class))).isEmpty();
		assertThat(findQueryNames(findParameter("acceptSessionCookie", String.class))).isEmpty();
		assertThat(findQueryNames(findParameter("acceptSessionQuery", String.class)))
			.singleElement().matches(MemberIdentityInputTest::isIdentityName);
		assertThat(findQueryNames(findParameter("acceptConstructorObject", ConstructorQuery.class)))
			.containsExactlyInAnyOrder("memberId", "keyword");
		assertThat(findQueryNames(findParameter("acceptQueryMap", Map.class)))
			.singleElement().matches(MemberIdentityInputTest::isIdentityName);
		assertThat(findQueryNames(findParameter("acceptAliasedObject", AliasedQuery.class)))
			.containsExactlyInAnyOrder("member_id", "keyword");
		assertThat(findQueryNames(findParameter("acceptFileMap", Map.class))).isEmpty();
		assertThat(findQueryNames(findParameter("acceptFieldAliasedObject", FieldAliasedQuery.class)))
			.containsExactly("member_id");
		assertThat(findQueryNames(findParameter("acceptBlankAliasObject", BlankAliasQuery.class)))
			.containsExactly("memberId");
		assertThat(findQueryNames(findParameter("acceptPartSubtypeMap", Map.class)))
			.singleElement().matches(MemberIdentityInputTest::isIdentityName);
	}

	/**
	 * 값 타입이 정확히 MultipartFile·Part인 맵은 업로드 파일만 받고 쿼리는 받지 않음(Spring의 요청 매개변수 맵 리졸버와 같은 판정, 하위 타입은 일반 매개변수 맵)
	 */
	private static boolean isFileMap(MethodParameter parameter) {
		ResolvableType type = ResolvableType.forMethodParameter(parameter);
		Class<?> value = MultiValueMap.class.isAssignableFrom(type.toClass())
			? type.as(MultiValueMap.class).getGeneric(1).resolve()
			: type.asMap().getGeneric(1).resolve();
		return value == MultipartFile.class || value == Part.class;
	}

	private static boolean isIdentityName(String name) {
		return name.equals(ANY_QUERY_NAME) || IDENTITY_NAMES.contains(name.replace("_", "").toLowerCase(Locale.ROOT));
	}

	private static MethodParameter findParameter(String methodName, Class<?> parameterType) throws Exception {
		return new HandlerMethod(new QueryInputFixture(), methodName, parameterType).getMethodParameters()[0];
	}

	/**
	 * MVC가 이 매개변수에 고르는 인자 리졸버 기준의 쿼리 이름
	 * 요청 매개변수 리졸버면 매개변수 이름, 쿼리 맵 리졸버면 {@link #ANY_QUERY_NAME}(파일 맵은 제외)
	 * 모델 속성 리졸버면 바인딩 생성자 매개변수 이름과 setter 속성 이름(레코드 포함)
	 * 어노테이션이 없어도 MVC가 쿼리로 바인딩하는 단순 타입과 객체 포함
	 */
	private List<String> findQueryNames(MethodParameter parameter) {
		parameter.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
		HandlerMethodArgumentResolver resolver = handlerAdapter.getArgumentResolvers().stream()
			.filter(candidate -> candidate.supportsParameter(parameter))
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("No argument resolver for " + parameter));
		if (resolver instanceof RequestParamMapMethodArgumentResolver) {
			return isFileMap(parameter) ? List.of() : List.of(ANY_QUERY_NAME);
		}
		if (resolver instanceof RequestParamMethodArgumentResolver) {
			RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
			String name = requestParam == null ? ""
				: !requestParam.name().isEmpty() ? requestParam.name() : requestParam.value();
			return List.of(name.isEmpty() ? parameter.getParameterName() : name);
		}
		if (!(resolver instanceof ModelAttributeMethodProcessor)) {
			return List.of();
		}
		Class<?> type = parameter.getParameterType();
		Constructor<?> constructor = BeanUtils.getResolvableConstructor(type);
		String[] parameterNames = BeanUtils.getParameterNames(constructor);
		BindParamNameResolver aliases = new BindParamNameResolver();
		Stream<String> constructorNames = IntStream.range(0, parameterNames.length)
			.mapToObj(index -> {
				String alias = aliases.resolveName(
					MethodParameter.forFieldAwareConstructor(constructor, index, parameterNames[index]));
				return alias == null ? parameterNames[index] : alias;
			});
		Stream<String> setterNames = Stream.of(BeanUtils.getPropertyDescriptors(type))
			.filter(property -> property.getWriteMethod() != null)
			.map(PropertyDescriptor::getName);
		return Stream.concat(constructorNames, setterNames).distinct().toList();
	}

	/**
	 * 쿼리 이름 수집의 회귀 사례, 핸들러로 등록하지 않는 고정 메서드
	 */
	static class QueryInputFixture {

		public void acceptImplicitQuery(Long memberId) {}

		public void acceptExplicitQuery(
			@RequestParam("member_id")
			Long id) {}

		public void acceptValidObject(
			@Valid
			QueryObject query) {}

		public void acceptCurrentMember(
			@CurrentMemberId
			Long memberId) {}

		public void acceptPathVariable(
			@PathVariable
			Long memberId) {}

		public void acceptSessionCookie(
			@CookieValue("SESSION_ID")
			String session) {}

		public void acceptSessionQuery(
			@RequestParam("SESSION_ID")
			String session) {}

		public void acceptConstructorObject(ConstructorQuery query) {}

		public void acceptQueryMap(
			@RequestParam
			Map<String, String> query) {}

		public void acceptAliasedObject(AliasedQuery query) {}

		public void acceptFileMap(
			@RequestParam
			Map<String, MultipartFile> files) {}

		public void acceptFieldAliasedObject(FieldAliasedQuery query) {}

		public void acceptBlankAliasObject(BlankAliasQuery query) {}

		public void acceptPartSubtypeMap(
			@RequestParam
			Map<String, UploadPart> parts) {}
	}

	record QueryObject(Long hostId, String keyword) {
	}

	/**
	 * setter 없이 생성자로만 바인딩하는 쿼리 객체
	 */
	static class ConstructorQuery {

		private final Long memberId;
		private final String keyword;

		ConstructorQuery(Long memberId, String keyword) {
			this.memberId = memberId;
			this.keyword = keyword;
		}
	}

	/**
	 * 생성자 인자의 바인딩 이름을 {@code @BindParam}으로 바꾸고 setter 속성도 둔 쿼리 객체
	 */
	static class AliasedQuery {

		private final Long id;
		private String keyword;

		AliasedQuery(
			@BindParam("member_id")
			Long id) {
			this.id = id;
		}

		public void setKeyword(String keyword) {
			this.keyword = keyword;
		}
	}

	/**
	 * 생성자 인자와 같은 이름의 필드에 {@code @BindParam}을 둔 쿼리 객체
	 */
	static class FieldAliasedQuery {

		@BindParam("member_id")
		private final Long id;

		FieldAliasedQuery(Long id) {
			this.id = id;
		}
	}

	/**
	 * 별칭 없이 {@code @BindParam}만 둔 쿼리 객체, Spring은 원래 이름으로 바인딩
	 */
	record BlankAliasQuery(@BindParam Long memberId) {
	}

	/**
	 * {@link Part}의 하위 타입, Spring은 이 값의 맵을 파일 맵이 아닌 요청 매개변수 맵으로 처리
	 */
	interface UploadPart extends Part {}
}
