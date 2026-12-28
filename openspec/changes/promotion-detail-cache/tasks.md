# Tasks

번호 그룹 하나가 PR 하나다. 모두 이 저장소의 작업이다. 명세 요구사항은 제목으로, 설계 결정은 번호로 가리킨다.

## 1. 이벤트 상세의 1초 로컬 캐시

- [x] 1.1 읽은 데이터에서 그 시각의 상세를 만드는 `PromotionDetailSnapshot`을 단위 테스트부터 만들고, `PromotionQueryService.getPromotion`이 이것으로 답하게 한다(design 1, 2, 3). 아직 캐시하지 않아 동작은 그대로다. 저장된 발급 수는 담은 회차 모두의 것을 한 번에 읽는다. 검증: 발급 시작, 발급 종료, 한국 날짜가 바뀌는 순간의 앞뒤를 한 번 읽은 데이터로 계산하는 단위 테스트 통과, 기존 상세 통합 테스트 통과, 상세의 SQL이 회차 하루치와 열흘치에서 똑같이 세 번임(DB 시각은 테스트가 고정해 세지 않음, `readsCouponsOnce`의 기대값을 두 번에서 바꿈)
- [x] 1.2 "상세는 읽은 내용을 1초까지 다시 쓴다"와 "읽은 내용을 다시 쓰는 동안에도 시각은 흐른다"의 실패 테스트를 쓰고 `PromotionDetailCache`를 더한다(design 1~5, 7). 같은 작업에서 `CouponApiScenarioSupport`에 캐시의 시계를 움직이는 방법을 넣는다. 검증: 두 요구사항의 시나리오 통과, 1초 안의 두 번째 조회는 SQL이 0번이고 트랜잭션을 열지 않음, 없거나 꺼진 이벤트도 같음, DB 시각을 읽는 동안 단조 시계가 흘러도 `server_time`이 DB 시각을 앞서지 않음, 쿠폰 도메인의 기존 통합 테스트 통과
- [x] 1.3 "읽기 실패는 다시 쓰지 않는다"의 실패 테스트를 쓰고 진행 중인 읽기를 공유하게 한다(design 6). 먼저 `LoadingCache`로 두면 함께 기다리던 요청이 차례로 다시 읽어 실패하는지 본다. 검증: 두 시나리오 통과, 같은 이벤트를 함께 조회한 요청 수와 관계없이 읽기가 한 번임(성공과 실패 모두), 기다리던 요청이 받는 예외가 처음 읽은 요청의 것과 같음
- [x] 1.4 바뀐 시나리오에 맞춰 기존 테스트를 고친다: `promotion-management`의 이름 변경과 끄기, `promotion-coupon-management`의 발급 종료 앞당기기와 회차 삭제, `promotion-viewing`의 매진. 끄기 직전에 조회한 상세가 남아 있어도 발급은 바로 404/`CP001`인 시나리오를 `PromotionSwitchApiIntegrationTest`에 더한다. 검증: 바뀐 시나리오의 테스트 통과
- [x] 1.5 문서를 맞춘다. 검증: `./gradlew test`의 REST Docs 테스트 통과, 아래 문서에 "바로"나 "읽은 DB 시각"이라고 남은 옛 설명이 없음
  - `docs/api/coupons.md`, `coupon.adoc`: 바뀐 내용과 매진이 상세에 최대 1초 늦게 보이는 것, 새로고침하면 `SOLD_OUT` 다음에 `OPEN`이 보일 수 있는 것, `server_time`의 뜻, 켠 이벤트가 상세에 바로 나온다는 문장
  - `docs/operations/coupon-time-contract.md`: 이벤트 상세의 현재 시각을 구하는 방법
  - `docs/operations/coupon-issuance-operations.md`: 끄기와 매진 표시가 상세에 늦게 보이는 것
  - `docs/architecture/code-structure.md`: 상세 조회의 흐름과 `PromotionDetailCache`
  - `.claude/rules/coupon.md`: 상세는 읽은 DB 시각에 단조 시계로 흐른 시간을 더하고 앱의 달력 시계를 쓰지 않는 것, 완성된 응답을 담지 않는 것, 관리자 변경에서 비우지 않는 것
- [x] 1.6 전체 빌드를 확인한다. 검증: `./gradlew spotlessApply` 뒤 `./gradlew build` 통과

## 2. 상세 조회 부하 도구와 측정 기록

- [x] 2.1 `load-test/`의 로컬 측정 도구에 이벤트 상세 조회 부하를 더하고 `load-test/README.md`에 실행 방법과 결과의 뜻을 적는다(design 8). 검증: `load-test/k6/test`의 테스트와 짧은 부하 한 번이 끝까지 통과
- [ ] 2.2 `623a6db7`과 1번 그룹을 마친 커밋의 jar를 같은 조건으로 번갈아 세 번씩 재고 `docs/performance/history/`에 기록한다. 검증: 요청 수와 관계없이 상세의 SELECT가 이벤트마다 초당 약 네 번임, 못 보낸 요청과 무효 회차를 빼지 않고 적음, `docs/performance/README.md`에서 기록으로 이어짐
- [ ] 2.3 전체 빌드를 확인한다. 검증: `./gradlew build` 통과

## Workflow follow-up

- PR마다 push 전에 Codex 리뷰를, PR을 연 뒤 Claude 리뷰를 거친다.
- 2번 PR의 리뷰 수정이 끝나면 구현이 명세와 맞는지 검증(verify)한 뒤, 머지 전에 그 PR에서 이 변경을 아카이브한다.
- airbob-front의 이벤트 화면은 그 저장소에서 따로 진행한다.
