# Airbob API 사용 안내

Airbob V1 API의 요청·응답 구조는 [API 문서](https://api.airbob.cloud/docs/index.html)로 확인한다. 컨트롤러 테스트(Spring REST Docs)가 실제 요청과 응답으로 만든 문서다. 호출 순서와 업무 규칙은 아래 사용 가이드를 함께 읽는다. 일반 회원·호스트 API와 ADMIN API가 한 문서에 있고, 각 API의 공통 오류 표에 로그인과 관리자 권한이 필요한지 적혀 있다.

| 목적 | 문서 |
|---|---|
| API별 요청·응답 필드, 매개변수, 예시, 오류 | [API 문서](https://api.airbob.cloud/docs/index.html) |
| 인증·회원·숙소 작성·예약 달력·이미지·공통 규칙 | [사용 규칙](conventions.md) |
| 견적부터 예약·결제·취소까지 | [예약과 결제](reservation-payment.md) |
| 쿠폰 조회·발급·관리 | [쿠폰](coupons.md) |
| 리뷰 작성·목록·평점·이미지 | [리뷰](reviews.md) |
| 위시리스트 생성·저장 여부·메모·페이지 조회 | [위시리스트](wishlists.md) |
| 최근 본 숙소 기록·보관 기간·조회·삭제 | [최근 본 숙소](recently-viewed.md) |
| 숙소 검색 조건·미지원 필터·페이지 제한 | [검색](search.md) |
| 공통 코드 공개 조회·그룹/코드 관리·캐시 반영 | [공통 코드](common-codes.md) |
| 호스트 정산 조회·월 집계·지급 완료 기록 | [정산](settlements.md) |
| 관리자 일별 매출·환불 집계·재집계 | [매출 통계](revenue-statistics.md) |

## 문서 열기

배포된 문서는 [https://api.airbob.cloud/docs/index.html](https://api.airbob.cloud/docs/index.html)이며 로그인 없이 열린다. 문서는 API를 호출하지 않는다. 인증이 필요한 API는 `POST /api/v1/auth/login`이 발급한 HttpOnly `SESSION_ID` 쿠키로 호출하며, 쿠키 동작은 [사용 규칙](conventions.md)에 있다.

로컬에서는 `./gradlew :core:core-api:asciidoctor`로 만든 `core/core-api/build/docs/asciidoc/index.html`을 연다. `bootJar`로 만든 앱을 실행하면 같은 문서를 `/docs/index.html`로 제공한다.

Notion에서는 이 문서와 API 문서의 링크를 공유할 수 있다. API 필드 목록의 원본은 저장소의 REST Docs 테스트다.

## 문서 생성

JDK 21에서 실행한다. 문서 테스트는 실제 Controller, DTO, Jackson 설정, 인증 필터와 매개변수 해석기를 쓰고 서비스를 테스트 대역으로 바꾼다. MySQL·Redis·Kafka·Elasticsearch·외부 결제 연결이 필요하지 않다.

```bash
# 컨트롤러 문서 테스트를 실행해 스니펫을 core/core-api/build/generated-snippets/에 쓴다.
./gradlew :core:core-api:restDocsTest

# 모든 API와 핸들러가 읽는 요청 입력이 문서에 있는지 확인한다(restDocsTest를 먼저 실행한다).
./gradlew :core:core-api:restDocsCoverageTest

# src/docs/asciidoc/index.adoc과 스니펫으로 HTML을 만든다(앞의 두 작업을 먼저 실행한다).
./gradlew :core:core-api:asciidoctor
```

`./gradlew build`의 `check`도 세 작업을 실행한다. `bootJar`는 만든 HTML을 JAR의 `static/docs`에 넣고, 문서가 빠지면 실패한다.

## API를 수정할 때

1. Controller·DTO와 실제 동작을 먼저 변경하고 관련 테스트를 수정한다.
2. 그 컨트롤러의 REST Docs 테스트(`core/core-api/src/test/java/kr/kro/airbob/core/api/controller/v1/<도메인>/`)에서 요청·응답 필드 설명과 오류 사례를 갱신한다. 문서에 없는 필드가 응답에 있으면 테스트가 실패한다. 핸들러가 읽는 경로·쿼리 매개변수, 헤더, 쿠키, 파일 파트를 더하거나 빼면 서술자도 맞춘다. 테스트가 보내지 않는 선택 매개변수도 서술자가 없으면 `ApiDocumentationCoverageTest`가 실패한다.
3. 새 API는 도메인 문서(`core/core-api/src/docs/asciidoc/<도메인>.adoc`)에 절을 더한다. 문서화하지 않은 API가 있으면 `ApiDocumentationCoverageTest`가 실패한다.
4. 호출 순서나 오류 처리 방법이 달라졌다면 해당 사용 가이드를 수정한다.
5. 코드·테스트·AsciiDoc·가이드를 같은 PR에 포함한다.

성공·실패 예시에는 가상의 식별자와 `example.invalid` 이메일을 사용한다. `core/core-api/src/docs/`가 바뀌면 머지 뒤 바로 배포되고, REST Docs 테스트만 바뀌면 그 문서 변경은 다음 배포 때 함께 나간다.

## 검증 범위

문서 테스트는 실제 MVC 요청으로 응답 상태·필드·값과 오류 코드를 단언한다. 모든 `/api/v1` API가 문서에 있어야 하고, 핸들러가 읽는 요청 입력(경로·쿼리 매개변수, 헤더, 쿠키, 파일 파트의 이름과 요청 본문 유무)이 그 API의 입력 표와 같아야 하고, 문서 테스트가 만든 입력 표는 모두 옵션 없이(`[]`) 한 번씩 include해야 한다(`ApiDocumentationCoverageTest`). 도메인 문서를 잇는 include에도 옵션을 붙이지 않고, 같은 문서를 두 번 잇지 않는다. 검사는 스니펫·공통 스니펫·도메인 문서 세 형태의 include만 받는다. 핸들러 밖에서 `SessionAuthFilter`가 읽는 세션 쿠키(`SESSION_ID`)만 핸들러가 읽지 않아도 문서에 둘 수 있다. 요청 본문 필드는 본문이 있는지만 비교하므로, 테스트가 보내지 않는 선택 필드는 서술자를 직접 챙긴다. 인증·관리자 권한·JSON 본문·Content-Type·커서 오류는 공통 오류 검사(`CommonErrorsDocumentationTest`)가 모든 API에 실제 요청으로 확인한다. 회원 식별자를 쿼리 입력으로 받지 않는지도 검사한다(`MemberIdentityInputTest`). 서비스는 테스트 대역이므로 아래 테스트가 업무 동작을 확인한다.

| 영역 | 추가 검증 |
|---|---|
| 인증 | 실제 MVC·Redis의 로그인·세션 쿠키·로그아웃 흐름 |
| 회원 | MySQL의 가입·중복·동시 요청, 역할 변경 입력·응답 |
| 숙소 | 응답 스키마, 임시 HTTP 서버의 multipart·파일 크기·전체 요청 크기 제한. 실제 S3 업로드는 수행하지 않음 |
| 예약 | MySQL의 견적·체크아웃·보유 해제·결제 시도·조회와 MVC 요청·응답·오류 |
| 결제 | MySQL의 승인·취소·조회·대사·미결제 확정과 API 상태·응답 |
| 쿠폰 | MySQL의 생성 ID·재고 준비 연결·길이·시간 입력·롤백과 조회 상태·수정 조건·오류 |
| 리뷰 | MySQL의 작성 자격·세 정렬의 커서 조회·동시 작성/수정/삭제 집계와 HTTP 업로드 제한 |
| 위시리스트 | MySQL의 목록·저장 상태·상세·동시 변경의 개수·대표 숙소 정합성과 입력·오류 |
| 최근 본 숙소 | Redis의 재기록·동시 추가·100개 제한·만료·삭제, MySQL과 연계한 공개 상태·현재 정보·조회 순서 |
| 검색 | 배포와 같은 매핑·Nori를 사용하는 Elasticsearch의 조건·날짜·지도·인원·페이지 경계와 MVC 입력·응답 |
| 공통 코드 | MySQL의 동시 생성·기본값·부분 수정·길이 경계, 캐시 만료 후 조회와 공개/ADMIN 권한 |
| 정산 | MySQL·Redis의 월 집계·지급·동시 지급·재집계 경합·환불 정산·조회 범위와 MVC 계약 |
| 매출 통계 | MySQL의 UTC 날짜 경계·환불 날짜 대체·원장 행별 건수·빈 날짜·재집계·구간 전체 롤백 |
| 공통 HTTP 처리 | 405 메서드 오류·Allow 헤더, Content-Type 오류, 허용된 프런트엔드의 Location·Retry-After 접근 |

CI에서는 앱 빌드의 `check`가 REST Docs 테스트와 문서 생성을 함께 검사한다. 이 디렉터리의 가이드만 바꾸면 문서 변경으로 처리해 검사와 배포를 하지 않는다.
