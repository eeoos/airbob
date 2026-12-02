package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.beans.PropertyDescriptor;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import kr.kro.airbob.test.api.RestDocsUtils;

/**
 * 회원은 세션으로만 정하므로 회원 식별자를 쿼리로 받는 API가 없는지 핸들러 매개변수로 검사
 * 경로 변수는 제외(관리자 API의 대상 회원 등 정상 입력)
 */
class MemberIdentityInputTest extends ControllerDocsTest {

	/**
	 * 쿼리로 받으면 안 되는 이름, _와 대소문자 차이는 무시
	 */
	private static final Set<String> IDENTITY_NAMES = Set.of("memberid", "hostid", "actormemberid");

	@Autowired
	private RequestMappingHandlerMapping handlerMapping;

	@Test
	@DisplayName("어떤 /api/v1 API도 회원 식별자를 쿼리 매개변수로 받지 않는다")
	void noApiTakesMemberIdentityFromQuery() {
		List<String> violations = new ArrayList<>();
		handlerMapping.getHandlerMethods().forEach((mapping, handler) -> {
			if (mapping.getPatternValues().stream().noneMatch(path -> path.startsWith("/api/v1/"))) {
				return;
			}
			for (MethodParameter parameter : handler.getMethodParameters()) {
				findQueryNames(parameter).stream()
					.filter(name -> IDENTITY_NAMES.contains(name.replace("_", "").toLowerCase(Locale.ROOT)))
					.forEach(name -> violations.add(RestDocsUtils.toSnippetId(handler) + " " + name));
			}
		});

		assertThat(violations).isEmpty();
	}

	/**
	 * {@code @RequestParam}의 이름과, 쿼리를 묶어 받는 객체(명시한 {@code @ModelAttribute} 또는 어노테이션 없는 앱 타입)의 바인딩 속성 이름
	 */
	private static List<String> findQueryNames(MethodParameter parameter) {
		parameter.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
		RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
		if (requestParam != null) {
			return List.of(!requestParam.name().isEmpty() ? requestParam.name()
				: !requestParam.value().isEmpty() ? requestParam.value() : parameter.getParameterName());
		}
		Class<?> type = parameter.getParameterType();
		boolean boundObject = parameter.hasParameterAnnotation(ModelAttribute.class)
			|| (!parameter.hasParameterAnnotations() && type.getPackageName().startsWith("kr.kro.airbob"));
		if (!boundObject) {
			return List.of();
		}
		if (type.isRecord()) {
			return Stream.of(type.getRecordComponents()).map(RecordComponent::getName).toList();
		}
		return Stream.of(BeanUtils.getPropertyDescriptors(type))
			.filter(property -> property.getWriteMethod() != null)
			.map(PropertyDescriptor::getName)
			.toList();
	}
}
