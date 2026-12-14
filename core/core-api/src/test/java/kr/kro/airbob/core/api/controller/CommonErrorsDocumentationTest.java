package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.annotation.Annotation;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.multipart.support.MultipartResolutionDelegate;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.config.RequestBodyJsonHttpMessageConverter;
import kr.kro.airbob.core.api.input.PathFormat;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.api.security.SessionAuthFilter;
import kr.kro.airbob.core.api.security.SessionCookie;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.monitoring.QueryCountMetricRecorder;
import kr.kro.airbob.test.api.CommonErrors;
import kr.kro.airbob.test.api.DocumentedErrorsExtension;
import kr.kro.airbob.test.api.ErrorRow;
import kr.kro.airbob.test.api.RestDocsUtils;
import tools.jackson.databind.introspect.BeanPropertyDefinition;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모든 /api/v1 API에 같은 규칙으로 걸리는 공통 오류의 일괄 검사
 * 인증은 실제 세션 필터, 관리자 권한은 /api/v1/admin/** 경로, 요청 형식은 핸들러 매개변수의 어노테이션과 파일 매개변수로 판별
 * API마다 실제 요청으로 상태와 코드를 단언한 뒤에만 common-errors.adoc에 기록
 * 401·403으로 거절한 요청의 서비스 미호출 확인, 관리자 API는 권한 확인 한 번만 허용
 */
class CommonErrorsDocumentationTest extends ControllerDocsTest {

	private static final Cookie EXPIRED_SESSION = new Cookie("SESSION_ID", "expired-session");

	@Autowired
	private RequestMappingHandlerMapping handlerMapping;

	@Autowired
	private RequestMappingHandlerAdapter handlerAdapter;

	@Autowired
	private SessionAuthFilter sessionAuthFilter;

	@Autowired
	private MemberService memberService;

	@Autowired
	private WishlistService wishlistService;

	@Autowired
	private ApplicationContext context;

	@TestFactory
	@DisplayName("모든 /api/v1 API의 인증·권한·본문·커서 공통 오류를 실제 요청으로 확인하고 API마다 표로 쓴다")
	Stream<DynamicTest> documentsCommonErrorsOfEveryApi() {
		return findApis().stream().map(api -> dynamicTest(api.operation(), () -> documentCommonErrors(api)));
	}

