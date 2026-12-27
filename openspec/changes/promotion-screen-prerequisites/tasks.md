# Tasks

번호 그룹 하나가 PR 하나다. 모두 이 저장소의 작업이다. 명세 요구사항은 제목으로, 설계 결정은 번호로 가리킨다.

## 1. 이벤트 상세의 서버 시각과 관리자 회차 조회의 저장된 발급 수

- [x] 1.1 "상세는 회차의 상태를 정한 서버 시각을 알려 준다"의 실패 테스트를 쓰고 `server_time`을 더한다(design 1). 같은 작업에서 계약 JSON `promotion-details.json`, REST Docs 필드 설명, `coupon.adoc`, `docs/api/coupons.md`(필드의 뜻과 시작 직후의 `CP005`), `docs/operations/coupon-time-contract.md`의 시각 표를 맞춘다. 검증: 두 시나리오와 `PromotionResponseDtoJsonTest` 통과, 앱의 시각을 DB와 다르게 둔 테스트에서 `server_time`이 DB 시각임, 상세의 SQL 수는 그대로임
- [x] 1.2 "회차 조회는 저장된 발급 수를 알려 준다"와 "발급 저장소가 멈춰도 회차를 조회할 수 있다"의 실패 테스트를 쓰고 `saved_count`를 더한다(design 2, 3). 격리 시나리오는 `CouponIssueQuarantineApiIntegrationTest`에, 저장소 중단은 `CouponIssueOutageApiIntegrationTest`에 둔다. 같은 작업에서 회차 응답 전체를 비교하는 기존 테스트, REST Docs 필드 설명, `coupon.adoc`, `docs/api/coupons.md`를 맞추고, `.claude/rules/coupon.md`의 Lists에 관리자 회차 조회도 Redis를 읽지 않는다고 적는다. 검증: 두 요구사항의 시나리오 통과, 기간을 보낸 조회의 SQL이 회차가 1개일 때와 31개일 때 똑같이 세 번임
- [x] 1.3 전체 빌드를 확인한다. 검증: `./gradlew spotlessApply` 뒤 `./gradlew build` 통과

## 2. 관리자의 이벤트 삭제

- [x] 2.1 "꺼져 있고 회차가 없는 이벤트만 지울 수 있다", "없는 이벤트를 지우려 하면 거절한다", "활성 ADMIN만 이벤트를 관리한다"의 실패 테스트를 쓰고 삭제 API와 `CP023`, `CP024`를 더한다(design 4, 5, 7). 같은 작업에서 REST Docs 테스트, `coupon.adoc`, `docs/api/coupons.md`에 경로와 거절 조건을 적는다. 검증: 세 요구사항의 시나리오와 `ApiDocumentationCoverageTest` 통과
- [x] 2.2 "이벤트를 지우면 이미지 파일도 지운다"의 실패 테스트를 쓰고 커밋된 뒤 파일을 지운다(design 6). 검증: 세 시나리오 통과, 커밋이 실패하면 파일을 지우지 않음
- [x] 2.3 "삭제와 겹친 요청은 먼저 처리된 쪽을 따른다"를 실제 MySQL의 행 잠금으로 겹쳐 확인한다(design 5, 6). 바로 통과하면 삭제가 이벤트를 잠그지 않고 읽도록 잠시 바꿔 실패하는지 보고 되돌린다. 검증: 세 시나리오 통과. 이미지 업로드는 삭제가 먼저 끝난 경우와 업로드가 먼저 끝난 경우를 각각 만들어 확인함
- [x] 2.4 5분 확인 도중에 이벤트가 지워진 경우의 실패 테스트를 `PromotionCouponSchedulerTest`에 쓰고 `HANDLED_BY_OTHERS`에 `PROMOTION_NOT_FOUND`를 더한다(design 5). 검증: 알림 단계를 부르지 않고 다음 이벤트를 이어서 처리함
- [x] 2.5 `docs/operations/coupon-issuance-operations.md`의 "매일 여는 이벤트" 표에 지우기를, `docs/architecture/code-structure.md`에 삭제 흐름을 적고, `openspec/specs/promotion-management/spec.md`의 Purpose에 지우기를 넣는다. 검증: `openspec validate --specs --strict` 통과
- [ ] 2.6 전체 빌드를 확인한다. 검증: `./gradlew spotlessApply` 뒤 `./gradlew build` 통과

## Workflow follow-up

- PR마다 push 전에 Codex 리뷰를, PR을 연 뒤 Claude 리뷰를 거친다.
- 2번 PR의 리뷰 수정이 끝나면 구현이 명세와 맞는지 검증(verify)한 뒤, 머지 전에 그 PR에서 이 변경을 아카이브한다.
- airbob-front의 이벤트 화면과 관리자 화면은 그 저장소에서 따로 진행한다.
