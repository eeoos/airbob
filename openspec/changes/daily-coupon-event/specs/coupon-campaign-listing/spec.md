# Spec Delta

## ADDED Requirements

### Requirement: 목록은 이벤트 날짜로 이벤트 캠페인을 구분하게 한다

캠페인 목록의 각 항목은 `event_date`에 이벤트의 한국 날짜를 `YYYY-MM-DD`로 담고, 이벤트가 아닌 일반 캠페인이면 null을 담는다. (MUST)

#### Scenario: 이벤트 캠페인과 일반 캠페인이 함께 있다

- **GIVEN** 공개된 캠페인으로 `event_date`가 2026년 12월 28일인 것과 이벤트 날짜 없이 만든 것이 하나씩 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 `event_date`는 앞의 것이 `"2026-12-28"`, 뒤의 것이 null이다

#### Scenario: 발급 시작의 UTC 날짜가 이벤트 날짜와 다르다

- **GIVEN** `event_date`가 2026년 12월 28일이고 발급 시작이 `2026-12-27T17:00:00Z`(한국 시간 12월 28일 02시)인 공개 캠페인이 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인의 `event_date`는 `"2026-12-28"`이다
