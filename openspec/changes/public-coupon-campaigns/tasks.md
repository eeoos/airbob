# Tasks

번호 그룹 하나가 PR 하나다. 모두 이 저장소의 작업이다. 명세 요구사항은 제목으로, 설계 결정은 번호로 가리킨다.

## 1. 쿠폰 캠페인 목록의 비로그인 조회

- [x] 1.1 "목록은 로그인 여부와 관계없이 같은 기준으로 보인다", "세션을 확인할 수 없어도 목록을 조회할 수 있다"의 실패 테스트를 쓰고 `SessionAuthFilter`의 공개 GET 경로에 목록을 더한다(design 1). `CouponCampaignListingApiIntegrationTest`의 `rejectsAnonymousBeforeSizeCheck`를 비로그인 시나리오 둘로 바꾸고 무효한 쿠키의 시나리오를 더한다. 세션 저장소가 멈춘 시나리오는 공유 Redis를 멈출 수 없으므로 `SessionAuthFilterPublicPathTest`의 공개 GET 장애 테스트에 이 경로를 더해 확인하고, 같은 클래스의 HEAD 테스트에도 더한다. 목록만 열렸는지는 같은 클래스의 로그인 필요 경로 테스트에 `GET /api/v1/coupons/1/issue`를 더해 확인한다. 검증: 새 시나리오의 테스트가 구현 전에 실패하고(비로그인과 무효한 쿠키는 401, 세션 저장소 장애는 필터 밖으로 나온 예외) 구현 뒤 통과. 경로를 잠시 `/api/v1/coupons/**`로 넓히면 더한 로그인 필요 경로 테스트가 실패함. 발급 요청, 발급 결과 확인, 내 쿠폰 목록, 관리자 API의 기존 401 테스트는 고치지 않고 통과
- [x] 1.2 API 문서를 공개 API로 맞춘다(design 2). `CouponControllerTest`의 캠페인 조회 테스트에서 세션 쿠키와 그 문서 항목을 빼고, `coupon.adoc`에서 이 API의 쿠키 표와 첫머리의 로그인 안내를 고친다. 검증: `./gradlew :core:core-api:asciidoctor`로 만든 HTML에서 이 API에 쿠키 표가 없고 공통 오류가 "로그인 없이 호출할 수 있다"이며 401 행이 없음. 내 쿠폰 조회, 발급, 발급 결과 확인은 "로그인이 필요하다" 그대로임
- [x] 1.3 안내 문서와 기준 명세의 목적을 맞춘다. `docs/api/coupons.md` 첫 문단의 로그인 안내, `docs/api/conventions.md`의 비로그인 호출을 지원하는 API 목록과 "쿠폰 캠페인 목록을 포함한 다른 API는 로그인이 필요하다", `openspec/specs/coupon-campaign-listing/spec.md`의 Purpose에 있는 "로그인한 회원이"를 고친다. Purpose는 델타로 바뀌지 않아 직접 고친다. 검증: `docs/`, `core/core-api/src/docs/`와 기준 명세의 Purpose에서 캠페인 목록에 로그인이 필요하다는 문장이 검색되지 않음
- [x] 1.4 전체 빌드로 마무리한다. 검증: `./gradlew spotlessApply`가 바꾼 것을 커밋한 뒤 커밋하지 않은 변경 없이 `./gradlew build` 통과

## Workflow follow-up

- PR의 리뷰 수정이 끝나면 `openspec-verify-change`로 확인한 뒤, 머지 전에 그 PR에서 이 변경을 아카이브한다. 아카이브한 뒤 `openspec/specs/`에서 캠페인 목록에 로그인이 필요하다는 문장이 검색되지 않는지 확인한다.
- airbob-front의 공개 이벤트 페이지(`add-daily-coupon-event`)는 확정된 계약으로 그 저장소에서 따로 진행한다.
