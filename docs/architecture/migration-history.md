# 템플릿 구조 이전 기록

airbob을 [team-dodn/spring-boot-java-template](https://github.com/team-dodn/spring-boot-java-template)의 구조로 옮긴 과정의 기록이다.
이전은 PR 1~18로 끝났다(2026-11-24). 각 PR은 동작을 바꾸지 않는 구조 변경으로 끝내고 따로 검증할 수 있게 나눴다. 지금 구조와 규칙은 [코드 구조](code-structure.md)가 기준이고, 이 문서는 경과와 템플릿과의 차이에 대한 결정만 담는다.

## ArchUnit 동결 위반의 변화

동결 시점(PR 6)의 위반 수는 다음과 같다. 규칙과 동결 방식은 [코드 구조의 ArchUnit](code-structure.md#archunit으로-규칙-강제)에 있다.

| 규칙 | 위반 |
|---|---|
| 다른 도메인의 Repository 사용 | 35 (클래스 → Repository 쌍) |
| 도메인 순환 | 26개 간선(13쌍): accommodation↔image·reservation·review·search·wishlist, auth↔member, image↔review, payment↔accommodation·reservation·search, reservation↔review·search, review↔search, search↔wishlist |
| 엔티티·임베디드 타입의 DTO·service 의존 | 14 |

진행 현황(저장소 기준):

| 시점 | Repository 사용 | 순환 간선 | 엔티티 의존 |
|---|---|---|---|
| PR 6 (동결) | 35 | 26 | 14 |
| PR 7a (wishlist 경계) | 30 | 22 (wishlist 관련 4개 해소) | 14 |
| PR 10a (auth·member 경계) | 27 | 20 (auth ↔ member 해소) | 14 |
| PR 10b-1 (member Repository 사용 정리) | 22 | 20 | 14 |
| PR 10b-2 (member 이전) | 22 | 20 | 13 (`Member` → 가입 요청 DTO 해소) |
| PR 11 (image 이전) | 22 | 16 (image ↔ accommodation, image ↔ review 해소) | 13 |
| PR 12a (review 경계) | 18 | 10 (review ↔ accommodation, review ↔ reservation, review ↔ search 해소) | 13 |
| PR 12b (review 이전) | 18 | 10 | 13 |
| PR 13a (accommodation Repository 사용 정리) | 9 | 10 | 13 |
| PR 13b (accommodation 순환 정리) | 9 | 5 (accommodation ↔ reservation, accommodation ↔ search, payment → accommodation 해소) | 13 |
| PR 13c (accommodation 엔티티 입력) | 9 | 5 | 9 (`Accommodation`·`Address`·`OccupancyPolicy` → 요청 DTO·`GeocodeResult` 해소) |
| PR 13d (accommodation 쓰기 계층화) | 9 | 5 | 9 |
| PR 13e (accommodation 상세 캐시 값) | 9 | 5 | 9 |
| PR 13f (accommodation 조회 출력) | 9 | 5 | 9 |
| PR 13g (accommodation 이전) | 9 | 5 | 9 |
| PR 14a (coupon 입력과 사용 처리) | 9 | 5 | 7 (`Coupon` → 요청 DTO 해소) |
| PR 14b (coupon 계층화) | 9 | 5 | 7 |
| PR 14c (coupon 이전) | 9 | 5 | 7 |
| PR 15a (reservation 경계) | 0 (payment·search → reservation Repository 해소) | 2 (reservation ↔ search, payment → search 해소) | 7 |
| PR 15b (reservation 취소 경로와 견적 입력) | 0 | 2 | 6 (`ReservationQuote` → 요청 DTO 해소) |
| PR 15c-1 (reservation 재고 계층) | 0 | 2 | 6 |
| PR 15c-2 (reservation 조회) | 0 | 2 | 6 |
| PR 15c-3 (reservation 체크아웃) | 0 | 2 | 6 |
| PR 15c-4 (reservation 견적·홀드·정리) | 0 | 2 | 6 |
| PR 15d (reservation 이전) | 0 | 2 | 6 |
| PR 16a (payment 결제사 연동 타입) | 0 | 2 | 0 (`Payment`·`PaymentTransaction`·`PaymentOperation` → `service` 패키지 해소) |
| PR 16b (payment 워커·수동 처리 계층) | 0 | 2 | 0 |
| PR 16c-1 (payment 명령) | 0 | 2 | 0 |
| PR 16c-2 (payment 조회) | 0 | 2 | 0 |
| PR 16d (payment 이전) | 0 | 2 | 0 |
| PR 17a (settlement 이전) | 0 | 2 | 0 |
| PR 17b (recentlyviewed 이전) | 0 | 2 | 0 |
| PR 17c (search 이전) | 0 | 2 | 0 |
| PR 17d (common 이전) | 0 | 2 | 0 |
| PR 17e (config 이전) | 0 | 2 | 0 |
| PR 17f (messaging 인프라 이전) | 0 | 2 | 0 |
| PR 17g (운영 알림 이전) | 0 | 2 | 0 |
| PR 17h (geo 정리) | 0 | 2 | 0 |
| PR 17i (Google Geocoding client 모듈) | 0 | 2 | 0 |
| PR 17j (마무리) | 0 | 2 (동결로 남긴 reservation ↔ payment. [코드 구조](code-structure.md)의 "reservation의 경계" 참고) | 0 |
| PR 18 (S3 client 모듈) | 0 | 2 | 0 |

## PR 로드맵

| PR | 내용 | 확인할 것 | 상태 |
|---|---|---|---|
| 1 | 멀티모듈 골격: 소스를 `core/core-api`로 이동, version catalog 도입, 경로 계약 유지, 훅·규칙·문서 경로 갱신 | 전체 테스트, 루트 산출물 경로, CI scope·infra 테스트 | 완료 |
| 2 | `support/monitoring`, `support/logging`: 설정 yml 분리 | 프로필별 effective 프로퍼티가 전후로 같은지 | 완료 |
| 3 | `clients/client-slack` | `OperatorAlertDelivery*Exception`의 의미(retry/DLT) 보존 | 완료 |
| 4 | `clients/client-toss-payments`: 전송 계층만 분리하고 분류 로직은 core-api 어댑터에 남김 | payment runbook을 먼저 읽는다. `TossPaymentsAdapterTest`의 단언을 바꾸지 않는다 | 완료 |
| 5 | `common.exception`, `common.dto`, `cursor`를 `core.support.*`로, `GlobalExceptionHandler`를 `core.api.controller`로 이동 | OpenAPI 스냅샷이 그대로인지 | 완료 |
| 6 | ArchUnit 규칙: 새 패키지는 엄격, 레거시는 동결 | 동결 저장소 커밋 | 완료 |
| 7a | wishlist 경계: `MemberReader`·`AccommodationReader` 추가, accommodation·search가 소유한 포트를 wishlist가 구현해 순환 해소, 다른 도메인의 wishlist Repository 사용 제거 | 동결 위반이 줄었는지 | 완료 |
| 7b | wishlist 내부 계층화: `WishlistReader`/`WishlistWriter` 추출, Business 입출력에서 web DTO 제거, 목록 조회 projection을 도메인 레코드로 변경, 테스트 정리 | API 응답·OpenAPI 스냅샷 불변 | 완료 |
| 7c | wishlist를 `core.api.controller.v1.wishlist`·`core.domain.wishlist`로 이동하고 도메인 이전 레시피 확정 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 8 | commoncode 이전: 레시피 3단계를 한 PR로. `CommonCodeReader`(캐시·조회)·`CommonCodeWriter` 추출, 입출력 도메인 레코드, accommodation이 Reader로 코드 검증 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 9 | statistics 이전: `RevenueStatsReader`·`RevenueStatsWriter` 추출, 조회 결과를 도메인 레코드 `DailyRevenueTotal`로, 스케줄러를 진입점으로 분류하는 ArchUnit 규칙 추가 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 10a | auth·member 경계: 웹 보안을 `core.api.security`로 옮겨 순환 해소, auth의 member Repository 사용을 `MemberReader`로, 비밀번호 검증을 `Member`로, 필터의 세션 조회를 `SessionAuthenticationService`로, 관리자 확인을 `MemberService.isActiveAdmin`으로 | 동결 위반 감소, 스냅샷 불변 | 완료 |
| 10b-1 | member 경계: accommodation·coupon·reservation(2)·review의 `MemberRepository` 사용을 `MemberReader`(`readActive`, `readActiveForUpdate`, `readReference`)로. 옮길 때 동결 위반 메시지(클래스 전체 이름)가 바뀌어 새 위반이 되지 않도록 먼저 없앤다 | 동결 위반 감소, 쿼리 불변 | 완료 |
| 10b-2 | member 이전: 내부 계층화(Reader/Writer, 입출력 레코드, 엔티티의 요청 DTO 의존 제거)와 패키지 이동 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 10c | auth 이전: `SessionReader`·`SessionWriter`·`SessionIssuer`(Implement) 추출, 세션 저장소가 직접 구현하던 `SessionInvalidator`를 `SessionWriter`로, 쓰이지 않던 `NotEqualHostException` 삭제, 패키지 이동 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 11 | image 이전: 숙소·리뷰 이미지 엔티티를 Repository가 있는 소유 도메인으로 옮겨 순환 해소, 저장 기능(`Image`, S3 업로더, 저장소 정리 이벤트·리스너, 예외)은 `core.domain.image`로, `ImageResponse`는 `core.api.controller.v1.image.response`로 | 동결 위반 감소, 스냅샷 불변 | 완료 |
| 12a | review 경계: 리뷰 요약(엔티티·Repository·응답 DTO)을 accommodation으로 옮기고 `AccommodationReviewSummaryReader`·`AccommodationReviewSummaryWriter` 추가, review의 숙소·예약 Repository 사용을 `AccommodationReader`·`ReservationReader`로, reservation의 리뷰 확인을 포트 `ReservationReviewReader`(구현 `ReviewReader`)로 | 동결 위반 감소, 쿼리·스냅샷 불변 | 완료 |
| 12b | review 이전: `ReviewReader`·`ReviewWriter`·`ReviewImageReader`·`ReviewImageWriter` 추출, Business 입출력을 원시값과 도메인 레코드(`ReviewItem`, `ReviewPage`, `StoredImage`)로, 패키지 이동 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 13a | accommodation Repository 사용 정리: reservation(견적·체크아웃·재고 seed)·search·recentlyviewed의 accommodation Repository 사용을 `AccommodationReader`·`AccommodationAmenityReader`로, accommodation의 예약 조회를 `ReservationReader`로. 다른 도메인이 받는 projection(`InventorySeedTarget`, `RecentlyViewedAccommodationProjection`)은 repository 패키지 밖 도메인 루트로 | 동결 위반 감소, 쿼리·잠금 순서 불변 | 완료 |
| 13b | accommodation 순환 정리: accommodation이 소유한 포트(검색 갱신 요청, 재고 seed, 미래 예약 확인, 예약 가능일)를 search·reservation이 구현해 accommodation → reservation·search 간선 제거, 검색 문서 → 주소 응답 변환을 search로 | 동결 위반 감소, 트랜잭션 경계 불변 | 완료 |
| 13c | accommodation 엔티티 입력: 엔티티가 받던 요청 DTO를 도메인 입력 레코드(`AccommodationPatch`, `NewAddress`, `NewOccupancyPolicy`)로, `Address`는 `GeocodeResult` 대신 좌표를 받음 | 동결 위반 감소, 스냅샷 불변 | 완료 |
| 13d | accommodation 쓰기 계층화: `AccommodationWriter`·`AccommodationValidator`·`AccommodationLocationResolver`·`AccommodationImageReader`·`AccommodationImageWriter` 추출, 쓰기 Business 입출력을 `AccommodationUpdate`·숙소 ID·`StoredImage`로 | 호출 순서·트랜잭션 경계·스냅샷 불변 | 완료 |
| 13e | accommodation 상세 캐시 값: `AccommodationDetailSnapshot`을 도메인 루트로 옮기고 중첩 값을 도메인 레코드로. 바꾸기 전 캐시 JSON을 문자열로 고정한 테스트를 추가해 저장된 값과 호환 확인 | 캐시 JSON·스냅샷 불변 | 완료 |
| 13f | accommodation 조회 출력: 공개 상세·가용일·호스트 목록·호스트 상세의 Business 출력을 도메인 레코드로(repository 패키지 projection 포함) | 엄격 규칙 준비, 스냅샷 불변 | 완료 |
| 13g | accommodation 패키지 이동(cache 하위 패키지 포함) | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 14a | coupon 입력과 사용 처리: `Coupon`이 요청 DTO 대신 `NewCoupon`·`CouponPatch`를 받음, 관리 서비스 입력을 도메인 레코드로, 다른 도메인이 쓰는 `CouponUsageService`를 Implement `CouponUsageManager`로(트랜잭션 참여 방식 그대로) | 동결 위반 감소, 스냅샷 불변 | 완료 |
| 14b | coupon 계층화: 관리·재고 준비·조회의 Repository 사용을 `CouponReader`·`CouponWriter`로, 발급 시도 한 번의 데이터 작업을 `CouponIssuer`로(재시도와 시도별 트랜잭션은 Business에 그대로), 조회 출력을 도메인 레코드(`CouponCampaignPage`, `MemberCouponPage`)로 | `coupon.md`의 잠금·트랜잭션 계약 불변 | 완료 |
| 14c | coupon 패키지 이동 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 15a | reservation 경계: payment·search의 reservation Repository 사용을 `ReservationReader`(잠금 조회, 활성 예약 구간)·`ReservationHistoryWriter`로, reservation·payment의 search 발행기 사용을 accommodation 포트 `AccommodationSearchRefreshRequester`로 | 동결 위반 감소, 잠금 순서 불변 | 완료 |
| 15b | 예약 취소 API가 결제 취소 Business(`PaymentCancellationCommandService`)를 직접 호출(`ReservationService`의 위임 제거), `ReservationQuote`가 요청 DTO 대신 `NewReservationQuote`를 받음 | 동결 위반 감소, 스냅샷 불변 | 완료 |
| 15c-1 | reservation 재고 계층: 여러 Business와 payment가 쓰는 `ReservationInventoryService`를 Implement `ReservationInventoryManager`로, 숙소 재고 seed 포트 구현을 `ReservationInventorySeeder`로, 과거 FREE 행 정리를 `ReservationInventoryManager`로(메서드별 `@Transactional` 그대로) | `reservation.md`·`payment.md`의 락 순서와 트랜잭션 경계 불변식 | 완료 |
| 15c-2 | 예약 조회: 게스트·호스트 목록과 상세를 `ReservationQueryService`로 옮기고 `ReservationReader`로 읽음, 출력을 도메인 레코드(`GuestReservationPage`, `GuestReservationDetail`, `HostReservationPage`, 호스트 상세 projection)로 | 스냅샷·쿼리 수 불변 | 완료 |
| 15c-3 | 체크아웃: `ReservationService`와 `ReservationTransactionService`를 `ReservationCheckoutService`로 합침, Repository 사용을 `ReservationReader`·`ReservationWriter`·`ReservationHistoryWriter`·`ReservationQuoteReader`로, 입력 `ReservationCheckout`·출력 `ReservationReady` | `reservation.md`·`payment.md`의 락 순서와 트랜잭션 경계 불변식 | 완료 |
| 15c-4 | 견적·홀드·만료 정리·견적 정리: Repository 사용을 `ReservationReader`·`ReservationHistoryWriter`(배치 기록 포함)·`ReservationQuoteWriter`로, 견적 입력 `NewReservationQuote`, 출력 `ReservationQuoteDetail`·`ReservationHoldRelease`·`ReservationPaymentAttempt` | `reservation.md`·`payment.md`의 락 순서와 트랜잭션 경계 불변식 | 완료 |
| 15d | reservation 패키지 이동: 도메인 루트·`entity`·`exception`·`service`·`command`·`scheduler`는 `core.domain.reservation`으로 합치고, `inventory`·`policy`·`idempotency`·`port`·`repository`·`config`는 하위 패키지로 둠 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 16a | payment 결제사 연동 타입: 결제사 포트·명령·결과·실패 분류(`service.gateway`)를 `gateway` 패키지로, `PaymentExecutionMode`를 도메인 루트로 옮겨 엔티티의 `service` 패키지 의존을 없앰 | 동결 위반 감소, 스냅샷 불변 | 완료 |
| 16b | payment 워커·수동 처리 계층: Business가 부르던 트랜잭션 단계를 Implement로(`PaymentOperationLeaseService` → `PaymentOperationLeaseManager`, `PaymentOperationFinalizer`는 `@Component`로, `PaymentOperationManualReviewTransactionService` → `PaymentOperationManualReviewProcessor`). 메서드별 `@Transactional`, 실행 펜스, 임대는 그대로 | `payment.md`의 실행 펜스와 수동 처리 불변식 | 완료 |
| 16c-1 | payment 명령: 결제 승인·취소 요청, DLT 처리, 복구가 `PaymentReader`·`PaymentOperationReader`·`PaymentOperationWriter`를 씀. 입력 `PaymentConfirmation`·`PaymentCancellation`, 출력 `PaymentOperationReceipt`(상태 URL은 응답 DTO가 만듦) | `payment.md`의 실행 펜스와 수동 처리 불변식 | 완료 |
| 16c-2 | payment 조회: operation 상세, 결제 정보, 수동 검토 대기열이 `PaymentOperationReader`·`PaymentReader`·`PaymentTransactionReader`·`PaymentOperationManualReviewReader`를 씀. 출력 `PaymentOperationDetail`(회원의 다음 행동과 재조회 간격을 serverTime 기준으로 계산)·`PaymentDetail`·`PaymentOperationManualReviewQueue`. Business가 받는 projection 두 개를 `repository/projection`에서 도메인 루트로 | `payment.md`의 실행 펜스와 수동 처리 불변식 | 완료 |
| 16d | payment 패키지 이동: 도메인 루트·`entity`·`exception`·`service`·`scheduler`는 `core.domain.payment`로 합치고, `gateway`·`infrastructure`·`messaging`·`monitoring`·`repository`·`config`는 하위 패키지로 둠. `PaymentOperationExecutor` → `PaymentOperationExecutionService`(이름 규칙) | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 17a | settlement 이전: `SettlementReader`·`SettlementHistoryWriter`·`SettlementGenerator`(월 집계·적재. 월 단위 분산 락과 트랜잭션은 Business에 그대로) 추출, 출력을 도메인 레코드(`SettlementSummary`, `HostSettlementDetail`, `HostSettlementTotals`)로, Implement만 읽는 원장 집계 projection은 `repository/projection`으로, 패키지 이동 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 17b | recentlyviewed 이전: Redis ZSET 기록 읽기·쓰기를 `RecentlyViewedReader`·`RecentlyViewedWriter`로, 출력을 도메인 레코드 `RecentlyViewedAccommodation` 목록으로, 응답 DTO를 `AccommodationResponse`에서 `RecentlyViewedResponse`로 옮김(스키마 이름 유지. accommodation 응답이 recentlyviewed 레코드를 알면 순환이 생기므로), 패키지 이동 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 17c | search 이전: 검색 조건을 도메인 레코드 `AccommodationSearchCondition`으로(요청 DTO의 `toCondition`), Elasticsearch 질의 생성·실행을 `AccommodationDocumentReader`로, 색인 저장·삭제를 `AccommodationDocumentWriter`로, 출력을 `AccommodationSearchPage`로(페이지 계산 포함), 패키지 이동. AWS 성능 실험실 검색 프로브는 이동 전후 jar 모두에서 리더를 찾음 | `search.md`의 색인 불변식, 스냅샷 불변 | 완료 |
| 17d | common 이전: `context`·`persistence`(BaseEntity, 이력 기반)·`monitoring`·`validation`을 `core.support.*`로 | 엄격 규칙 통과, 스냅샷 불변 | 완료 |
| 17e | config 이전: 앱 설정을 `core.api.config`로(템플릿 위치), 숙소 상세 캐시 전용 Redis 설정은 `core.domain.accommodation.cache.config`로, `config.apidocs`는 `core.api.config.apidocs`로 | 스냅샷 불변 | 완료 |
| 17f | messaging 기술 인프라(`event`, `outbox`, `infrastructure.kafka`)를 `core.support.messaging`으로 | `messaging.md`의 outbox·토픽 불변식 | 완료 |
| 17g | 운영 알림(`messaging.alert`)을 도메인 `core.domain.operatoralert`로 | `messaging.md`의 알림 불변식 | 완료 |
| 17h | geo 포트·어댑터를 소비 도메인 `core.domain.accommodation.location`으로(`GeocodingGateway`, `GoogleGeocodingAdapter`), 도메인 결과에서 Google 타입 viewport 제거 | 위치 확인 동작 불변 | 완료 |
| 17i | Google Geocoding HTTP 전송을 `clients/client-google-geocoding`으로(client-toss-payments 방식). URL 조립·호출·응답 DTO는 모듈로, 키·활성화·`OK` 판정·실패 매핑은 `GoogleGeocodingAdapter`에 | CI scope, 모듈 테스트 | 완료 |
| 17j | 마무리: ArchUnit의 레거시 패키지 참조와 엄격 규칙의 `allowEmptyShould` 정리, 현재 상태·목표 구조·CLAUDE.md 갱신 | 동결 저장소 | 완료 |
| 18 | S3 전송을 `clients/client-aws-s3`로 분리(17i와 같은 방식). 업로드·삭제는 모듈의 `S3StorageClient`로, 쓰기 허용·키 이름·CloudFront URL 변환은 `S3ImageUploader`에 | 이미지 업로드·삭제 동작 불변 | 완료 |
| 이후 | Spring REST Docs 전환과 `tests/api-docs` 모듈. springdoc 스냅샷 태스크, `ApiDocumentationTest`, `api-docs.md`, CI scope를 대체한다 | 문서는 JAR의 `static/docs`로 옮겨 `/docs/index.html`로 제공한다. 스냅샷이 잡던 요청 입력 목록은 `ApiDocumentationCoverageTest`가 핸들러 매개변수와 스니펫을 비교해 잡는다 | 완료 |
| 선택 | `core-enum`과 `storage/db-core`로 엔티티 분리. 분리 전에 목표를 먼저 정한다 | 마이그레이션의 JAR 경로 계약 | 하지 않음(2026-12-09 사용자 결정). 엔티티는 상태 전이 로직을 가진 도메인 모델로 core-api에 남는다. 검토한 방식과 이유는 아래 "엔티티 분리 결정" |
| 이후 | 예외를 템플릿의 `CoreException`·`ErrorType`으로 통합. `ErrorType`과 코드 이름 enum `ErrorCode`(E1), `ErrorType`의 `LogLevel`(로그 정책)과 `CoreException`·`ApiControllerAdvice`(E2), `BaseException`을 상속한 도메인 예외 클래스 85개를 합치고 `BaseException`과 쓰이지 않던 Toss 예외·처리기를 삭제(E2에서 support 예외 6개, E3~E7에서 도메인별로) | 응답 JSON·오류 코드·HTTP 상태·메시지 불변(REST Docs 결과물을 main과 비교). 로그는 E2부터 상태별 `LogLevel` | 완료(#259~#265. E3에서 member·auth·commoncode·wishlist·review·settlement·search 24개, E4에서 accommodation·image 15개, E5에서 coupon 13개, E6에서 reservation 22개, E7에서 payment 5개를 옮김) |
| 이후 | 응답 형식을 템플릿의 `ApiResponse`(`result`, `ErrorMessage{code, message, data}`)로(E8). null인 `data`·`error`도 키로 남기고, 필드 오류는 입력 검증·숙소 게시 검증 모두 `error.data`의 `[{field, reason}]` 목록. `error.status`와 거절 값 되돌려 주기는 삭제 | 프론트엔드 계약 변경이라 프론트엔드가 두 형식을 먼저 받게 배포한 뒤 바꾸고, 옛 형식 처리는 그 뒤에 지운다. REST Docs 결과물은 응답 봉투 필드와 응답 예시만 바뀐다 | 완료(#266) |
| 차이 | Spring Boot·Java·Gradle 버전. 템플릿은 Boot 4.1.0, Java 25, Gradle 9.5.1이고 airbob은 Boot 4.1.3, Java 25, Gradle 9.9.3이다 | Jackson 3(`tools.jackson`) 전환, Spring Cloud AWS·QueryDSL·Redisson·Spotless·ArchUnit 같은 의존성의 호환 | 완료(2026-12-06 결정, Boot 4 트랙 B1~B7). 템플릿대로 따로 트랙으로 했다. Boot는 4.1.3으로 올렸다(#277, 4.1 줄의 최신 패치). Gradle은 9.9.3(B4), Java는 Temurin 25.0.5.1(B5)로 올렸다. 테스트 JVM에는 Mockito를 `-javaagent`로 붙이고, TimeShape의 `zstd-jni`가 부르는 네이티브 라이브러리 적재(JEP 472)는 실행 jar 매니페스트의 `Enable-Native-Access: ALL-UNNAMED`로 허용한다. Jackson은 3(`tools.jackson` 3.1.8)으로 옮기고 `spring-boot-jackson2`를 뺐다(B6). 응답 JSON 계약을 지키려고 자동 설정 매퍼는 `spring.jackson.use-jackson2-defaults`, 직접 만드는 매퍼는 `JsonMapper.builderWithJackson2Defaults()`에서 시작한다. 런타임에는 ES 클라이언트(`elasticsearch-java`)가 쓰는 Jackson 2 `databind`와, ES 클라이언트·TimeShape가 쓰는 Jackson 2 `core`가 전이 의존성으로 남는다. Boot 3.5의 OSS 지원이 2026-06-30에 끝났다. 대상이 0개인 태그 태스크(`developTest`, client·api-docs 모듈의 `contextTest`)는 Gradle 9.9.3에서도 실패하지 않아(JUnit 태그 조건을 필터로 봐서 `failOnNoDiscoveredTests`에 걸리지 않음) 설정을 더하지 않았다(#273 Claude 리뷰의 확인 항목, 2026-12-08 실측). Gradle 9가 기본으로 만드는 재현 가능 아카이브도 그대로 따른다. jar 항목 시각은 1980-02-01로 고정되지만, Spring은 jar 안 정적 파일(`/docs/index.html`)의 `Last-Modified`에 바깥 jar 파일의 시각을 써서 응답은 바뀌지 않는다(2026-12-08 실측, #254 재리뷰의 확인과 같음). Gradle 10에서 지워질 `StartParameter.isConfigurationCacheRequested` 경고는 Asciidoctor 플러그인 4.0.5(Plugin Portal 최신)의 `grolifant80`이 내며, Gradle 10으로 올리기 전에 다시 본다 |
| 차이 | 테스트 분류. 템플릿은 `unitTest`·`contextTest`·`restDocsTest`·`developTest` 태스크와 `context`·`develop` 태그, 추상 `ContextTest`(`@SpringBootTest`, `@TestConstructor(autowireMode = ALL)`), 모듈마다 `*ContextTest`와 테스트용 앱을 두고 CI는 `test`(develop·restdocs 제외)를 돌린다. airbob은 `test`·`restDocsTest`·`restDocsCoverageTest`뿐이고 `@SpringBootTest` 테스트가 공통 기반 없이 따로 있다 | Stop 훅과 CI 검사 선택(`scripts/ci/scope.py`)이 쓰는 태스크 이름, Testcontainers 컨텍스트 공유 | 완료(#273). 루트 `build.gradle`에 `unitTest`·`contextTest`·`developTest`를 두고 `test`는 `develop`도 뺀다(새 태스크는 `check`에 연결하지 않아 build·CI·Stop 훅은 그대로). `@SpringBootTest` 테스트 25개는 추상 `ContextTest`(`@Tag("context")`, `@SpringBootTest`, `@TestConstructor(autowireMode = ALL)`)를 상속하고 자기 설정을 유지한다. `@Tag("context")`는 스프링 테스트 컨텍스트를 띄우는 슬라이스 53개(`@DataJpaTest` 33, `@SpringJUnitConfig` 11, `@JsonTest` 8, `@JdbcTest` 1)와, 코드에서 직접 컨텍스트를 띄우거나(`ApplicationContextRunner` 등) 스프링 없이 Testcontainers만 쓰는 테스트 37개에 붙였다. 결정 때는 `@DataJpaTest`만 셌지만, `unitTest`가 스프링도 Docker도 없이 빨리 도는 테스트로 남도록 넓혔다(사용자 결정). 템플릿의 `context`보다 넓은 뜻이다. REST Docs 기반 `ControllerDocsTest`는 `restdocs` 태그로 따로 돈다. ArchUnit `TestClassificationRulesTest`가 태그와 상속을 강제한다. `develop` 테스트는 아직 없어 템플릿의 `DevelopTest` 기반은 두지 않았다 |
| 차이 | 로깅 모듈. 템플릿의 `support/logging`은 프로필별 logback 설정(traceId·spanId를 넣은 패턴), OpenTelemetry 스타터, 배포 프로필(dev·staging·live)의 Sentry appender(WARN 이상)를 가진다. airbob은 프로필별 로그 레벨 yml만 있다 | Sentry는 외부 서비스라 DSN·비용을 정해야 한다. 운영 로그 형식을 읽는 곳 | 완료(#287, Boot 4 트랙 B7). `support/logging`에 템플릿처럼 프로필별 logback 파일(`logback-dev`·`oci`·`test`, `logging.config`가 활성 프로필 이름으로 고름. `aws`는 보관 도구 은퇴 때 프로필과 함께 제거)과 `spring-boot-starter-opentelemetry`를 둔다. 패턴은 템플릿의 열(시각·수준·traceId,spanId·로거·메시지)에 날짜·UTC와 스레드 열을 더했다. 운영 로그는 수집기 없이 `docker logs`로 사람이 읽고 여러 시간에 걸친 장애도 보며, traceId가 없는 Kafka 리스너 로그는 스레드 이름으로 본 처리·재시도·DLT를 가르기 때문이다. 수집기가 없어 트레이스는 내보내지 않고(로그 상관관계만), OTLP 메트릭 내보내기는 템플릿처럼 끈다. 프로필을 여러 개 함께 켜면 파일을 찾지 못해 기동이 실패한다(그렇게 쓰던 보관 도구는 2026-12-09에 은퇴). 수집기가 없어 샘플링 확률은 0으로 두고(span을 기록하지 않아도 로그의 traceId·spanId는 채워짐), 수집기를 붙일 때 올린다. Sentry는 아래 행 |
| 차이 | 운영 오류 알림 Sentry. 템플릿은 배포 프로필(dev·staging·live) logback에 Sentry appender(WARN 이상)와 DSN 자리표시자를 둔다(local·local-dev에는 없음) | 외부 서비스라 계정·DSN·비용을 정해야 하고, 오류 내용이 외부로 나간다 | 미정. 2026-12-09 B7에서 넣지 않기로 하고 미정으로 남김(사용자 결정) |
| 차이 | OSIV. 템플릿은 `db-core.yml`에서 `spring.jpa.open-in-view: false`다. airbob은 설정하지 않아 Spring Boot 기본값(true)으로 운영했고, 일부 테스트만 따로 껐다 | 컨트롤러·응답 변환의 지연 로딩, OSIV를 전제로 한 테스트(`CouponConcurrencyTest.issuanceRechecksPolicyEvenWhenOpenInViewHasAlreadyCachedCoupon`) | 완료(#268). `application.yaml`에서 끄고, 따로 끄던 테스트 4개의 같은 설정을 지웠다. 엔티티는 Business 밖으로 나가지 않고, 응답 변환에서 지연 연관관계를 따라가는 곳도 없다. 컨트롤러가 부르는 서비스와 관리자 인터셉터는 대부분 트랜잭션 안에서 읽거나 프로젝션·캐시·Redis만 읽는다. 트랜잭션 밖에서 엔티티를 다루는 로그인과 공통 코드 캐시 적재도 조회한 엔티티의 기본 필드만 쓴다. 한 요청에서 트랜잭션을 여러 번 여는 흐름(로그인, 쿠폰 발급, 결제 수동 처리, 정산 생성)도 다음 트랜잭션에 엔티티 대신 ID를 넘겨 그 안에서 다시 읽으므로, 앞에서 읽은 엔티티를 뒤 트랜잭션에서 바꾸다 변경이 버려지는 곳이 없다. OSIV가 켜져 있던 동안은 로그인의 비밀번호 재확인(`SessionIssuer`)이 첫 조회의 엔티티를 재사용해 바뀐 해시를 보지 못했고, 끄면서 의도대로 동작한다(비밀번호를 바꾸는 기능이 없어 영향은 없었다). `CouponConcurrencyTest`의 해당 테스트는 바깥 영속성 컨텍스트를 직접 묶어 OSIV 상황을 만들므로 그대로 둔다 |
| 차이 | 스키마 검증. 템플릿은 `ddl-auto: validate`로 시작할 때 엔티티 매핑과 스키마를 대조한다. airbob은 `none`이었고 스키마는 Flyway만 바꾼다 | 엔티티 매핑과 실제 스키마(컬럼 타입·길이·nullable)가 모두 맞는지, 테스트 프로필 | 완료(#270). `application.yaml`에서 `validate`로 켰다. Hibernate 검증기가 첫 불일치에서 멈추지 않게 덮어쓴 조사 테스트로 Flyway 스키마와 엔티티 테이블 29개, 컬럼 421개를 대조했고, 불일치는 `reservation_quote.currency`(스키마 `CHAR(3)`, 엔티티 `varchar(3)`) 하나였다. 결정대로 매핑을 스키마에 맞췄다(`@JdbcTypeCode(SqlTypes.CHAR)`). 이 검증은 테이블·컬럼이 있는지와 타입만 보고 길이와 nullable은 보지 않는다(Hibernate 6.6은 타입 이름의 괄호 인자를 떼고 비교한다). 그래서 길이와 nullable은 대조하지 않았다. 스키마는 계속 Flyway만 바꾼다. 매핑한 테이블·컬럼이 실제 스키마에 없거나 타입이 맞지 않으면 JPA 컨텍스트가 시작하지 않는다 |
| 차이 | 컨트롤러 반환 타입. 템플릿은 `ApiResponse<T>`를 그대로 돌려준다. airbob은 핸들러 모두 `ResponseEntity<ApiResponse<T>>`로 201·202 상태와 응답 헤더를 정했다 | 201·202는 `@ResponseStatus`로, `Location`은 응답 객체가 필요하다. REST Docs 결과물 불변 | 완료(#271). 핸들러 75개(결정 때 센 78개에는 `ApiControllerAdvice`의 예외 처리기 3개가 섞여 있었다)가 `ApiResponse<T>`를 바로 돌려준다. 201(11개)·202(4개)는 `@ResponseStatus`로 정했다. 응답 헤더는 `HttpServletResponse`로 정한다. 예약 취소의 조건부 `Location` 말고도 `Cache-Control: no-store`를 다는 핸들러 3개(결제 작업 조회, 홀드 해제, 결제 시도 시작)가 같은 방식이고, 로그인 쿠키는 원래 이 방식이었다. 예외 처리기(`ApiControllerAdvice`)는 오류마다 상태가 달라 템플릿처럼 `ResponseEntity`를 그대로 쓴다 |
| 차이 | 설정 프로퍼티 등록. 템플릿은 실행 클래스에 `@ConfigurationPropertiesScan`을 두고 모든 모듈에 `spring-boot-configuration-processor`를 붙인다. airbob은 설정 클래스마다 `@EnableConfigurationProperties`를 썼고 처리기가 없었다 | 설정 클래스의 빈 등록 경로 | 완료(#269). 실행 클래스(`AirbobApplication`)에 `@ConfigurationPropertiesScan`을 두고, 모든 Java 모듈에 처리기를 붙이고, 설정 클래스 5곳의 `@EnableConfigurationProperties`를 지웠다. 슬라이스 테스트와 `ApplicationContextRunner`는 이 스캔을 거치지 않으므로, 설정 클래스를 직접 띄우는 테스트 3개(`AccommodationDetailCacheQueryCountTest`, `AccommodationDetailRedisConfigurationTest`, `OutboxCleanupConfigurationTest`)는 테스트 쪽에서 등록한다. outbox 정리 프로퍼티는 정리를 켰을 때만 등록되다가 이제 항상 등록·검증된다(어느 프로필도 값을 두지 않아 기본값이라 지금 달라지는 것은 없다) |
| 차이 | 의존성 버전 관리. 템플릿은 `gradle.properties`에 둔다 | - | 하지 않음. 버전은 `gradle/libs.versions.toml`로 관리한다. `gradle.properties`는 git에 올리지 않는 로컬 JDK 설정 파일이다 |
| 차이 | HTTP 클라이언트와 client 모듈 모양. 템플릿의 `client-example`은 OpenFeign을 쓰고, 모듈이 Spring 빈(`@Component` 클라이언트, `@EnableFeignClients`)과 자기 설정 yml, `ContextTest`를 가지며 응답을 클라이언트 모델로 바꿔 돌려준다 | - | 하지 않음. 기존 RestClient를 유지하고, client 모듈은 HTTP 전송만 맡는다. 설정·빈 연결과 결과를 도메인 결과로 바꾸는 판단은 core-api 어댑터에 둔다(PR 3·4·17i·18). Spring Cloud OpenFeign은 기능 완성·유지보수 상태이고 Spring은 HTTP Interface(`@HttpExchange`)를 권한다 |
| 차이 | 포매터. 템플릿은 spring-javaformat(`lint.gradle`, 스페이스 들여쓰기)이다 | - | 하지 않음. [코딩 컨벤션](../development/coding-convention.md)대로 네이버 Java 컨벤션을 Spotless로 강제한다 |
| 차이 | Lombok. 템플릿은 Lombok 없이 생성자·getter를 직접 쓰고 로거를 `LoggerFactory`로 만든다 | - | 하지 않음. 코딩 컨벤션이 생성자 주입은 `@RequiredArgsConstructor`, 로그는 `@Slf4j`로 정한다 |
| 차이 | DTO 이름. 템플릿은 `*RequestDto`, `*ResponseDto`다 | - | 완료(#272). 컨트롤러 `request`·`response` 패키지의 최상위 클래스 39개를 `*RequestDto`·`*ResponseDto`로 바꾸고(중첩 타입 이름은 그대로), 그 이름을 딴 테스트 클래스 11개도 맞췄다. 코딩 컨벤션의 `Dto` 금지는 컨트롤러 요청·응답 패키지 밖으로 좁혔다(ArchUnit `NamingRulesTest`). support의 `ApiResponse`는 템플릿처럼 그대로이고, 그 밖의 `response` 패키지는 계속 `*Response`다. JSON과 REST Docs 출력은 클래스 이름과 무관하다 |
| 차이 | REST Docs 테스트 기반. 템플릿의 `RestDocsTest`는 `standaloneSetup`으로 컨트롤러 하나만 띄운다(`mockController`) | - | 하지 않음. airbob의 `ControllerDocsTest`는 세션 필터·관리자 인터셉터·인자 리졸버·예외 처리를 함께 띄운 웹 계층 컨텍스트(`ControllerTestApplication`)에서 실제 MVC 요청으로 문서를 쓴다. 모든 API의 공통 오류 표(로그인, 관리자, 본문, 커서)를 이 경로로 확인한다 |
| 차이 | 헬스 확인. 템플릿은 `HealthController`(`GET /health`)를 둔다 | - | 하지 않음. 배포 스크립트와 컨테이너 헬스체크가 actuator `/actuator/health`를 쓰고, readiness 그룹에 재고 준비 같은 애플리케이션 지표가 들어 있다 |
| 차이 | 비동기 설정. 템플릿은 `AsyncConfig`(`@EnableAsync`, 스레드 풀)와 `AsyncExceptionHandler`(`LogLevel`로 로그)를 둔다 | - | 하지 않음. `@Async`를 쓰는 곳이 없다. 생기면 함께 둔다 |
| 차이 | 실행 프로필과 앱 설정. 템플릿은 local(H2, 네트워크 없이 개발)·local-dev·dev·staging·live 프로필, `spring.web.resources.add-mappings: false`, Tomcat 스레드 값을 둔다. airbob은 dev(로컬 Compose)·oci(운영) 프로필이다 | - | 하지 않음. 배포 환경이 다르고, `FOR UPDATE NOWAIT` 같은 MySQL 전용 쿼리를 써서 H2 프로필이 맞지 않으며, API 문서(`/docs/index.html`)를 정적 리소스로 제공해 리소스 매핑이 필요하다 |
| 차이 | 데이터소스와 JDBC 드라이버 튜닝. 템플릿은 `storage.datasource.core`로 직접 만든 `HikariConfig` 빈에 풀 값(`connection-timeout` 1.1초, `validation-timeout` 1초, `keepalive-time` 30초, `max-lifetime` 10분, 풀 크기 5·live 25)과 MySQL 드라이버 속성 11개(`socketTimeout` 3초, `cachePrepStmts`·`useServerPrepStmts` 같은 문장 캐시, `rewriteBatchedStatements` 등)를 준다. airbob은 Boot 자동 설정(`spring.datasource`)에 풀 크기(기본 10, 환경 변수로 조정), UTC 시간대, `rewriteBatchedStatements`만 둔다 | - | 하지 않음(2026-12-10 결정). 템플릿의 Tomcat 스레드 값(위 실행 프로필 행)처럼 다른 부하를 가정한 값이다. `socketTimeout` 3초는 DB 응답을 3초 동안 받지 못하면 쿼리를 실패시킨다. 그래서 실행이 3초를 넘는 갱신·집계 쿼리는 airbob이 잡은 트랜잭션 한도(만료·견적 정리 10초)에 닿기 전에 실패한다. 결제 실행 펜스는 `GET_LOCK`을 최대 15초 기다리므로 연결마다 네트워크 타임아웃을 다시 정한다. `connection-timeout` 1.1초는 풀에 남은 연결이 없을 때 1.1초까지만 기다리고(Hikari 기본 30초) 실패시킨다. 값을 바꾸려면 운영 쿼리 시간을 재고 따로 정한다 |
| 차이 | JPA 배치 페치 크기. 템플릿은 `db-core.yml`의 기본 설정에 `hibernate.default_batch_fetch_size: 100`을 두어 모든 프로필에 적용한다. airbob은 `application-dev.yaml`·`application-oci.yaml`에만 두어 `test` 프로필은 이 값 없이 돈다 | 쿼리 수를 세는 테스트, 값을 직접 0으로 두는 `RecentlyViewedQueryIntegrationTest` | 완료(#291, 2026-12-10 결정). 기본 `application.yaml`로 옮기고 dev·oci의 같은 값을 지웠다. `test` 프로필에서 Hibernate가 쓰는 값이 -1(배치 페치 없음)에서 100으로 바뀌어 운영과 같아졌다(임시 테스트로 전후 확인). `RecentlyViewedQueryIntegrationTest`는 조회 계약이 배치 페치에 기대지 않는지 보려고 0을 직접 주므로 그대로 둔다 |
| 차이 | 로거 수준. 템플릿은 배포 프로필(dev·staging·live) logback에서 `org.springframework`를 WARN, 앱 패키지를 INFO로 둔다(local·local-dev는 INFO·DEBUG). airbob은 root INFO이고 `org.springframework`를 따로 정하지 않는다 | - | 하지 않음(2026-12-10 결정). 수준은 logback 파일이 아니라 `logging.yml`의 프로필별 `logging.level`로 정하고(B7), Tomcat 기동이나 Kafka 리스너의 파티션 할당 같은 Spring의 INFO 줄을 운영 로그에 남긴다 |
| 차이 | actuator 노출. 템플릿의 `monitoring.yml`은 `prometheus`만 노출한다. airbob은 oci에서 `health, info, prometheus, metrics`, dev에서 `health, prometheus`를 노출한다 | - | 하지 않음(2026-12-10 결정, 기록만). `health`는 배포 헬스 확인이 쓰고(위 헬스 확인 행), Prometheus는 `/actuator/prometheus`만 긁는다. `info`·`metrics`를 읽는 곳은 저장소에 없지만, nginx가 외부의 `/actuator` 요청을 404로 막아 그대로 둔다 |

"차이" 행은 2026-12-06에 템플릿 저장소의 파일을 모두 읽어 airbob과 대조한 결과다. 같은 날 항목마다 템플릿대로 할지 정했다. 2026-12-10에 같은 템플릿 커밋(`a3e40d5`)을 다시 대조해 마지막 4행(데이터소스·드라이버 튜닝, 배치 페치 크기, 로거 수준, actuator 노출)을 더하고 같은 날 정했다. "예정"은 템플릿대로 하기로 정한 차이, "완료"는 템플릿대로 바꿔 더는 차이가 아닌 항목(바꾼 PR 번호를 함께 적음), "하지 않음"은 이유가 있어 남기는 차이, "미정"은 아직 정하지 않은 차이(Sentry)다.

권장 순서는 S3 모듈 분리(PR 18) → REST Docs 전환(이후) → 필요가 생기면 엔티티 분리였다. 앞의 둘은 끝났고, 엔티티 분리는 검토한 끝에 하지 않기로 했다(아래).

### 엔티티 분리 결정

2026-12-09에 템플릿의 엔티티 분리를 하지 않기로 정했다(사용자 결정).

- 엔티티는 모두 core-api에 남는다. 도메인 엔티티는 상태 전이 로직을 가진 도메인 모델로 `core.domain.<도메인>`에, outbox 엔티티는 `core.support.messaging`에 있다.
- `core/core-enum`·`storage/db-core` 모듈은 만들지 않는다.
- 템플릿의 `storage/db-core`가 갖는 `BaseEntity`와 데이터소스·JPA 설정(`storage.datasource.core`, `db-core.yml`)도 core-api에 남는다.

검토 당시(main `81900cca`) 엔티티는 29개(도메인 28개, outbox 1개)였고, 도메인 엔티티 사이 연관관계 19개 중 10개가 도메인 경계를 넘었다.
템플릿 예제에는 엔티티(getter만)와 도메인 레코드만 있고 둘을 잇는 코드가 없다. 그래서 템플릿을 따르기만 해서는 엔티티와 도메인 모델을 어떻게 변환할지 정해지지 않는다.

| 방식 | 하는 일 | 판단 |
|---|---|---|
| 옮기기만 | 엔티티·Repository·`BaseEntity`·JPA 설정을 `storage/db-core`로, enum을 `core-enum`으로 옮긴다. 모든 엔티티가 한 모듈에 있으므로 연관관계는 그대로 둔다 | 상태 전이 로직까지 저장 모듈로 옮겨져 템플릿의 의도(storage는 영속성만)와 맞지 않는다. 마이그레이션까지 옮기면 운영 Flyway가 마운트하는 경로 계약도 바뀌는데, 얻는 것은 ArchUnit이 이미 막는 엔티티의 DTO·service 의존을 컴파일로 막는 정도다 |
| 저장 모델과 도메인 모델 분리 | 엔티티는 저장 모델로만 두고, 상태 전이는 core-api의 도메인 모델로 옮겨 서로 변환한다. 순수 도메인 객체는 지연 로딩으로 다른 애그리거트를 따라갈 수 없으므로 ID를 들고, 필요하면 그 도메인의 Reader로 읽는다 | 풀려던 문제가 거의 남지 않았는데(아래) 위험은 잠금 경로에 몰린다. 도메인 모델은 변경 감지와 1차 캐시 밖에 있어, 잠가 읽은 엔티티를 변환하고 바꾼 값을 그 엔티티에 되돌려 반영하는 과정을 한 곳이라도 빠뜨리면 변경이 사라진다. `FOR UPDATE NOWAIT`·`FOR SHARE` 같은 MySQL 전용 쿼리를 쓰고 MySQL이 재고의 기준이라, JPA에서 독립해 얻는 것도 없다 |
| 도메인별 모듈 | payment 모듈처럼 도메인마다 모듈을 둔다. 다른 모듈의 엔티티와 연관관계를 맺으면 그 모듈에 컴파일 의존이 생기므로 ID로 끊는다 | 개발자 한 명, 배포 단위 하나다. 결제와 예약이 한 트랜잭션의 잠금 순서로 묶여 있어 모듈로 나눠도 포트로 다시 이어야 한다 |

- **풀려던 문제**: 이 분리가 풀려던 경계 문제는 도메인 이전(PR 7a~18)으로 거의 풀렸다. 동결 위반 중 다른 도메인의 Repository 사용과 엔티티의 DTO·service 의존은 0이고, 남은 것은 reservation ↔ payment 순환 간선 2개뿐이다(위 "ArchUnit 동결 위반의 변화").
- **남은 순환**: payment → reservation 쪽은 엔티티 연관관계(`Payment.reservation`, `PaymentOperation.reservation`)이고, reservation → payment 쪽은 예약 상세가 결제 테이블을 left join하는 조회에서 생긴다([코드 구조](code-structure.md)의 "reservation의 경계"). 엔티티 참조를 ID로 바꿔도 결제가 예약을 잠그고 상태를 바꾸는 의존(`ReservationReader`)과 예약 상세의 결제 조회가 남는다. 그래서 어느 방식을 택해도 따로 고쳐야 하고, 지금처럼 동결로 둔다(2026-12-09 사용자 결정).
- **다시 볼 조건**: 결제를 별도 서비스로 떼어 내거나 여러 사람이 도메인을 나눠 맡게 되면, 도메인별 모듈을 payment부터 다시 검토한다.

### 도메인 이전 레시피 (wishlist 파일럿에서 확정, PR 7a~7c)

옮기는 순간부터 엄격 규칙이 적용된다. 그래서 경계와 내부 계층을 먼저 정리하고, 패키지 이동은 마지막에 한다.
작은 도메인은 세 단계를 한 PR로 합쳐도 된다. 큰 도메인은 wishlist처럼 나눈다.

**1단계: 경계 정리** (wishlist는 PR 7a)

1. 다른 도메인이 이 도메인의 Repository를 쓰던 곳을 이 도메인의 Reader로 바꾼다.
2. 이 도메인이 다른 도메인의 Repository를 쓰던 곳은 그 도메인의 Reader(`MemberReader.readActive` 등)로 바꾼다.
3. 순환이 생기면 필요한 쪽이 소유한 포트를 이 도메인의 Reader가 구현한다.
   다만 순환의 원인이 이 도메인에 있는, 다른 도메인에 속한 자식 엔티티라면 포트 대신 그 엔티티를 Repository가 있는 소유 도메인으로 옮긴다
   (예: PR 11의 `AccommodationImage`, `ReviewImage`). 클래스 이름이 같으면 테이블 이름과 JPQL은 바뀌지 않는다.
4. 동결 저장소에서 줄어든 위반을 함께 커밋한다.
5. 저장소에서 이 도메인의 클래스 이름이 들어간 위반을 찾는다(`grep <도메인> archunit_store/*`).
   위반 메시지에는 클래스 전체 이름이 들어가므로, 남은 채로 옮기면 기존 위반은 "해결"되고 같은 내용이 새 위반으로 잡혀 실패한다.
   다른 도메인이 이 도메인의 Repository를 쓰는 위반은 이동 전에 Reader로 바꾼다(예: PR 10b-1).
6. 동결 규칙은 `repository` 패키지에 있는 타입(Repository의 중첩 인터페이스, `repository/projection`)을 받아 쓰는 것도 Repository 사용으로 본다.
   다른 도메인에 돌려주는 projection은 도메인 루트 패키지로 옮기고 Reader가 돌려준다(예: PR 13a의 `InventorySeedTarget`).

**2단계: 내부 계층화** (wishlist는 PR 7b)

1. Service의 세부 구현을 Reader/Writer/Validator로 추출한다. Service에는 흐름만 남긴다.
   잠금 순서와 트랜잭션 경계는 그대로 둔다. 잠금을 잡는 조회는 Reader의 `...ForUpdate` 메서드로 옮기고, Business가 그 순서대로 호출한다.
2. Business 시그니처에서 Request/Response를 제거한다. 변환은 Controller와 DTO 팩토리가 맡는다.
   기준은 [코드 구조](code-structure.md#business-입출력과-도메인-레코드)의 "Business 입출력과 도메인 레코드"를 따른다. 서비스를 직접 호출하는 통합 테스트는 결과를 `XxxResponse.from`으로 바꿔 기존 JSON 계약 단언을 유지한다.
3. Business가 받는 조회 결과를 `repository` 패키지 밖의 도메인 레코드로 바꾼다. 응답 DTO의 `@QueryProjection`도 도메인 레코드로 옮긴다.

**3단계: 패키지 이동** (wishlist는 PR 7c)

1. `git mv`로 옮긴다.

   | 이전 위치 | 새 위치 |
   |---|---|
   | `domain.<도메인>.api` | `core.api.controller.v1.<도메인>` |
   | `domain.<도메인>.dto`의 요청 DTO | `core.api.controller.v1.<도메인>.request` |
   | `domain.<도메인>.dto`의 응답 DTO | `core.api.controller.v1.<도메인>.response` |
   | `domain.<도메인>.{entity,exception,service}`, 도메인 레코드 | `core.domain.<도메인>` (하위 패키지 없이) |
   | `domain.<도메인>.repository` | `core.domain.<도메인>.repository` (`querydsl`, `projection` 유지) |
   | `domain.<도메인>.scheduler` 등 진입점 | `core.domain.<도메인>` (Business만 호출) |
   | `domain.<도메인>.port` | `core.domain.<도메인>.port` (포트 관례 유지) |

2. 패키지 문자열을 더 구체적인 경로부터 바꾼다(`...api` → `...dto.XxxRequest` → `...dto.XxxResponse` → `...{entity,exception,service}` → 나머지).
   - 이 치환으로 JPQL `select new` FQCN과 QueryDSL `import static ...QXxx.*`도 함께 바뀐다.
   - 각 파일의 `package` 선언을 경로에 맞추고, 같은 패키지가 된 클래스의 import를 지운다.
   - 이전 구조의 파일은 import 순서를 통째로 정렬하지 않고, 바뀐 줄만 제자리에 옮긴다(diff 최소화).
3. 테스트를 옮긴다. 도메인·통합 테스트는 `core.domain.<도메인>`, 컨트롤러 테스트는 `core.api.controller.v1.<도메인>`.
4. 경로 참조를 고친다.
   - `.claude/rules`의 `paths`: `**/src/**/domain/<도메인>/**/*`는 `core/domain/<도메인>`도 잡지만 컨트롤러는 잡지 못한다. 규칙 파일이 있는 도메인이면 `**/src/**/controller/v1/<도메인>/**/*`를 추가한다.
   - `docs/`의 소스 링크.
   - 옮긴 컨트롤러의 REST Docs 테스트도 같은 패키지로 옮긴다. 문서에 없는 API와 요청 입력은 `ApiDocumentationCoverageTest`가 잡는다.
   - 직렬화된 값에 클래스 이름이 들어가는지 확인한다. 들어가면 배포 시 이미 저장된 값을 읽지 못한다.
     현재 일반 Redis 템플릿(`GenericJackson2JsonRedisSerializer`, `@class` 저장)에는 세션의 `Long`·`Boolean`·`String`만 저장된다. 최근 본 숙소는 문자열 템플릿을 쓴다.
     숙소 상세 캐시는 `AccommodationDetailCacheValue` 타입을 지정해 읽으므로 클래스 이름을 저장하지 않는다.
5. 전체 빌드로 확인한다.
   - 전체 테스트와 REST Docs 문서 생성(`restDocsTest`·`restDocsCoverageTest`·`asciidoctor`)
   - ArchUnit: 엄격 규칙이 이 도메인에 적용되고 통과하는지, 동결 저장소에 새 위반이 없는지
