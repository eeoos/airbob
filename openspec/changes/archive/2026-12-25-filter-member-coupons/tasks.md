# Tasks

번호 그룹 하나가 PR 하나다. 모두 이 저장소의 작업이다. 명세 요구사항은 제목으로, 설계 결정은 번호로 가리킨다.

## 1. 내 쿠폰 목록의 상태 필터

- [x] 1.1 동작을 바꾸지 않고 상태 판정을 조회 SQL로 옮긴다(design 1, 3). `CASE` 식의 enum 결과를 Hibernate가 읽는지 먼저 확인하고, `MemberCouponProjection`의 `used`를 `status`로 바꾼 뒤 `resolve()`와 `MemberCouponPage.Item`을 지운다. 이 상태를 Java로 계산하던 `CouponQueryServiceTest`, `CouponResponseDtoJsonTest`, `CouponControllerTest`의 준비 코드를 맞춘다. 검증: `MemberCouponReadIntegrationTest`의 경계 9가지와 계약 JSON `member-coupons.json`이 기대값을 바꾸지 않고 통과, SQL 한 번과 12개 열 유지, `CASE`의 조건 순서와 등호를 하나씩 잠시 바꾸면 경계 테스트가 실패함
- [x] 1.2 "filterType에 해당하는 상태의 쿠폰만 나온다", "필터를 적용한 뒤 페이지를 나눈다"의 실패 테스트를 실제 MySQL로 쓰고 `MemberCouponFilterType`과 조회 조건을 구현한다(design 2, 3). 경계 9가지마다 세 필터에 나오는지를 enum의 묶음이 아니라 명세의 표에서 옮긴 기대값으로 확인한다. 검증: 두 요구사항의 시나리오 통과, 필터를 넣어도 SQL은 한 번, "필터를 생략하면 보유한 쿠폰이 모두 나온다"의 기존 테스트 통과
- [x] 1.3 "filterType은 정해진 값만 받는다", "다른 필터에서 받은 커서를 거절하지 않는다"의 실패 테스트를 쓰고 컨트롤러에 `filterType`을 더한다(design 4). 같은 작업에서 REST Docs 테스트와 `coupon.adoc`에 매개변수, 필터별 상태 표, 400/`C004`를 적는다. 검증: 두 요구사항의 시나리오와 `ApiDocumentationCoverageTest` 통과
- [x] 1.4 "사용과 복원이 다음 조회의 필터 결과에 반영된다"를 `MemberCouponsApiIntegrationTest`에 HTTP와 실제 MySQL로 더한다. 바로 통과하면 필터의 상태 묶음을 잠시 바꿔 실패하는지 본다. 검증: 세 시나리오 통과
- [x] 1.5 구현한 SQL을 별도 MySQL 컨테이너에서 한 회원이 3,650장을 보유한 데이터로 `EXPLAIN ANALYZE`해 design 5를 확인한다. 검증: 세 필터의 실행 계획과 시간을 PR 본문에 적음. 수십 ms를 넘으면 인덱스 결정을 사용자와 다시 정함
- [x] 1.6 `docs/api/coupons.md`에 필터와 상태 표, 필터를 바꾸면 커서 없이 다시 읽는 것, 캠페인 목록과 합쳐 발급 여부를 정하는 화면은 필터를 쓰지 않는 것을 적고, `docs/architecture/code-structure.md`의 "발급·보유 상태는 도메인 레코드가 계산한다"를 고친다. 검증: `./gradlew spotlessApply` 뒤 `./gradlew build` 통과

## Workflow follow-up

- 이 브랜치는 `feat/daily-coupon-policy`에서 나왔다. 그 브랜치의 PR이 머지된 뒤 `main` 위로 옮겨 push한다.
- PR의 리뷰 수정이 끝난 뒤 머지 전에 그 PR에서 이 변경을 아카이브한다.
- airbob-front의 쿠폰함(`add-member-coupon-wallet`의 둘째 PR)은 확정된 계약으로 그 저장소에서 따로 진행한다.
