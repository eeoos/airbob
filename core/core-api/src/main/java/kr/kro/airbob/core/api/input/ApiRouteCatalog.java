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
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import jakarta.servlet.http.HttpServletRequest;

/**
 * /api/v1 핸들러 매핑에서 뽑은 경로별 지원 메서드와 핸들러별 입력 규칙
 * 지원 메서드는 요청 경로에 맞는 패턴 가운데 가장 구체적인 것(고정 이름이 변수보다 먼저)의 메서드
 * 그래서 고정 경로 이름(/members/wishlists/membership, /payments/confirm)에 변수 경로의 메서드를 보내도 405
 * 세션 필터(공개 경로의 405 판정)와 입력 관문이 함께 씀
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
		PathContainer path;
		try {
			path = RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication();
		} catch (IllegalArgumentException exception) {
			return Set.of();
		}
		List<Route> matched = routes.list().stream().filter(route -> route.pattern().matches(path)).toList();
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
	 * OPTIONS는 Spring이 Allow로 답하고 CORS 사전 요청은 CORS 필터가 답하므로 제외
	 */
	public boolean isUnsupportedMethod(HttpServletRequest request) {
		Set<String> allowed = findAllowedMethods(request);
		return !allowed.isEmpty() && !isAllowed(request.getMethod(), allowed);
	}

	Optional<HandlerInputs> findInputs(HandlerMethod handler) {
		return Optional.ofNullable(routes.inputs().get(handler.getMethod()));
	}

	// HEAD는 GET 핸들러가 처리
	static boolean isAllowed(String method, Set<String> allowed) {
		return allowed.contains(method)
			|| (RequestMethod.HEAD.name().equals(method) && allowed.contains(RequestMethod.GET.name()))
			|| RequestMethod.OPTIONS.name().equals(method);
	}

	private record Route(PathPattern pattern, Set<RequestMethod> methods) {
	}

	private record Routes(List<Route> list, Map<Method, HandlerInputs> inputs) {

		static Routes from(Map<RequestMappingInfo, HandlerMethod> handlerMethods) {
			List<Route> routes = new ArrayList<>();
			Map<Method, HandlerInputs> inputs = new HashMap<>();
			handlerMethods.forEach((mapping, handler) -> {
				for (String pattern : mapping.getPatternValues()) {
					if (!pattern.startsWith(API_PREFIX)) {
						continue;
					}
					// 메서드를 정하지 않은 매핑은 모든 메서드를 받음
					Set<RequestMethod> methods = mapping.getMethodsCondition().getMethods();
					routes.add(new Route(PathPatternParser.defaultInstance.parse(pattern),
						Set.copyOf(methods.isEmpty() ? EnumSet.allOf(RequestMethod.class) : methods)));
					inputs.put(handler.getMethod(), HandlerInputs.of(pattern, handler));
				}
			});
			return new Routes(List.copyOf(routes), Map.copyOf(inputs));
		}
	}
}
