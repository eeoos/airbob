# Tasks

번호 그룹 하나가 PR 하나다. 모두 이 저장소의 작업이다. 명세 요구사항은 제목으로 가리킨다.

## 1. 로그인 회원 조회에 역할 추가

- [x] 1.1 "로그인 회원 조회는 회원의 현재 역할을 함께 응답한다"의 실패 테스트를 쓰고 `role`을 추가한다. 역할은 따로 조회하지 않고 `MemberRepository.findProfileByIdAndStatus`가 함께 읽어 `MemberProfile`과 `MeInfo`로 넘긴다. 같은 작업에서 계약 JSON `auth-me-profile.json`, REST Docs 필드 설명, `auth.adoc`, `docs/api/conventions.md`의 응답 표를 맞춘다. 검증: `AuthControllerTest`가 `MEMBER`와 `ADMIN` 응답을 확인하고, `MemberProfileReadQueryIntegrationTest`가 실제 MySQL에서 역할별 값과 SQL 한 번, 열 4개, 엔티티 로드 0건을 확인함
- [x] 1.2 `MemberRoleManagementIntegrationTest`의 기존 세션 테스트에서 역할이 바뀐 두 회원의 `auth/me` 응답 `role`을 확인한다. "관리자 API의 권한은 요청마다 서버가 확인한다"의 두 시나리오(403/`M006`, 200)는 이 테스트가 이미 확인한다. 바로 통과하면 조회가 고정된 역할을 내도록 잠시 바꿔 실패하는지 보고 되돌린다. 검증: 역할이 바뀐 뒤의 시나리오 통과, `AdminAuthFilter`는 바뀌지 않음
- [x] 1.3 전체 빌드로 기존 동작이 그대로인지 확인한다. 검증: "회원을 확인하지 못하면 역할을 응답하지 않는다"를 확인하는 `InactiveMemberSessionIntegrationTest`와 `AuthSessionFlowIntegrationTest`가 기대값을 바꾸지 않고 통과, `./gradlew spotlessApply` 뒤 `./gradlew build` 통과

## Workflow follow-up

- PR의 리뷰 수정이 끝나면 구현이 명세와 맞는지 검증(verify)한 뒤, 머지 전에 그 PR에서 이 변경을 아카이브한다.
- airbob-front의 관리자 메뉴는 그 저장소에서 따로 진행한다.
