package kr.kro.airbob.core.api.input;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 문자열 경로 변수(@PathVariable String)의 형식
 * 입력 관문이 조회·캐시 전에 이 형식으로 원문을 검사하고 벗어나면 400(C004)
 * 형식을 적지 않은 문자열 경로 변수는 앱 시작 때 실패
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface PathFormat{

	Kind value();

	enum Kind {
		/** 공통 코드 그룹·코드 식별자: 영문자로 시작, 영문·숫자·밑줄만, 50자 이하 */
		COMMON_CODE_IDENTIFIER,
		/** 결제 키: 공백 없는 ASCII(U+0021~U+007E) 1~200자 */
		PAYMENT_KEY
	}
}
