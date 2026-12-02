package kr.kro.airbob.test.api;

/**
 * 오류 표의 한 행
 * 테스트가 상태와 코드를 단언한 응답만 표현
 */
public record ErrorRow(int status, String code, String message, String situation) {
}
