package kr.kro.airbob.core.support.error;

/**
 * CoreException의 data로 넘기는 필드 오류
 * 처리기가 응답의 errors[]로 옮김
 */
public record ErrorField(String field, String reason) {
}
