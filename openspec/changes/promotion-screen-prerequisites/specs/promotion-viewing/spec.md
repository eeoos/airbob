# Spec Delta

## ADDED Requirements

### Requirement: 상세는 회차의 상태를 정한 서버 시각을 알려 준다

상세의 200 응답은 `coupon`, `issuance_status`, `next_issue_start_at`을 정할 때 쓴 서버 시각을 `server_time`(`Z`가 붙은 UTC)으로 돌려준다. `coupon`이나 `next_issue_start_at`이 null이어도 `server_time`은 있다. (MUST)

#### Scenario: 발급 시작 직전과 정각에 조회한다

- **GIVEN** 재고가 남은 오늘 회차의 발급 시작이 `2026-12-28T03:00:00Z`다
- **WHEN** 서버 시각이 발급 시작 1마이크로초 전일 때와 정각일 때 회원이 상세를 조회한다
- **THEN** 둘 다 200이고 `server_time`은 차례로 `2026-12-28T02:59:59.999999Z`와 `2026-12-28T03:00:00Z`다
- **AND** `coupon.issuance_status`는 차례로 `UPCOMING`과 `OPEN`이다

#### Scenario: 보여 줄 회차가 없다

- **GIVEN** 오늘 회차를 아직 준비하지 못한 켜진 이벤트와 종료일이 어제인 켜진 이벤트가 있다
- **WHEN** 회원이 두 상세를 조회한다
- **THEN** 둘 다 200이고 `coupon`은 null이며 `server_time`은 조회한 시각이다
