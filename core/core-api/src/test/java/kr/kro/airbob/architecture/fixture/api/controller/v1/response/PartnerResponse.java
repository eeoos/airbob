package kr.kro.airbob.architecture.fixture.api.controller.v1.response;

/**
 * core.api.controller 밖이지만 경로가 컨트롤러 응답 패키지와 같은 클래스
 * 컨트롤러 DTO 이름 규칙(*ResponseDto)의 대상이 아님을 확인하는 픽스처(NamingRulesFixtureTest)
 */
public record PartnerResponse() {
}
