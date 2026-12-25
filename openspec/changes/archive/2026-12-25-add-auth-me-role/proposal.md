# Proposal

## Why

airbob-front는 오른쪽 위 사용자 메뉴의 "관리자" 항목을 관리자에게만 보여 주려고 한다. 지금 `GET /api/v1/auth/me`는 회원 ID, 이메일, 닉네임만 응답해, 로그인한 회원이 관리자인지 화면이 알 방법이 없다.

## What Changes

- `GET /api/v1/auth/me`의 200 응답에 회원의 현재 역할 `role`을 추가한다. 값은 기존 `MemberRole` 그대로 `MEMBER` 또는 `ADMIN`이다.
- 기존 필드 `id`, `email`, `nickname`과 오류 응답은 그대로다.

### 제외하는 범위

- 관리자 API의 권한 확인. 지금처럼 서버가 요청마다 MySQL에서 역할을 읽어 판정한다. 응답의 `role`은 화면 표시에만 쓴다.
- 세션에 역할을 저장하는 것, 로그인 응답에 역할을 넣는 것.
- 역할의 종류와 역할 변경 API.
- 사용자 메뉴 화면. airbob-front에서 따로 진행한다.

## Capabilities

### New Capabilities

- `current-member-profile`: 로그인한 회원이 자기 계정 정보와 역할을 확인하는 조회(`GET /api/v1/auth/me`)

### Modified Capabilities

없음.

## Impact

**API**

- 바뀜: `GET /api/v1/auth/me`(응답 필드 `role` 추가). 필드가 늘기만 하므로 기존 호출은 그대로 호환된다.

**airbob-front (`../airbob-front`, `04f1140` 기준으로 확인)**

- 이 API를 부르는 곳은 `src/features/auth/api/authApi.ts`의 `getViewer` 하나다. `authMapper.ts`가 `id`, `email`, `nickname`만 골라 담으므로, 프런트를 고치기 전에는 `role`이 와도 화면이 달라지지 않는다.
- 메뉴에 쓰려면 `wire.ts`, `authMapper.ts`, `model/auth.ts`에 `role`을 더하고 `src/app/header/UserMenu.tsx`까지 넘겨야 한다. 계약 JSON 사본 `__fixtures__/auth-me-profile.json`도 맞춘다.
- 운영 백엔드 배포는 멈춰 있고 프런트는 계속 배포된다. 이 변경이 운영에 배포되기 전에는 응답에 `role`이 없으므로, 프런트는 `role`이 없으면 관리자 항목을 숨겨야 한다.

**코드와 문서**

- `core.domain.member`의 프로필 조회(`MemberProfile`, `MemberRepository`)와 `MemberResponseDto.MeInfo`
- 문서: `auth.adoc`, `docs/api/conventions.md`

**데이터베이스와 운영**

- 이미 있는 `member.role`(NOT NULL)을 같은 조회에서 함께 읽는다. 스키마, 세션, 배포 설정은 바뀌지 않는다.