	@Test
	@DisplayName("처리하지 못한 예외는 500(C003)으로 응답한다")
	void answersUnhandledExceptionWithInternalServerError() throws Exception {
		willThrow(new IllegalStateException("documentation")).given(wishlistService)
			.getWishlists(any(), eq(MEMBER_ID), isNull());

		mockMvc.perform(get("/api/v1/members/wishlists").cookie(SESSION))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.result").value(is("ERROR")))
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INTERNAL_SERVER_ERROR.getCode().name())));
	}

	/**
	 * 인증·권한 거절 때 불리면 안 되는 서비스 목
	 * 관리자 확인 호출을 따로 확인하는 MemberService와 요청마다 쿼리 수를 기록하는 QueryCountMetricRecorder 제외
	 */
	private Object[] guardedServices() {
		return Stream.of(MockedServices.class.getAnnotation(MockitoBean.class).types())
			.filter(type -> type != MemberService.class && type != QueryCountMetricRecorder.class)
			.map(context::getBean)
			.toArray();
	}

	private void documentCommonErrors(Api api) throws Exception {
		List<ErrorRow> errors = new ArrayList<>();
		Access access = findAccess(api);
		if (access == Access.PUBLIC) {
			// MVC 안에서 로그인을 요구하는 수단(필수 @CurrentMemberId, 필수 세션 쿠키)이 없는지 핸들러로 확인, 본문 검증 순서와 무관
			assertThat(Stream.of(api.handler().getMethodParameters())
				.map(parameter -> parameter.getParameterAnnotation(CurrentMemberId.class))
				.filter(Objects::nonNull)
				.filter(CurrentMemberId::required))
				.as("필수 @CurrentMemberId를 받는 API는 공개 API가 아님")
				.isEmpty();
			assertThat(findRequiredSessionCookies(api)).as("필수 세션 쿠키를 받는 API는 공개 API가 아님").isEmpty();
			// 그 밖의 수단 보조 확인, 본문·필수 입력 검증에서 먼저 끝나는 API는 이 요청으로 확인하지 못함
			assertThat(mockMvc.perform(api.request()).andReturn().getResponse().getStatus())
				.isNotEqualTo(ErrorType.UNAUTHORIZED_ACCESS.getStatus().value());
		} else {
			// 거절한 요청이 서비스까지 가지 않았는지 보려고 앞선 호출 기록 삭제
			clearInvocations(guardedServices());
			clearInvocations(memberService);
			expectError(api.request(), ErrorType.UNAUTHORIZED_ACCESS);
			expectError(api.request().cookie(EXPIRED_SESSION), ErrorType.UNAUTHORIZED_ACCESS);
			errors.add(toRow(ErrorType.UNAUTHORIZED_ACCESS, "세션 쿠키가 없거나 만료됨"));
		}
		given(memberService.isActiveAdmin(MEMBER_ID)).willReturn(false);
		if (access == Access.ADMIN) {
			// 관리자 필터가 MVC 앞에서 직접 응답하므로 세션 필터의 401처럼 응답으로 확인
			expectError(api.request().cookie(SESSION), ErrorType.ADMIN_ACCESS_DENIED);
			errors.add(toRow(ErrorType.ADMIN_ACCESS_DENIED, "활성 ADMIN 회원이 아님"));
			given(memberService.isActiveAdmin(MEMBER_ID)).willReturn(true);
		}
		if (access != Access.PUBLIC) {
			for (Object service : guardedServices()) {
				then(service).shouldHaveNoInteractions();
			}
			// 관리자 API의 403은 권한 확인 한 번만 허용
			if (access == Access.ADMIN) {
				then(memberService).should().isActiveAdmin(MEMBER_ID);
			}
			then(memberService).shouldHaveNoMoreInteractions();
		}
		if (hasParameter(api, RequestBody.class)) {
			BeanPropertyDefinition property = findFirstBodyProperty(api);
			String name = property.getName();
			for (String body : List.of("", "   ", "{", "[]", "\"x\"", "{} {}", "{}x", "{/* c */}",
				"{\"" + name + "\":null,\"" + name + "\":null}")) {
				expectNoFieldError(api.request().cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body),
					ErrorType.INVALID_INPUT_VALUE, HttpMessageNotReadableException.class);
			}
			errors.add(toRow(ErrorType.INVALID_INPUT_VALUE,
				"본문이 비었거나 JSON 문법에 맞지 않음(최상위가 객체가 아님, 값 뒤에 붙은 내용, 한 객체의 같은 키, 주석 등 표준 밖 문법 포함), error.data는 null"));
			for (String key : List.of("x2_unknown_field", "member_id", "memberId")) {
				expectBodyFieldError(api.request().cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content("{\"" + key + "\":1}"), ErrorType.INVALID_INPUT_VALUE, key);
			}
			errors.add(toRow(ErrorType.INVALID_INPUT_VALUE,
				"등록되지 않은 필드(member_id 같은 회원 ID 필드 포함), error.data의 field에 보낸 키 그대로"));
			String wrongValue = Boolean.class.equals(property.getPrimaryType().getRawClass()) ? "\"true\"" : "true";
			expectBodyFieldError(api.request().cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"" + name + "\":" + wrongValue + "}"), ErrorType.INVALID_TYPE_VALUE, name);
			errors.add(toRow(ErrorType.INVALID_TYPE_VALUE,
				"값을 그 필드의 형으로 읽지 못함(JSON 형이 다름, 정수 자리의 소수·문자열, 자료형 범위를 넘는 정수, 표기가 다른 날짜·시각·UUID·enum, 문자열이 아닌 자리의 빈 문자열), error.data에 그 필드"));
			// 한도를 넘는 본문은 JSON 문법 오류(뒤의 x)가 있어도 해석 전에 413
			String oversized = "{}" + " ".repeat(RequestBodyJsonHttpMessageConverter.MAX_BODY_BYTES - 2) + "x";
			expectNoFieldError(api.request().cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(oversized),
				ErrorType.REQUEST_BODY_TOO_LARGE, CoreException.class);
			errors.add(toRow(ErrorType.REQUEST_BODY_TOO_LARGE, "본문이 1MiB(1,048,576바이트)를 넘음"));
			for (String contentType : List.of(MediaType.TEXT_PLAIN_VALUE, "application/vnd.airbob+json",
				"application/json; charset=ISO-8859-1", "application/json; version=1",
				"application/json; charset=ISO-8859-1; charset=UTF-8", "application/json; charset",
				"application/json; charset = UTF-8", MediaType.APPLICATION_FORM_URLENCODED_VALUE)) {
				expectError(api.request().cookie(SESSION).contentType(contentType).content("{}"),
					ErrorType.UNSUPPORTED_MEDIA_TYPE, HttpMediaTypeNotSupportedException.class);
			}
			expectError(api.request().cookie(SESSION).content("{}"), ErrorType.UNSUPPORTED_MEDIA_TYPE,
				HttpMediaTypeNotSupportedException.class);
			// 두 줄의 Content-Type은 MockMvc가 한 줄로 바꿔 내장 Tomcat 테스트(InputParsingHttpTest)에서 확인
			errors.add(toRow(ErrorType.UNSUPPORTED_MEDIA_TYPE,
				"Content-Type이 한 줄의 ``application/json``(매개변수 없음 또는 ``charset=UTF-8`` 하나)이 아님(없음, 두 줄, ``text/plain``, ``+json``, 다른 charset, 다른 매개변수, 두 번 적은 charset, 값 없는 charset, ``=`` 앞뒤 공백, 폼 포함)"));
		} else if (!hasMultipartArgument(api)) {
			for (MockHttpServletRequestBuilder request : List.of(
				api.request().contentType(MediaType.APPLICATION_JSON).content("{}"),
				api.request().contentType(MediaType.TEXT_PLAIN).content("x"),
				api.request().content("{\"member_id\":2}"))) {
				clearInvocations(guardedServices());
				expectNoFieldError(request.cookie(SESSION), ErrorType.INVALID_INPUT_VALUE, CoreException.class);
				for (Object service : guardedServices()) {
					then(service).shouldHaveNoInteractions();
				}
			}
			errors.add(toRow(ErrorType.INVALID_INPUT_VALUE,
				"본문이 없는 API에 1바이트 이상의 본문을 보냄(빈 ``{}``, 회원 ID만 든 본문 포함, Content-Type과 무관), error.data는 null"));
		}
		if (hasMultipartArgument(api)) {
			expectError(api.request().cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("{}"),
				ErrorType.UNSUPPORTED_MEDIA_TYPE, HttpMediaTypeNotSupportedException.class);
			errors.add(toRow(ErrorType.UNSUPPORTED_MEDIA_TYPE, "Content-Type이 ``multipart/form-data``가 아님(JSON 등)"));
		}
		Optional<CursorParam> cursorParam = findCursorParam(api);
		if (cursorParam.isPresent()) {
			CursorParam cursor = cursorParam.get();
			assertThat(List.of(cursor.sizeParam(), cursor.cursorParam(), cursor.defaultSize(), cursor.maxSize()))
				.as("cursorParameters() 설명과 같은 커서 설정")
				.containsExactly("size", "cursor", CURSOR_DEFAULT_SIZE, CURSOR_MAX_SIZE);
			for (String size : List.of("0", "-1", String.valueOf(cursor.maxSize() + 1))) {
				expectCoreError(api.request().cookie(SESSION).queryParam(cursor.sizeParam(), size),
					ErrorType.INVALID_INPUT_VALUE, cursor.sizeParam());
			}
			errors.add(toRow(ErrorType.INVALID_INPUT_VALUE,
				cursor.sizeParam() + "가 1~" + cursor.maxSize() + " 범위 밖, error.data에 " + cursor.sizeParam()));
			for (String size : List.of("2147483648", "abc", "1.5", "")) {
				expectCoreError(api.request().cookie(SESSION).queryParam(cursor.sizeParam(), size),
					ErrorType.INVALID_TYPE_VALUE, cursor.sizeParam());
			}
			errors.add(toRow(ErrorType.INVALID_TYPE_VALUE,
				cursor.sizeParam() + "가 정수가 아님(빈 값 포함), error.data에 " + cursor.sizeParam()));
			expectCoreError(api.request().cookie(SESSION).queryParam(cursor.cursorParam(), "not-a-cursor!"),
				ErrorType.CURSOR_DECODING_ERROR, cursor.cursorParam());
			errors.add(toRow(ErrorType.CURSOR_DECODING_ERROR,
				cursor.cursorParam() + "를 풀 수 없음, error.data에 " + cursor.cursorParam()));
		}
		errors.addAll(documentPathErrors(api));
		errors.addAll(documentQueryErrors(api));
		CommonErrors.write(DocumentedErrorsExtension.getSnippetsDirectory(), api.operation(), access.sentence,
			errors);
	}

	/**
	 * 입력 관문의 경로 값 오류를 경로 변수 종류마다 실제 요청으로 확인한 행
	 * 숫자 ID는 형식(C004)과 0 이하(C001), UUID·공통 코드·결제 키는 형식(C004), 모든 경로 변수는 ; 매개변수(C004)
	 */
	private List<ErrorRow> documentPathErrors(Api api) throws Exception {
		List<ErrorRow> errors = new ArrayList<>();
		Map<PathKind, List<String>> names = new EnumMap<>(PathKind.class);
		api.pathVariables().forEach((name, kind) -> names.computeIfAbsent(kind, key -> new ArrayList<>()).add(name));
		for (Map.Entry<PathKind, List<String>> entry : names.entrySet()) {
			PathKind kind = entry.getKey();
			for (String name : entry.getValue()) {
				expectGateError(api.request(Map.of(name, kind.malformed), ""), ErrorType.INVALID_TYPE_VALUE, name);
				if (kind == PathKind.ID) {
					expectGateError(api.request(Map.of(name, "0"), ""), ErrorType.INVALID_INPUT_VALUE, name);
				}
			}
			String joined = String.join("·", entry.getValue());
			errors.add(toRow(ErrorType.INVALID_TYPE_VALUE, "경로의 " + joined + " 값이 " + kind.situation
				+ ", error.data에 그 이름"));
			if (kind == PathKind.ID) {
				errors.add(toRow(ErrorType.INVALID_INPUT_VALUE, "경로의 " + joined + " 값이 0 이하, error.data에 그 이름"));
			}
		}
		if (!api.pathVariables().isEmpty()) {
			Map.Entry<String, PathKind> first = api.pathVariables().entrySet().iterator().next();
			expectGateError(api.request(Map.of(first.getKey(), first.getValue().valid + ";x=1"), ""),
				ErrorType.INVALID_TYPE_VALUE, first.getKey());
			errors.add(toRow(ErrorType.INVALID_TYPE_VALUE, "경로 변수에 ``;`` 매개변수를 붙임, error.data에 그 이름"));
		}
		return errors;
	}

	/**
	 * 입력 관문의 쿼리 오류를 실제 요청으로 확인한 행
	 * 검색(@ModelAttribute)은 쿼리 이름과 규칙을 검색 쿼리 작업에서 다시 정해 아직 관문이 쿼리를 보지 않음
	 */
	private List<ErrorRow> documentQueryErrors(Api api) throws Exception {
		if (hasParameter(api, ModelAttribute.class)) {
			return List.of();
		}
		List<ErrorRow> errors = new ArrayList<>();
		for (String name : List.of("x2_unknown", "memberId")) {
			expectGateError(api.request(Map.of(), name + "=1"), ErrorType.INVALID_INPUT_VALUE, name);
		}
		errors.add(toRow(ErrorType.INVALID_INPUT_VALUE,
			"등록되지 않은 쿼리 이름(``memberId`` 같은 회원 ID 포함), error.data에 보낸 이름"));
		Map<String, QueryKind> queries = findSingleValueQueries(api);
		if (queries.isEmpty()) {
			return errors;
		}
		List<String> identifiers = new ArrayList<>();
		for (Map.Entry<String, QueryKind> query : queries.entrySet()) {
			String name = query.getKey();
			String valid = query.getValue().valid(api.handler(), name);
			expectGateError(api.request(Map.of(), name + "=" + valid + "&" + name + "=" + valid),
				ErrorType.INVALID_TYPE_VALUE, name);
			expectGateError(api.request(Map.of(), name + "="), ErrorType.INVALID_TYPE_VALUE, name);
			expectGateError(api.request(Map.of(), name + "=" + query.getValue().malformed),
				ErrorType.INVALID_TYPE_VALUE, name);
			if (query.getValue() == QueryKind.ID) {
				expectGateError(api.request(Map.of(), name + "=0"), ErrorType.INVALID_INPUT_VALUE, name);
				identifiers.add(name);
			}
		}
		String joined = String.join("·", queries.keySet());
		errors.add(toRow(ErrorType.INVALID_TYPE_VALUE, "값 하나를 받는 쿼리(" + joined
			+ ")를 두 번 보내거나 값이 비었거나(``이름=``) 그 형으로 읽지 못함(숫자는 ``-?[0-9]+``, 열거형은 정의된 이름 그대로), error.data에 그 이름"));
		if (!identifiers.isEmpty()) {
			errors.add(toRow(ErrorType.INVALID_INPUT_VALUE,
				"쿼리 " + String.join("·", identifiers) + " 값이 0 이하, error.data에 그 이름"));
		}
		return errors;
	}

	/**
	 * 입력 관문이 서비스 전에 던진 오류의 상태·코드와 error.data의 이름 한 항목
	 */
	private void expectGateError(MockHttpServletRequestBuilder request, ErrorType errorType, String field)
		throws Exception {
		clearInvocations(guardedServices());
		expectCoreError(request.cookie(SESSION), errorType, field);
		for (Object service : guardedServices()) {
			then(service).shouldHaveNoInteractions();
		}
	}

	/**
	 * 값 하나를 받는 쿼리(@RequestParam, 커서 size)의 이름과 종류
	 * 커서 cursor는 빈 값·중복·형식을 커서를 다시 만들 때 정해 제외
	 */
	private static Map<String, QueryKind> findSingleValueQueries(Api api) {
		Map<String, QueryKind> queries = new LinkedHashMap<>();
		for (MethodParameter parameter : api.handler().getMethodParameters()) {
			parameter.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
			RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
			CursorParam cursor = parameter.getParameterAnnotation(CursorParam.class);
			if (query != null && !MultipartResolutionDelegate.isMultipartArgument(parameter)) {
				String name = !query.name().isEmpty() ? query.name()
					: !query.value().isEmpty() ? query.value() : parameter.getParameterName();
				queries.put(name, QueryKind.from(parameter.getParameterType()));
			} else if (cursor != null) {
				queries.put(cursor.sizeParam(), QueryKind.INTEGER);
			}
		}
		return queries;
	}

	/**
	 * 관리자 경로는 세션 필터 판정과 무관하게 관리자 API
	 * 그 밖은 실제 세션 필터가 세션 없는 요청을 통과시키면 공개 API
	 */
	private Access findAccess(Api api) throws Exception {
		if (api.uri().startsWith("/api/v1/admin/")) {
			return Access.ADMIN;
		}
		AtomicBoolean passed = new AtomicBoolean();
		sessionAuthFilter.doFilter(new MockHttpServletRequest(api.method().name(), api.uri()),
			new MockHttpServletResponse(), (request, response) -> passed.set(true));
		return passed.get() ? Access.PUBLIC : Access.SIGNED_IN;
	}

	/**
	 * 세션 필터가 직접 쓰는 응답처럼 MVC 예외가 없는 오류의 상태와 코드
	 */
	private MvcResult expectError(MockHttpServletRequestBuilder request, ErrorType errorType) throws Exception {
		return mockMvc.perform(request)
			.andExpect(status().is(errorType.getStatus().value()))
			.andExpect(jsonPath("$.result").value(is("ERROR")))
			.andExpect(jsonPath("$.error.code").value(is(errorType.getCode().name())))
			.andReturn();
	}

	/**
	 * 쿠키 없는 요청에서 MVC 쿠키 리졸버가 세션 쿠키 누락으로 실패하는 인자
	 * defaultValue·@Nullable·이름 생략 같은 필수 여부 판정은 Spring에 맡김
	 */
	private List<MethodParameter> findRequiredSessionCookies(Api api) throws Exception {
		List<MethodParameter> required = new ArrayList<>();
		for (MethodParameter parameter : api.handler().getMethodParameters()) {
			if (!parameter.hasParameterAnnotation(CookieValue.class)) {
				continue;
			}
			parameter.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
			HandlerMethodArgumentResolver resolver = handlerAdapter.getArgumentResolvers().stream()
				.filter(candidate -> candidate.supportsParameter(parameter))
				.findFirst()
				.orElseThrow(() -> new IllegalStateException("No argument resolver for " + parameter));
			try {
				resolver.resolveArgument(parameter, new ModelAndViewContainer(),
					new ServletWebRequest(new MockHttpServletRequest()), null);
			} catch (MissingRequestCookieException exception) {
				if (SessionCookie.NAME.equals(exception.getCookieName())) {
					required.add(parameter);
				}
			}
		}
		return required;
	}

	/**
	 * 상태와 코드에 더해 MVC가 처리한 원인 예외의 타입까지 단언
	 * 같은 코드를 내는 다른 원인(누락된 헤더·매개변수 등)으로 대신 통과하지 않게 하려는 것
	 */
	private void expectError(MockHttpServletRequestBuilder request, ErrorType errorType,
		Class<? extends Exception> cause) throws Exception {
		assertThat(expectError(request, errorType).getResolvedException()).isInstanceOf(cause);
	}

	/**
	 * 상태와 코드에 더해 MVC가 처리한 예외가 그 ErrorType의 CoreException인지와 error.data의 매개변수 이름까지 단언
	 * 같은 코드를 내는 다른 원인(누락된 헤더·매개변수 등 스프링 MVC 예외)으로 대신 통과하지 않게 하려는 것
	 */
	private void expectCoreError(MockHttpServletRequestBuilder request, ErrorType errorType, String field)
		throws Exception {
		MvcResult result = mockMvc.perform(request)
			.andExpect(status().is(errorType.getStatus().value()))
			.andExpect(jsonPath("$.result").value(is("ERROR")))
			.andExpect(jsonPath("$.error.code").value(is(errorType.getCode().name())))
			.andExpect(jsonPath("$.error.data.length()").value(is(1)))
			.andExpect(jsonPath("$.error.data[0].field").value(is(field)))
			.andReturn();
		assertThat(result.getResolvedException())
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(errorType));
	}

	/**
	 * 문법·구조 오류처럼 어느 필드인지 알 수 없는 본문 오류의 null인 error.data까지 단언
	 */
	private void expectNoFieldError(MockHttpServletRequestBuilder request, ErrorType errorType,
		Class<? extends Exception> cause) throws Exception {
		MvcResult result = mockMvc.perform(request)
			.andExpect(status().is(errorType.getStatus().value()))
			.andExpect(jsonPath("$.error.code").value(is(errorType.getCode().name())))
			.andExpect(jsonPath("$.error.data").value(nullValue()))
			.andReturn();
		assertThat(result.getResolvedException()).isInstanceOf(cause);
	}

	/**
	 * 본문 읽기 실패가 error.data에 필드 한 항목을 담는지 단언
	 */
	private void expectBodyFieldError(MockHttpServletRequestBuilder request, ErrorType errorType, String field)
		throws Exception {
		MvcResult result = mockMvc.perform(request)
			.andExpect(status().is(errorType.getStatus().value()))
			.andExpect(jsonPath("$.error.code").value(is(errorType.getCode().name())))
			.andExpect(jsonPath("$.error.data.length()").value(is(1)))
			.andExpect(jsonPath("$.error.data[0].field").value(is(field)))
			.andReturn();
		assertThat(result.getResolvedException()).isInstanceOf(HttpMessageNotReadableException.class);
	}

	/**
	 * 요청 본문 읽기 매퍼가 아는 본문 타입의 첫 속성(JSON 이름과 자바 형)
	 * 같은 키와 형이 다른 값의 사례를 API마다 등록된 이름으로 만들려는 것
	 */
	private BeanPropertyDefinition findFirstBodyProperty(Api api) {
		JsonMapper mapper = handlerAdapter.getMessageConverters().stream()
			.filter(RequestBodyJsonHttpMessageConverter.class::isInstance)
			.map(converter -> ((RequestBodyJsonHttpMessageConverter)converter).getMapper())
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("No request body JSON converter"));
		Class<?> bodyType = Stream.of(api.handler().getMethodParameters())
			.filter(parameter -> parameter.hasParameterAnnotation(RequestBody.class))
			.findFirst()
			.orElseThrow()
			.getParameterType();
		return mapper._deserializationContext()
			.introspectBeanDescriptionForCreation(mapper.constructType(bodyType))
			.findProperties().getFirst();
	}

	private static ErrorRow toRow(ErrorType errorType, String situation) {
		return new ErrorRow(errorType.getStatus().value(), errorType.getCode().name(), errorType.getMessage(),
			situation);
	}

	private static boolean hasParameter(Api api, Class<? extends Annotation> annotation) {
		return Stream.of(api.handler().getMethodParameters())
			.anyMatch(parameter -> parameter.hasParameterAnnotation(annotation));
	}

	/**
	 * 파일을 받는 핸들러 여부, 판정은 Spring의 multipart 인자 규칙에 맡김
	 * consumes 선언과 무관하게 판정해 선언이 빠져도 415 확인이 사라지지 않게 하려는 것
	 */
	private static boolean hasMultipartArgument(Api api) {
		return Stream.of(api.handler().getMethodParameters())
			.anyMatch(MultipartResolutionDelegate::isMultipartArgument);
	}

	private static Optional<CursorParam> findCursorParam(Api api) {
		return Stream.of(api.handler().getMethodParameters())
			.map(parameter -> parameter.getParameterAnnotation(CursorParam.class))
			.filter(Objects::nonNull)
			.findFirst();
	}

	/**
	 * 핸들러마다 메서드와 경로가 하나씩이라는 전제
	 */
	private List<Api> findApis() {
		List<Api> apis = new ArrayList<>();
		for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
			RequestMappingInfo mapping = entry.getKey();
			if (mapping.getPatternValues().stream().noneMatch(path -> path.startsWith("/api/v1/"))) {
				continue;
			}
			assertThat(mapping.getPatternValues()).as(mapping.toString()).hasSize(1);
			assertThat(mapping.getMethodsCondition().getMethods()).as(mapping.toString()).hasSize(1);
			RequestMethod method = mapping.getMethodsCondition().getMethods().iterator().next();
			apis.add(new Api(RestDocsUtils.toSnippetId(entry.getValue()), method.asHttpMethod(),
				mapping.getPatternValues().iterator().next(), findPathVariables(entry.getValue()),
				findRequiredQueries(entry.getValue()), findRequiredHeaders(entry.getValue()), entry.getValue()));
		}
		apis.sort(Comparator.comparing(Api::operation));
		return apis;
	}

	/**
	 * 경로 변수 이름과 종류(선언 순서)
	 * 종류는 매개변수 형과 문자열 경로 변수의 @PathFormat으로 정함
	 */
	private static Map<String, PathKind> findPathVariables(HandlerMethod handler) {
		Map<String, PathKind> variables = new LinkedHashMap<>();
		for (MethodParameter parameter : handler.getMethodParameters()) {
			PathVariable variable = parameter.getParameterAnnotation(PathVariable.class);
			if (variable != null) {
				parameter.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
				String name = !variable.name().isEmpty() ? variable.name()
					: !variable.value().isEmpty() ? variable.value() : parameter.getParameterName();
				variables.put(name, PathKind.from(parameter));
			}
		}
		return variables;
	}

	/**
	 * 기본값 없는 필수 쿼리의 이름과 형식에 맞는 값
	 * 경로·본문·커서 검사가 같은 쿼리 단계의 누락과 함께 담기거나 누락으로 대신 실패하지 않게 하려는 것
	 */
	private static Map<String, String> findRequiredQueries(HandlerMethod handler) {
		Map<String, String> queries = new LinkedHashMap<>();
		for (MethodParameter parameter : handler.getMethodParameters()) {
			RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
			if (query != null && query.required() && ValueConstants.DEFAULT_NONE.equals(query.defaultValue())
				&& !MultipartResolutionDelegate.isMultipartArgument(parameter)) {
				parameter.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
				String name = !query.name().isEmpty() ? query.name()
					: !query.value().isEmpty() ? query.value() : parameter.getParameterName();
				queries.put(name, QueryKind.from(parameter.getParameterType()).valid(handler, name));
			}
		}
		return queries;
	}

	/**
	 * 필수 헤더는 형식에 맞는 값으로 채움
	 * 본문·커서 검사가 헤더 누락으로 같은 오류 코드를 내며 대신 통과하지 않게 하려는 것
	 */
	private static List<String> findRequiredHeaders(HandlerMethod handler) {
		List<String> headers = new ArrayList<>();
		for (MethodParameter parameter : handler.getMethodParameters()) {
			RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
			if (header != null && header.required()) {
				parameter.initParameterNameDiscovery(new DefaultParameterNameDiscoverer());
				headers.add(!header.name().isEmpty() ? header.name()
					: !header.value().isEmpty() ? header.value() : parameter.getParameterName());
			}
		}
		return headers;
	}

	private enum Access {
		PUBLIC("로그인 없이 호출할 수 있다."),
		SIGNED_IN("로그인이 필요하다."),
		ADMIN("활성 ADMIN 회원만 호출할 수 있다.");

		private final String sentence;

		Access(String sentence) {
			this.sentence = sentence;
		}
	}

	/**
	 * 경로 변수의 종류와 형식에 맞는 값·틀린 값(이미 인코딩한 원문)
	 */
	private enum PathKind {
		ID("1", "0x65", "``-?[0-9]+`` 10진 정수가 아니거나 64비트를 넘음(공백·16진·``+`` 부호·소수 포함)"),
		UUID_TEXT("00000000-0000-0000-0000-000000000001", "1-1-1-1-1", "8-4-4-4-12 36자 UUID가 아님(대소문자 무관)"),
		COMMON_CODE("AMENITY_TYPE", "1ABC", "영문자로 시작하고 영문·숫자·밑줄만 쓴 50자 이하가 아님"),
		PAYMENT_KEY("tgen_docs_payment_key", "a%20b", "공백 없는 ASCII 1~200자가 아님");

		private final String valid;
		private final String malformed;
		private final String situation;

		PathKind(String valid, String malformed, String situation) {
			this.valid = valid;
			this.malformed = malformed;
			this.situation = situation;
		}

		static PathKind from(MethodParameter parameter) {
			Class<?> type = parameter.getParameterType();
			if (type == Long.class || type == long.class) {
				return ID;
			}
			if (type == UUID.class) {
				return UUID_TEXT;
			}
			PathFormat format = parameter.getParameterAnnotation(PathFormat.class);
			if (format == null) {
				throw new IllegalStateException("Unclassified path variable " + parameter.getParameterName());
			}
			return format.value() == PathFormat.Kind.PAYMENT_KEY ? PAYMENT_KEY : COMMON_CODE;
		}
	}

	/**
	 * 값 하나를 받는 쿼리의 종류와 그 형으로 읽지 못하는 값
	 */
	private enum QueryKind {
		ID("%2B1"),
		INTEGER("0x10"),
		ENUM("%20");

		private final String malformed;

		QueryKind(String malformed) {
			this.malformed = malformed;
		}

		static QueryKind from(Class<?> type) {
			if (type == Long.class || type == long.class) {
				return ID;
			}
			if (type == Integer.class || type == int.class) {
				return INTEGER;
			}
			if (type.isEnum()) {
				return ENUM;
			}
			throw new IllegalStateException("Unclassified query parameter type " + type.getSimpleName());
		}

		String valid(HandlerMethod handler, String name) {
			if (this != ENUM) {
				return "1";
			}
			for (MethodParameter parameter : handler.getMethodParameters()) {
				RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
				if (query != null && parameter.getParameterType().isEnum()) {
					return ((Enum<?>)parameter.getParameterType().getEnumConstants()[0]).name();
				}
			}
			throw new IllegalStateException("No enum query parameter " + name);
		}
	}

	private record Api(String operation, HttpMethod method, String pattern, Map<String, PathKind> pathVariables,
		Map<String, String> requiredQueries, List<String> requiredHeaders, HandlerMethod handler) {

		/**
		 * 경로 변수와 필수 쿼리를 모두 형식에 맞는 값으로 채운 요청
		 * 요청 본문이나 커서보다 경로 변수 검사·필수 쿼리 누락이 먼저 실패하지 않게 하려는 것
		 */
		MockHttpServletRequestBuilder request() {
			return request(Map.of(), "");
		}

		/**
		 * 경로 변수 일부를 바꾼 원문(이미 인코딩한 값)과 쿼리 문자열을 그대로 쓴 요청
		 * 쿼리 문자열에 없는 필수 쿼리는 형식에 맞는 값으로 덧붙임
		 */
		MockHttpServletRequestBuilder request(Map<String, String> overrides, String query) {
			String path = Pattern.compile("\\{([^}:]+)[^}]*}").matcher(pattern)
				.replaceAll(variable -> Matcher.quoteReplacement(overrides.getOrDefault(variable.group(1),
					pathVariables.get(variable.group(1)).valid)));
			List<String> pieces = query.isEmpty() ? new ArrayList<>() : new ArrayList<>(List.of(query.split("&")));
			requiredQueries.forEach((name, value) -> {
				if (pieces.stream().noneMatch(piece -> piece.equals(name) || piece.startsWith(name + "="))) {
					pieces.add(name + "=" + value);
				}
			});
			String filled = String.join("&", pieces);
			MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method,
				URI.create(filled.isEmpty() ? path : path + "?" + filled));
			requiredHeaders.forEach(header -> request.header(header, "documentation-0001"));
			return request;
		}

		String uri() {
			return request().buildRequest(new MockServletContext()).getRequestURI();
		}
	}
}
