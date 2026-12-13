package kr.kro.airbob.core.support.cursor.resolver;

import java.util.List;

import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorPayload;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class AbstractCursorParamArgumentResolver<C extends CursorPayload, R>
	implements HandlerMethodArgumentResolver {

	private static final int MIN_SIZE = 1;
	private static final String INVALID_CURSOR_REASON = "이전 응답의 next_cursor 값이어야 합니다.";

	protected final CursorDecoder cursorDecoder;

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		return parameter.hasParameterAnnotation(CursorParam.class)
			&& parameter.getParameterType().equals(getSupportedRequestType());
	}

	@Override
	public Object resolveArgument(
		MethodParameter parameter,
		ModelAndViewContainer mavContainer,
		NativeWebRequest webRequest,
		WebDataBinderFactory binderFactory) {
		CursorParam annotation = parameter.getParameterAnnotation(CursorParam.class);

		int size = parseSize(webRequest, annotation);
		C cursorData = parseCursorData(webRequest, annotation);

		return createRequest(size, cursorData);
	}

	// 풀 수 없는 커서는 400(C010)과 cursor 매개변수 한 항목
	private C parseCursorData(
		NativeWebRequest webRequest,
		CursorParam annotation) {
		String cursorParam = webRequest.getParameter(annotation.cursorParam());

		try {
			return cursorDecoder.decode(
				cursorParam,
				getCursorDataType());
		} catch (CoreException exception) {
			throw new CoreException(exception.getErrorType(),
				List.of(new ErrorField(annotation.cursorParam(), INVALID_CURSOR_REASON)));
		}
	}

	// 정수가 아닌 크기(빈 값, 32비트 넘침 포함)는 400(C004), 범위 밖은 400(C001)
	// 둘 다 size 매개변수와 허용 범위를 담은 사유
	private int parseSize(
		NativeWebRequest webRequest,
		CursorParam annotation) {
		String sizeParam = webRequest.getParameter(annotation.sizeParam());

		int size;
		try {
			size = sizeParam != null
				? Integer.parseInt(sizeParam)
				: annotation.defaultSize();
		} catch (NumberFormatException exception) {
			throw new CoreException(ErrorType.INVALID_TYPE_VALUE,
				List.of(ErrorField.ofNotIntegerBetween(annotation.sizeParam(), MIN_SIZE, annotation.maxSize())));
		}

		if (size < MIN_SIZE || size > annotation.maxSize()) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE,
				List.of(ErrorField.ofOutOfRange(annotation.sizeParam(), MIN_SIZE, annotation.maxSize())));
		}

		return size;
	}

	protected abstract Class<R> getSupportedRequestType();

	protected abstract Class<C> getCursorDataType();

	protected abstract R createRequest(int size, C cursorData);
}
