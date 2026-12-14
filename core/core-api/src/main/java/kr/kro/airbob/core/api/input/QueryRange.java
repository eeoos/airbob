package kr.kro.airbob.core.api.input;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 정수 쿼리 매개변수(@RequestParam int·Integer)의 허용 범위
 * 입력 관문이 쿼리 단계에서 검사하고 벗어나면 400(C001)과 그 이름, 범위를 담은 사유
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface QueryRange{

	int min();

	int max();
}
