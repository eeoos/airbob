package kr.kro.airbob.core.api.input;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.condition.PathPatternsRequestCondition;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;

import jakarta.servlet.http.HttpServletRequest;

/**
 * /api/v1 핸들러 매핑에서 뽑은 경로별 지원 메서드와 핸들러별 입력 규칙
 * 지원 메서드는 요청 경로에 맞는 패턴 가운데 가장 구체적인 것(고정 이름이 변수보다 먼저)의 메서드
 * 그래서 고정 경로 이름(/members/wishlists/membership, /payments/confirm)에 변수 경로의 메서드를 보내도 405
 * 세션 필터(공개 경로 판정과 그 경로의 405), 입력 관문, 예외 처리기(405의 Allow)가 함께 씀
 * 매핑은 모든 싱글턴을 만든 뒤 한 번 읽고, 규칙을 해석하지 못하면 앱 시작 실패
 */
@Component
public class ApiRouteCatalog implements SmartInitializingSingleton {

	private static final String API_PREFIX = "/api/v1/";

	private final ObjectProvider<RequestMappingHandlerMapping> handlerMapping;
	private volatile Routes routes = new Routes(List.of(), Map.of());

	@Autowired
	public ApiRouteCatalog(
		@Qualifier("requestMappingHandlerMapping")
		ObjectProvider<RequestMappingHandlerMapping> handlerMapping) {
		this.handlerMapping = handlerMapping;
	}

	private ApiRouteCatalog(Map<RequestMappingInfo, HandlerMethod> handlerMethods) {
		this.handlerMapping = null;
		this.routes = Routes.from(handlerMethods);
	}

	/**
	 * 주어진 매핑으로 만든 목록(Spring 컨텍스트 없는 필터 테스트용)
	 */
	public static ApiRouteCatalog from(Map<RequestMappingInfo, HandlerMethod> handlerMethods) {
		return new ApiRouteCatalog(handlerMethods);
	}

	@Override
	public void afterSingletonsInstantiated() {
		this.routes = Routes.from(handlerMapping.getObject().getHandlerMethods());
	}

	/**
	 * 요청 경로에 맞는 가장 구체적인 패턴들의 메서드 이름(RequestMethod 순서)
	 * 맞는 /api/v1 패턴이 없거나 경로를 해석하지 못하면 빈 집합
	 */
	public Set<String> findAllowedMethods(HttpServletRequest request) {
		Optional<PathContainer> path = parsePath(request);
		if (path.isEmpty()) {
			return Set.of();
		}
		List<Route> matched = routes.list().stream().filter(route -> route.pattern().matches(path.get())).toList();
		if (matched.isEmpty()) {
			return Set.of();
		}
		PathPattern mostSpecific = matched.stream()
			.map(Route::pattern)
			.min(PathPattern.SPECIFICITY_COMPARATOR)
			.orElseThrow();
		EnumSet<RequestMethod> methods = EnumSet.noneOf(RequestMethod.class);
		matched.stream()
			.filter(route -> PathPattern.SPECIFICITY_COMPARATOR.compare(route.pattern(), mostSpecific) == 0)
			.forEach(route -> methods.addAll(route.methods()));
		return methods.stream().map(RequestMethod::name).collect(Collectors.toCollection(LinkedHashSet::new));
	}

	/**
	 * 요청 경로에 맞는 /api/v1 매핑이 있는데 그 메서드는 지원하지 않음
	 * CORS 사전 요청이 아닌 OPTIONS도 지원하지 않는 메서드(사전 요청은 MVC 앞의 CORS 필터가 답함)
	 */
	public boolean isUnsupportedMethod(HttpServletRequest request) {
		Set<String> allowed = findAllowedMethods(request);
		return !allowed.isEmpty() && !isAllowed(request.getMethod(), allowed);
	}

	/**
	 * 405 응답의 Allow 헤더 메서드
	 * 가장 구체적인 패턴의 메서드에 GET이 있으면 HEAD를 더하고 OPTIONS는 넣지 않음(RequestMethod 순서)
	 * 맞는 /api/v1 패턴이 없으면 빈 집합
	 */
	public Set<HttpMethod> findAllowHeaderMethods(HttpServletRequest request) {
		Set<String> allowed = findAllowedMethods(request);
		Set<HttpMethod> methods = new LinkedHashSet<>();
		for (RequestMethod method : RequestMethod.values()) {
			boolean head = method == RequestMethod.HEAD && allowed.contains(RequestMethod.GET.name());
			if (method != RequestMethod.OPTIONS && (allowed.contains(method.name()) || head)) {
				methods.add(method.asHttpMethod());
			}
		}
		return methods;
	}

	/**
	 * MVC 매핑과 같은 해석의 문맥 경로를 뺀 요청 경로(조각마다 디코딩, ; 매개변수 분리)
	 * 해석하지 못하면 빈 값
	 */
	public static Optional<PathContainer> parsePath(HttpServletRequest request) {
		try {
			return Optional.of(
				RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication());
		} catch (IllegalArgumentException exception) {
			return Optional.empty();
		}
	}

	Optional<HandlerInputs> findInputs(HandlerMethod handler) {
		return Optional.ofNullable(routes.inputs().get(handler.getMethod()));
	}

	// HEAD는 GET 핸들러가 처리
	static boolean isAllowed(String method, Set<String> allowed) {
		return allowed.contains(method)
			|| (RequestMethod.HEAD.name().equals(method) && allowed.contains(RequestMethod.GET.name()));
	}

	private record Route(PathPattern pattern, Set<RequestMethod> methods) {
	}

	private record Routes(List<Route> list, Map<Method, HandlerInputs> inputs) {

		/**
		 * MVC 매핑이 실제로 매칭에 쓰는 PathPattern으로 만든 목록(경로 매칭 설정이 바뀌어도 405 계산이 MVC와 같은 패턴)
		 * PathPattern 조건이 없는 /api/v1 매핑(문자열 패턴 매칭)은 MVC와 다르게 판정할 수 있어 앱 시작 실패
		 */
		static Routes from(Map<RequestMappingInfo, HandlerMethod> handlerMethods) {
			List<Route> routes = new ArrayList<>();
			Map<Method, HandlerInputs> inputs = new HashMap<>();
			handlerMethods.forEach((mapping, handler) -> {
				if (mapping.getPatternValues().stream().noneMatch(pattern -> pattern.startsWith(API_PREFIX))) {
					return;
				}
				PathPatternsRequestCondition condition = mapping.getPathPatternsCondition();
				if (condition == null) {
					throw new IllegalStateException("Mapping " + mapping + " is not matched with PathPattern");
				}
				// 메서드를 정하지 않은 매핑은 모든 메서드를 받음
				Set<RequestMethod> methods = mapping.getMethodsCondition().getMethods();
				for (PathPattern pattern : condition.getPatterns()) {
					if (!pattern.getPatternString().startsWith(API_PREFIX)) {
						continue;
					}
					routes.add(new Route(pattern,
						Set.copyOf(methods.isEmpty() ? EnumSet.allOf(RequestMethod.class) : methods)));
					inputs.put(handler.getMethod(), HandlerInputs.of(pattern.getPatternString(), handler));
				}
			});
			return new Routes(List.copyOf(routes), Map.copyOf(inputs));
		}
	}
}
