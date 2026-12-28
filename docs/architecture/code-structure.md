# 코드 구조

airbob은 [team-dodn/spring-boot-java-template](https://github.com/team-dodn/spring-boot-java-template)의
모듈 구조와 계층 구조를 따른다. 이 문서는 지금의 모듈, 도메인 경계, 패키지, 계층과 의존 규칙을 설명한다.

- 이름·설계·테스트 규칙은 [코딩 컨벤션](../development/coding-convention.md)에 있다.
- 템플릿 구조로 옮겨 온 과정(PR 1~18), REST Docs 전환과 엔티티 분리 결정(하지 않음)은 [이전 기록](migration-history.md)에 있다.

## 모듈과 도메인 경계

| 모듈 | 내용 |
|---|---|
| `core/core-api` | 유일한 실행 모듈이다. 애플리케이션 코드, 설정, Flyway 마이그레이션, Elasticsearch 인덱스 정의가 모두 여기에 있다 |
| `support/monitoring` | actuator starter, Prometheus 레지스트리, `monitoring.yml`(프로필별 actuator 노출·probe·메트릭 태그·히스토그램) |
| `support/logging` | `logging.yml`(프로필별 로그 레벨, 활성 프로필 이름으로 고르는 logback 파일), `logback/logback-{dev,oci,test}.xml`(traceId·spanId 열을 넣은 콘솔 패턴), OpenTelemetry 스타터(로그 상관관계만, 트레이스·메트릭은 내보내지 않음) |
| `clients/client-slack` | Slack incoming webhook 전송(`SlackWebhookClient`). 2xx만 성공으로 보고, 실패는 URL·cause를 숨긴 `SlackWebhookException`으로 알린다 |
| `clients/client-toss-payments` | Toss Payments 승인·취소·조회 전송(`TossPaymentsClient`), 응답 DTO, Basic 인증, 타임아웃. 4xx/5xx는 상태와 provider 코드만 담은 `TossPaymentsApiException`, 전송 실패는 cause 체인을 유지한 `RestClientException`으로 알린다 |
| `clients/client-google-geocoding` | Google Geocoding 주소 조회 전송(`GoogleGeocodingClient`)과 응답 DTO(`GoogleGeocodeResponse`). 응답 `status`는 해석하지 않고 그대로 돌려주며, 전송 실패와 4xx/5xx는 Spring `RestClientException`으로 알린다 |
| `tests/api-docs` | REST Docs 문서 테스트의 범용 도우미(스니펫 id, 테스트가 확인한 오류 표, 문서화 누락 검사, 요청 입력 비교). core-api 테스트만 의존하고 앱 코드가 없어 실행 JAR에 들어가지 않는다 |
| `clients/client-aws-s3` | S3 버킷 하나에 대한 업로드 주소 서명, 앞부분 읽기, ETag 조건 복사, 객체 삭제(`S3StorageClient`). spring-cloud-aws의 `S3Template`과 AWS SDK의 `S3Client`를 감싸며 키 이름과 공개 URL은 정하지 않는다. 실패는 `S3Exception`이나 AWS SDK 런타임 예외로 알린다 |

core-api의 `application.yaml`이 `spring.config.import`로 `monitoring.yml`과 `logging.yml`을 불러온다.
readiness 그룹 구성(`accommodationInventory` 포함)처럼 애플리케이션 health indicator에 묶인 설정은
core-api의 `application*.yaml`에 남는다. core-api 코드가 직접 쓰는 `spring-boot-actuator`(HealthIndicator)와
`micrometer-core`는 core-api가 직접 선언한다.

client 모듈은 스프링 빈을 직접 등록하지 않고 전송 객체와 팩토리만 제공한다. 설정 프로퍼티(환경변수 계약)와
빈 등록, 외부 응답을 도메인 의미로 바꾸는 일은 core-api가 맡는다. 예를 들어 운영 알림의
`operator-alert.slack.*` 프로퍼티, 미설정 판정, 메시지 구성, `OperatorAlertDelivery*Exception` 매핑은
core-api의 `core/domain/operatoralert/infrastructure/slack`에 남는다.
결제도 마찬가지로 `payment.toss.*` 프로퍼티, 활성화 여부, provider 코드 분류(승인·거절·재시도·결과 불명·수동 검토),
응답 상관 검증, 도메인 값 정규화는 core-api의 `TossPaymentsAdapter`에 남는다.
지오코딩은 `google.api.*` 프로퍼티와 빈 등록(`core.domain.accommodation.location.config`), 활성화 여부,
`OK` 상태 판정, 실패를 `GeocodeResult.fail()`로 바꾸는 일이 core-api의 `GoogleGeocodingAdapter`에 남는다.
S3는 `cloud.aws.s3.*` 프로퍼티와 빈 등록(`core.domain.image.config`), 쓰기 허용 여부, 키 이름(`디렉터리/UUID.확장자`),
키와 CloudFront URL 사이의 변환이 core-api의 `S3ImageUploader`에 남는다. `S3Template`과 `S3Client` 빈은 core-api의 spring-cloud-aws 자동 구성이 만든다.

공통 패키지 중 템플릿 위치로 옮긴 것은 다음과 같다.

| 이전 위치 | 현재 위치 |
|---|---|
| `common.exception`(`BaseException`, `ErrorCode`, `InvalidInputException`, `AdminAccessDeniedException`) | `core.support.error` (예외 통합에서 `ErrorCode`는 `ErrorType`과 코드 이름 enum `ErrorCode`로 나뉘었고, `BaseException`과 그 하위 예외는 `CoreException(ErrorType)`으로 합쳐져 삭제됐다) |
| `common.dto`(`ApiResponse`, `ErrorResponse`) | `core.support.response` (응답 형식 전환에서 `ErrorResponse`는 템플릿의 `ErrorMessage`로 바뀌어 `core.support.error`로 옮겨졌다) |
| `cursor.*` | `core.support.cursor.*` |
| `common.context`(`UserContext`, `UserInfo`) | `core.support.context` (PR 17d. 이력 엔티티가 읽으므로 `core.api.security`가 아니라 support에 둔다) |
| `common.domain.BaseEntity`, `common.history.*` | `core.support.persistence`, `core.support.persistence.history` (PR 17d. 템플릿은 `storage.db.core`에 두지만, 엔티티를 storage/db-core로 나누지 않기로 해 core-api에 남는다) |
| `common.monitoring`(쿼리 수 측정, 로컬 SQL 추적) | `core.support.monitoring` (PR 17d) |
| `common.validation` | `core.support.validation` (PR 17d) |
| `config`(앱 설정), `config.apidocs` | `core.api.config`, `core.api.config.apidocs`(R11b에서 삭제) (PR 17e. 템플릿의 `core.api.config` 자리. JPA 설정은 템플릿에서 storage/db-core에 있으나, 엔티티를 나누지 않기로 해 함께 core-api에 남는다) |
| `config.AccommodationDetailRedisConfig`·`AccommodationDetailRedisProperties` | `core.domain.accommodation.cache.config` (PR 17e. 숙소 상세 캐시 전용 Redis라 도메인이 자기 설정을 갖는다. 설정 클래스는 이름 규칙 PR에서 `AccommodationDetailRedisConfiguration`이 됐다) |
| `messaging.event`, `messaging.outbox`, `messaging.infrastructure.kafka` | `core.support.messaging.event`, `.outbox`, `.kafka` (PR 17f. 모든 도메인이 쓰는 기술 인프라이고 도메인에 의존하지 않는다. 배포·스크립트 계약 테스트는 `core.support.messaging.infrastructure`) |
| `messaging.alert` | `core.domain.operatoralert` (PR 17g. 수동 확인·DLT 사고를 Slack까지 전달하는 업무 기능이라 도메인으로 둔다. `application`은 도메인 루트로, `event`·`infrastructure.{kafka,outbox,slack}`·`monitoring`은 하위 패키지로) |
| `geo`(지오코딩·시간대 포트와 구현) | `core.domain.accommodation.location` (PR 17h. 유일한 사용처인 accommodation이 포트를 갖는다. `GeocodingService` → `GeocodingGateway`, `GoogleGeocodingService`(`@Service`) → `GoogleGeocodingAdapter`(`@Component`). 도메인 결과 `GeocodeResult`에서 Google 응답 타입 viewport를 빼고, viewport 보정에만 쓰이던 `ViewportAdjuster`·`Coordinate`를 삭제) |
| `common.exception.GlobalExceptionHandler` | `core.api.controller`의 `ApiControllerAdvice`(템플릿 이름) (Presentation이 도메인 예외를 아는 정방향 의존이 되어 `common` ↔ 도메인 순환이 사라졌다) |
| `domain.auth`의 웹 보안(`SessionAuthFilter`, `AdminAuthFilter`, `@CurrentMemberId`와 리졸버, `AuthenticationRequiredException`, `SessionUtil` → `SessionCookie`) | `core.api.security` (PR 10a. 모든 Controller가 쓰는 웹 인프라라서 auth 도메인에서 뺐다. 이 때문에 생기던 member → auth 간선이 사라져 순환이 끊겼다) |

#### auth와 member의 경계 (PR 10a)

- **auth**: 로그인·로그아웃(`AuthService`), 요청의 세션 확인(`SessionAuthenticationService`), 세션 발급·조회·삭제.
  세션 저장 형식(Redis 키)은 `SessionRedisRepository`만 안다. 필터도 `SessionAuthenticationService`를 거친다.
- **member**: 회원 생애주기(가입·프로필), 역할과 이력, 자격 증명. 비밀번호 해시 생성은 가입에서, 검증은 `Member.matchesPassword`에서 한다.
  로그인한 회원을 MySQL로 읽는 `MemberReader.readActive*`는 세션은 남았는데 회원이 활성이 아니면 401/M004로 거절한다.
  남에게 보이는 회원 표시(탈퇴한 회원은 "탈퇴한 회원"과 사진 null)는 `MemberDisplay`가 정하고, review와 accommodation이 쓴다.
  auth는 `MemberReader`(`findActiveByEmail`, `hasActivePasswordHash`)로 회원을 읽고, member의 Repository를 쓰지 않는다.
- **웹 보안**(`core.api.security`): 세션 필터는 세션을 확인해 `UserContext`를 채우고, 그다음 관리자 인가 필터(`AdminAuthFilter`)가 `MemberService.getActiveRole`로 관리자 경로를 막는다(회원이 활성이 아니면 401, ADMIN이 아니면 403). 둘 다 Spring MVC 앞의 서블릿 필터라 핸들러 조회 단계의 오류(405·415 등)보다 먼저다.
  세션 쿠키 이름과 속성은 `SessionCookie`가 정한다.
- 회원 상태(탈퇴·휴면)를 바꾸는 코드는 없다. 운영 DB로 바꾸면 운영 절차가 Redis의 세대 키를 지워 그 회원의 세션을 무효화한다([회원 상태 운영 안내](../operations/member-status-operations.md)).

#### review의 경계 (PR 12a)

review는 accommodation(리뷰 대상), reservation(작성 자격), search(색인 갱신 요청)에 의존한다. 반대 방향은 아래처럼 정리했다.

- **리뷰 요약**(`AccommodationReviewSummary`)은 숙소와 기본키를 공유하는 1:1 엔티티이고, 숙소·위시리스트 목록 쿼리가 조인하며 검색 문서에도 들어간다.
  그래서 숙소의 평점 속성으로 보고 accommodation이 소유한다(엔티티, Repository, QueryDSL).
  - review는 `AccommodationReviewSummaryWriter`로 원자적 SQL 갱신을 요청한다.
  - 검색 문서 빌더는 `AccommodationReviewSummaryReader`로 읽는다.
  - 응답 DTO는 `AccommodationResponseDto.ReviewSummary`다.
- **리뷰 작성 가능 여부**: 게스트 예약 상세가 이미 게시한 리뷰가 있는지 확인한다. reservation이 소유한 포트 `ReservationReviewReader`를 review의 `ReviewReader`가 구현한다.
- review가 쓰는 숙소·예약 조회는 `AccommodationReader.readPublished`와 `ReservationReader.existsPastCompletedReservationByGuest`를 거친다.

#### accommodation의 경계 (PR 13a, 13b)

reservation(예약 대상), search(검색 문서), review, recentlyviewed, payment가 accommodation에 의존한다. accommodation은 이들에 의존하지 않는다.

- 다른 도메인은 `AccommodationReader`(숙소, 견적·체크아웃 스냅샷, 재고 seed 대상, 최근 본 숙소)와 `AccommodationAmenityReader`로 읽는다.
  체크아웃의 `FOR SHARE NOWAIT` 스냅샷도 같은 트랜잭션에서 Reader를 거쳐 읽으며, NOWAIT 분류는 `ReservationCheckoutService`가 그대로 한다.
- accommodation이 필요로 하는 다른 도메인 기능은 accommodation이 소유한 포트(`core.domain.accommodation.port`)로 쓴다.

  | 포트 | 쓰는 곳 | 구현 |
  |---|---|---|
  | `AccommodationSearchRefreshRequester` | 숙소·이미지 변경 시 검색 갱신 요청 | search의 `AccommodationSearchRefreshPublisher`(outbox 발행기)가 이 포트를 확장 |
  | `AccommodationInventorySeeder` | 게시·시간대 변경 시 같은 트랜잭션에서 재고 seed | reservation의 `ReservationInventorySeeder` |
  | `AccommodationReservationReader` | 시간 설정 변경 전 미래 재고 예약 확인 | reservation의 `ReservationReader` |
  | `AccommodationAvailabilityReader` | 예약 가능일 조회 | reservation의 `ReservationAvailabilityReader`(예약 기간 계산 → 조회 시각 → 재고 스냅샷의 불가 구간) |
- 숙소 쓰기(PR 13d): `AccommodationCommandService`와 `AccommodationImageService`에는 흐름만 남았다.
  - 세부 구현은 Implement가 맡는다: `AccommodationReader`(호스트 숙소 조회·잠금), `AccommodationWriter`(생성, 위치·인원 정책·편의시설 교체, 이력 SCD2), `AccommodationValidator`(유형·편의시설 코드, 체크인·체크아웃, 게시 필수 항목, 미래 예약이 있을 때 시간 설정 변경 금지), `AccommodationLocationResolver`(지오코딩 → 시간대), `AccommodationImageReader`·`AccommodationImageWriter`(썸네일 갱신 포함).
  - 입출력은 `AccommodationUpdate`(기본 정보 `AccommodationPatch`, `NewAddress`, `NewAmenity` 목록, `NewOccupancyPolicy`), 숙소 ID, `StoredImage` 목록이다. 변환은 Controller와 요청 DTO의 `toUpdate()`가 맡는다.
- 숙소 상세 캐시 값(PR 13e): `AccommodationDetailSnapshot`은 도메인 루트의 레코드이고, 중첩 값도 응답 DTO 대신 도메인 레코드(주소 요약, 좌표, 호스트, 인원 정책, 편의시설, `StoredImage`, 리뷰 요약)다.
  - 캐시는 클래스 이름 없이 JSON으로 저장되므로, 필드 이름과 구조를 바꾸지 않는 한 타입을 옮겨도 이미 저장된 값을 읽는다.
  - `AccommodationDetailCacheValueJsonTest`가 저장된 JSON 문자열 그대로를 쓰고 읽는지 확인한다. 캐시 값을 바꿀 때는 이 테스트를 먼저 본다.
  - 응답 DTO 변환은 `AccommodationResponseDto.DetailInfo.from`이 맡는다.
- 숙소 조회(PR 13f): `AccommodationQueryService`도 Repository를 직접 쓰지 않고 `AccommodationReader`(게시 숙소 시간대, 호스트 목록·상세)를 쓴다.
  출력은 `PublicAccommodationDetail`(캐시 스냅샷 + 찜 여부), `AccommodationAvailability`, `HostAccommodationPage`, `HostAccommodationDetail`이고,
  Controller가 `DetailInfo`·`Availability`·`HostAccommodationInfos`·`HostDetail`의 `from`으로 응답을 만든다.
  호스트 목록·상세 projection은 Business 출력에 담기므로 repository 패키지 밖 도메인 루트에 둔다.

#### reservation의 경계 (PR 15a)

payment(결제할 예약의 잠금과 상태 전이), search(검색 문서의 예약 구간), review(작성 자격)가 reservation을 쓴다.

- 다른 도메인은 `ReservationReader`로 읽는다. 결제 흐름의 잠금 조회(`readForUpdate`, `readByUidForUpdate`)도 호출한 쪽 트랜잭션 안에서 Reader를 거치므로 예약 → 날짜 행 잠금 순서는 그대로다.
- 결제가 남기는 예약 이력은 `ReservationHistoryWriter.recordSystem`으로 기록한다.
- 숙소 검색 갱신 요청은 reservation·payment도 accommodation이 소유한 포트 `AccommodationSearchRefreshRequester`를 쓴다.
  요청 내용이 숙소 UID 하나뿐이라 포트를 새로 만들지 않고 공유한다. reservation·payment는 이미 accommodation에 의존하므로 새 의존 방향이 생기지 않는다.
- 날짜 재고(PR 15c-1)는 Implement가 맡는다. `ReservationInventoryManager`는 날짜 행 잠금·점유·해제와 과거 FREE 행 정리를, `ReservationInventorySeeder`는 숙소 재고 seed 포트 구현과 게시 숙소 일괄 seed를 한다.
  잠금·전이 메서드는 `MANDATORY`라서 호출한 Business의 트랜잭션 안에서만 돈다. seed와 정리 스케줄러, 시작 시 seed(`ApplicationRunner`)는 Implement 한 번 호출로 끝나는 유지보수 작업이라 Business 없이 Implement를 바로 부른다.
- 예약 조회(PR 15c-2)는 `ReservationQueryService`가 `ReservationReader`로 읽고 도메인 레코드를 돌려준다. 게스트 목록·상세의 상태와 결제 가능 여부는 조회 시각 기준으로 Business가 계산해 담고(`GuestReservationPage.Item.of`, `GuestReservationDetail.of`), Controller가 `ReservationResponseDto`의 `from`으로 응답을 만든다.
  조회 projection 4개는 Business 출력에 담기므로 도메인 루트에 둔다.
- 체크아웃(PR 15c-3)은 `ReservationCheckoutService.checkout`이 하나의 `READ_COMMITTED` 트랜잭션에서 한다. 멱등 요청 행 잠금 → 견적 잠금 → 숙소 `FOR SHARE NOWAIT` 스냅샷 → 날짜 행 `FOR UPDATE NOWAIT` → 예약 저장 → 쿠폰 사용 → 재고 점유 → 이력 순서는 그대로다.
  입력은 `ReservationCheckout`(멱등성 지문도 이 두 값으로 만든다), 출력은 `ReservationReady`다. 상태와 결제 가능 여부를 커밋 직전 시각으로 계산하는 점만 전과 다르다(전에는 커밋 뒤 시각).
- 견적·홀드·정리(PR 15c-4)도 Implement를 거친다. 견적은 `ReservationQuoteWriter`로 저장하고 `ReservationQuoteDetail`을, 홀드 해제·결제 시도는 `ReservationReader.readGuestOwnedForUpdate`로 잠근 뒤 `ReservationHoldRelease`·`ReservationPaymentAttempt`를 돌려준다.
  만료 정리는 `ReservationReader.readExpiredPendingBatchForCleanup`과 `ReservationHistoryWriter.recordAll`(JDBC 배치), 견적 정리는 `ReservationQuoteWriter.deleteRetentionExpiredBatch`를 쓴다. 이제 reservation의 Business는 Repository와 web DTO에 의존하지 않는다.
- 예약 취소 API(PR 15b)는 Controller가 결제 취소 Business `PaymentCancellationCommandService`를 직접 호출한다. 전에는 `ReservationService`가 그대로 넘겼는데, 이는 Business가 다른 Business를 부르는 구조라 옮긴 뒤 엄격 규칙에 걸린다.
- 남은 순환은 reservation ↔ payment다. 게스트·호스트 예약 상세가 결제 정보를 결제 테이블 left join으로 한 쿼리에 읽고(쿼리 수 테스트가 SQL 1개를 고정), 응답에 결제 DTO와 결제 enum을 담는다.
  읽기 전용 간선이고 쿼리를 둘로 나누면 계약이 바뀌므로 동결로 남긴다. 예약 취소 요청·응답도 결제 DTO(`PaymentRequestDto.Cancel`, `PaymentOperationResponseDto.Cancellation`)를 쓴다.

#### payment의 계층 (PR 16a~16d)

- 결제사 연동 타입(포트 `PaymentProviderGateway`, 명령, 결과, 실패 분류)은 `gateway` 하위 패키지에 둔다(PR 16a). 엔티티가 `service` 패키지에 의존하던 간선이 이것으로 사라졌다.
- 워커와 수동 처리의 트랜잭션 단계는 Implement다(PR 16b): `PaymentOperationLeaseManager`(임대), `PaymentOperationFinalizer`(확정), `PaymentOperationManualReviewProcessor`(수동 처리 트랜잭션).
  메서드별 `@Transactional`을 그대로 두고, 실행 펜스는 트랜잭션 밖의 Business(`PaymentOperationExecutionService`, `PaymentOperationManualReviewCommandService`)가 잡는다.
- 승인·취소 요청, DLT 처리, 복구, 조회는 `PaymentReader`·`PaymentOperationReader`·`PaymentOperationWriter`·`PaymentTransactionReader`·`PaymentOperationManualReviewReader`를 거친다(PR 16c).
  입력은 `PaymentConfirmation`·`PaymentCancellation`, 출력은 `PaymentOperationReceipt`·`PaymentOperationDetail`·`PaymentDetail`·`PaymentOperationManualReviewQueue`다.
  회원의 다음 행동과 재조회 간격은 조회 시각 기준으로 `PaymentOperationDetail.of`가 계산하고, 상태 URL·회원용 상태·안내 문구는 응답 DTO가 만든다.
- 결제 실행기는 Kafka 리스너만 부르는 Business라서 이름 규칙에 맞춰 `PaymentOperationExecutor`를 `PaymentOperationExecutionService`로 바꿨다(PR 16d).

템플릿 구조로 옮긴 도메인은 wishlist(PR 7c), commoncode(PR 8), member(PR 10b-2), auth(PR 10c), image(PR 11), review(PR 12b), accommodation(PR 13g), coupon(PR 14c), reservation(PR 15d), payment(PR 16d), recentlyviewed(PR 17b), search(PR 17c)다. 다른 도메인을 옮길 때 wishlist를 기준으로 삼는다.

| 계층 | wishlist 위치 |
|---|---|
| Presentation | `core.api.controller.v1.wishlist`(Controller), `.request`, `.response` |
| Business·Implement·도메인 모델 | `core.domain.wishlist`(`WishlistService`, `WishlistReader`, `WishlistWriter`, 엔티티, enum, 도메인 레코드). 실패는 예외 클래스 없이 `CoreException(ErrorType)`으로 던진다 |
| Data Access | `core.domain.wishlist.repository`(Spring Data, `querydsl`, `projection`) |

commoncode도 같은 배치다. 공개 조회 `CommonCodeService`와 관리 `CommonCodeAdminService`가 `CommonCodeReader`·`CommonCodeWriter`와 공개 조회 캐시 `CommonCodeCache`(그룹별 1분, 관리자 변경이 커밋되면 그 서버의 그룹을 비움)를 쓴다.
accommodation은 숙소 유형·편의시설 코드 검증에 `CommonCodeReader.isValidCode`(트랜잭션 밖 캐시 검사)와 `readActiveCodesForShare`(숙소 행을 잠근 뒤 저장 직전에 그룹·코드 행을 공유 잠금으로 읽는 재검사)를 쓴다. 잠금 순서는 숙소 행 → 유형의 그룹·코드 행 → 편의시설의 그룹·코드 행이고, 관리자 수정과 겹치면 먼저 행을 잠근 쪽이 끝날 때까지 다른 쪽이 기다린다.
member는 `MemberService`(가입·프로필·관리자 확인)와 `MemberAdminService`(역할 변경)가 `MemberReader`와 `MemberWriter`(변경과 이력 SCD2 기록)를 쓴다.
auth는 `AuthService`(로그인·로그아웃)와 `SessionAuthenticationService`(필터의 세션 확인)가 `SessionReader`(세션의 회원 확인과 유휴 수명 연장)와
`SessionWriter`(세션 생성·삭제)를 쓴다.
로그인은 트랜잭션 없이 비밀번호를 비교하고 세션을 저장한 뒤, `MemberReader`로 MySQL을 다시 읽어 그 사이 회원이 활성이 아니게 되었거나
비밀번호가 바뀌었으면 새 세션을 지우고 거절한다. 세션 저장소가 늦어도 회원 행 잠금과 DB 연결을 쥐지 않기 위해서다.
재확인은 자기 트랜잭션에서 회원 행을 `FOR SHARE`로 읽는다. 회원 상태를 바꾸는 쪽이 회원 행을 바꾼 뒤 세션을 무효화하면, 그 무효화가 커밋 전이어도 그 커밋을 기다린 뒤 판단한다.
image는 숙소·리뷰·쿠폰 이벤트의 이미지가 함께 쓰는 저장 기능만 둔다. 공통 매핑 `Image`, 파일 검사(`ImageFileValidator`), S3의 최종 파일 복사·삭제(`S3ImageUploader`)가
`core.domain.image`에 있다. 파일은 앱을 거치지 않고 브라우저가 저장소에 직접 올린다. 붙은 이미지의 파일을 언제 지울지는 각 도메인 서비스가 정하며, 삭제가 커밋된 뒤 트랜잭션 밖에서 한 번만 시도한다. 이미지 검증 실패는 예외 클래스 없이 `CoreException(ErrorType)`으로 던진다.
올리고 붙이는 공통 흐름은 `PresignedImageUploader`에 있다. 임시 경로의 업로드 주소를 발급하고, 확정할 때 올라온 파일을 검사해 최종 경로로 복사한 뒤 도메인이 넘긴 저장을 자기 트랜잭션에서 실행하고 뒷정리한다. 저장 전에 실패하면 복사한 파일을 지우고, 커밋됐는지 알 수 없으면 남긴다. `AccommodationImageService`, `ReviewImageService`, `PromotionImageService`가 쓰며, 파일의 형식·크기와 대상, 이미지 수는 부르기 전에 각 서비스가 확인한다.
숙소·리뷰 이미지 엔티티(`AccommodationImage`, `ReviewImage`)는 Repository와 함께 각 소유 도메인에 두고, 이미지가 한 장뿐인 쿠폰 이벤트는 주소를 `Promotion`에 둔다.
그래서 image는 accommodation, review, coupon에 의존하지 않는다. 숙소와 리뷰가 함께 쓰는 요청 DTO `ImageRequestDto`는 `core.api.controller.v1.image.request`, 공통 응답 DTO `ImageResponseDto`는 `core.api.controller.v1.image.response`에 있다.
Business가 돌려주는 저장된 이미지는 도메인 레코드 `StoredImage`(ID, 조회 주소)이고, Controller가 `ImageResponseDto.ImageInfo.from(StoredImage)`로 응답을 만든다.
review는 `ReviewService`(작성·수정·삭제·목록)와 `ReviewImageService`(이미지 발급·확정·삭제)가 `ReviewReader`·`ReviewWriter`와
`ReviewImageReader`·`ReviewImageWriter`를 쓴다. 이미지 확정은 파일을 옮기는 동안 DB 연결을 잡지 않도록 트랜잭션 밖에서 하고,
저장할 때 리뷰를 잠그고 다시 확인한다. 목록은 도메인 레코드 `ReviewItem`(QueryDSL `@QueryProjection`)의 커서 페이지 `ReviewPage`로 돌려주고,
Controller가 `ReviewResponseDto.ReviewInfos.from`으로 응답을 만든다. `ReviewReader`는 reservation이 소유한 포트 `ReservationReviewReader`도 구현한다.
coupon의 발급은 `CouponIssueService`가 맡는다. 판정과 확정은 쿠폰 전용 Redis를 쓰는 `CouponIssuanceStore`(`core.domain.coupon.redis`)가,
발행은 `CouponIssuePublisher`(`core.domain.coupon.messaging.kafka`)가 한다. 저장은 같은 패키지의 리스너가 부르는 `CouponIssueSavingService`가
`CouponIssueSaver`(묶음 하나의 트랜잭션)로 한다. 발급 결과 확인은 `CouponIssueStatusService`가 `CouponIssuanceStore`로 답하고,
Redis에 발급 정보가 없거나 닫힌 회차만 `CouponReader`로 MySQL을 본다. 주기 작업은 `CouponIssuanceScheduler`가 정해진 순서로 Business를 부른다.
관리 `CouponService`·`CouponStockPreparationService`는 `CouponCampaignChanger`(이벤트 행과 쿠폰 행을 잠근 채 Redis를 닫고 DB를 바꾸는 트랜잭션)와
`CouponCampaignSynchronizer`(커밋된 값으로 Redis를 다시 여는 트랜잭션)를 차례로 부르고 자기는 트랜잭션을 열지 않는다. 조회 `CouponQueryService`와
관리 흐름은 `CouponReader`(MySQL UTC 시각, 정책 `FOR UPDATE` 잠금, 발급 건수, 목록)와 `CouponWriter`(정책 저장·삭제)를 쓴다.
reservation·payment는 자기 트랜잭션 안에서 `CouponUsageManager`(사용·미리보기·복원·재사용)를 쓴다. 보유 쿠폰 목록은 `MemberCouponPage`로 돌려준다.
회차의 발급 상태는 도메인 레코드 `PublicPromotionCoupon`이 계산하고, 보유 상태는 `MemberCouponRepositoryImpl`의 `CASE` 식 하나가 정해 목록의 상태와 필터가 함께 쓴다. 발급 지표 기록기는 `core.domain.coupon.monitoring`에, 이벤트(`Promotion`)와 이벤트가 날마다 여는 회차의 만들기는 `core.domain.coupon.promotion`에 둔다. 회차 자체는 `Coupon`이다.
회원과 비회원의 이벤트 목록과 상세는 `PromotionQueryService`가 MySQL만 읽어 답하고, 다음에 열리는 시각은 `Promotion`이 계산한다.
상세가 읽은 이벤트와 회차, 저장된 발급 수, DB 시각은 `PromotionDetailCache`가 앱마다 1초 담는다(관리자 변경으로 비우지 않음). 담는 값은 완성된 상세가 아니라 `PromotionDetailSnapshot`이고, 요청마다 지금 시각과 그 시각의 상세를 새로 계산한다. 캐시에 있으면 트랜잭션을 열지 않으며, 읽는 중에 온 요청은 그 결과나 실패를 함께 받는다.
이벤트를 켜고 끄는 `PromotionService`는 자기 트랜잭션 안에서 `CouponCampaignChanger`로 회차를 모두 닫고, 커밋된 뒤 `CouponCampaignSynchronizer`로 맞춘다.
이벤트의 삭제도 `PromotionService`가 맡는다. 자기 트랜잭션에서 이벤트 행을 잠근 뒤 꺼졌는지와 회차가 없는지를 확인해 지우고, 커밋된 뒤 `S3ImageUploader`로 이미지 파일을 지운다. 회차가 없는 이벤트만 지우므로 쿠폰 전용 Redis는 부르지 않는다.
이벤트의 주기 작업 `PromotionCouponScheduler`는 이벤트마다 만들기와 알림의 `PromotionCouponOpeningService`, 재고 준비의 `CouponStockPreparationService`를 차례로 부른다.
reservation은 Business(`ReservationQuoteService`, `ReservationCheckoutService`, `ReservationHoldCommandService`, `ReservationQueryService`, 만료·견적 정리 서비스)와 Implement가 `core.domain.reservation`에 있다.
날짜 재고(`inventory`), 예약 기간·보유·결제 시도 정책(`policy`), 체크아웃 멱등성(`idempotency`), review가 쓰는 포트(`port`)는 하위 패키지로 둔다. 자세한 경계는 위 "reservation의 경계"를 본다.

PR 17j 기준으로 core-api의 애플리케이션 코드는 모두 템플릿 구조(`core.api`, `core.domain`, `core.support`)에 있다.
최상위 패키지에는 `AirbobApplication`만 남았고, 이전 구조 패키지(`kr.kro.airbob.domain`, `common`, `config`, `geo`, `search`, `messaging`)는 없다.

### 경로 계약

배포와 CI가 아래 경로를 읽는다. 그래서 모듈을 나눈 뒤에도 이 경로들은 유지한다.

- **실행 JAR**: 루트 `build/libs/airbob.jar`. `core/core-api/build.gradle`의 `bootJar`가 루트 빌드 디렉터리에 쓴다.
- **API 문서**: `bootJar`가 asciidoctor HTML을 JAR의 `BOOT-INF/classes/static/docs`에 넣고, 운영은 `/docs/index.html`로 제공한다.
- **마이그레이션**: `core/core-api/src/main/resources/db/migration`. JAR 안에서는 `BOOT-INF/classes/db/migration`에 들어간다.
  - OCI Flyway container는 이 디렉터리를 마운트한다.
  - 마이그레이션을 다른 모듈 JAR로 옮기면 이 마운트 경로가 함께 바뀐다. 그래서 마이그레이션은 이 모듈 리소스에 둔다.
- **테스트 작업 디렉터리**: 저장소 루트(`workingDir = rootDir`). 테스트가 `docker/`, `scripts/`, `monitoring/`을 상대경로로 읽기 때문이다.
  - 예외: REST Docs 문서 테스트(`restDocsTest`, `@Tag("restdocs")`)와 누락 검사(`restDocsCoverageTest`, `@Tag("restdocs-coverage")`)는 core-api 모듈 디렉터리에서 실행한다. 스니펫과 오류 표가 모듈의 `build/generated-snippets`에 함께 생기고, 누락 검사가 그 스니펫과 `src/docs/asciidoc`을 읽기 때문이다.
  - IDE에서 문서 테스트를 직접 실행할 때도 작업 디렉터리를 `core/core-api`로 둔다.

## 구조

### 모듈

```
airbob/
├─ core/core-api        유일한 실행 모듈 (Presentation, Business, Implement, JPA 엔티티)
├─ support/monitoring   actuator, prometheus 의존성과 monitoring.yml
├─ support/logging      logging.yml, 프로필별 logback 설정, OpenTelemetry 스타터
├─ tests/api-docs       REST Docs 문서 테스트 도우미 (core-api 테스트만 의존)
└─ clients/client-slack, clients/client-toss-payments, clients/client-google-geocoding, clients/client-aws-s3   외부 연동 전송 계층만 담당
```

템플릿의 `core/core-enum`·`storage/db-core` 모듈은 두지 않는다. 엔티티를 나누지 않기로 했기 때문이다([이전 기록의 엔티티 분리 결정](migration-history.md#엔티티-분리-결정)).

- 외부 시스템의 응답을 어떻게 해석하는지는 core-api가 맡는다. 예를 들어 결제 결과 분류와 운영 알림 재시도 의미가 여기에 해당한다. client 모듈은 HTTP 요청과 응답 매핑만 맡는다.
- JPA 엔티티는 상태 전이 로직을 가진 도메인 모델이다. 그래서 core-api에 둔다.

### core-api 패키지

```
kr.kro.airbob
├─ core.api.config                         앱 설정
├─ core.api.security                       세션 인증 필터, 관리자 인가 필터, @CurrentMemberId
├─ core.api.controller                     전역 예외 처리, 공통 웹 설정
├─ core.api.controller.v1.<도메인>         Controller
│   ├─ request/                            요청 DTO (toXxx()로 도메인 입력을 만든다)
│   └─ response/                           응답 DTO (from(도메인 결과))
├─ core.domain.<도메인>                    @Service(Business), @Component(Implement),
│   │                                      엔티티, 도메인 enum·예외·record
│   └─ repository/                         Spring Data, QueryDSL, projection (Data Access)
└─ core.support.{error,response,cursor,  CoreException·ErrorType·ErrorCode·ErrorMessage, ApiResponse, 커서 페이징,
       context,persistence,monitoring,    요청 사용자, BaseEntity·이력 기반, 쿼리 수 측정, 검증,
       validation,messaging}              통합 이벤트·outbox·Kafka 인프라(PR 17f)
```

### 계층과 의존 규칙

| 계층 | 형태 | 역할 |
|---|---|---|
| Presentation | `core.api..` | 요청을 검증하고 Business를 호출한 뒤 응답 DTO를 조립한다 |
| Business | `@Service`, 이름 `*Service` | 유스케이스의 흐름만 보이도록 Implement를 조합한다. 트랜잭션 경계를 둔다 |
| Implement | `@Component` (`*Reader`, `*Writer`, `*Validator`, `*Manager` …) | 재사용되는 세부 구현이다. 다른 도메인의 Implement와 협력할 수 있다 |
| 진입점 | `core.domain.<도메인>`의 `@Scheduled`·`@KafkaListener` 컴포넌트(`*Scheduler`, `*Listener`) | 프레임워크가 호출하는 비-HTTP 입구. Controller처럼 Business를 호출해 유스케이스를 시작한다 |
| Data Access | `core.domain.<도메인>.repository` | 영속성. 같은 도메인의 Implement만 사용한다 |

역할별 이름(접미사, Reader의 `read`·`find`, Service·Controller의 `get` 등)은 [코딩 컨벤션의 이름](../development/coding-convention.md#이름)에 있다.

1. **역참조 금지**: `core.domain`은 `core.api`에 의존하지 않는다. Business 메서드는 web Request/Response를 받지도, 반환하지도 않는다.
2. **Presentation은 Business만 호출한다**: Implement나 Repository를 직접 쓰지 않는다.
3. **Business 규칙**: 다른 Business를 부르지 않는다(같은 계층 참조 금지). Repository에도 직접 접근하지 않는다(계층 건너뛰기 금지).
4. **Implement 규칙**: Business에 의존하지 않는다. 진입점(스케줄러·리스너)은 Implement가 아니므로 Business를 호출할 수 있다. 대신 어떤 클래스도 진입점을 호출하지 않는다.
   진입점은 HTTP API가 아니어서 `core.api.controller`가 아니라 자기 도메인 옆(`core.domain.<도메인>`)에 둔다. 도메인 Kafka 어댑터를 도메인 옆에 두는 기존 원칙(CLAUDE.md)과 같다.
5. **Repository 캡슐화**: 다른 도메인의 Repository를 주입하지 않는다. 그 도메인의 Reader/Writer를 쓴다.
6. **도메인 순환 금지**: 순환이 생기면 의존받는 쪽이 포트 인터페이스를 소유하고, 상대 도메인이 그 포트를 구현한다. 기존 예는 reservation이 구현하는 `accommodation/port/AccommodationInventorySeeder`다.
7. **엔티티는 DTO와 service 패키지에 의존하지 않는다**: 상태로 결정되는 규칙은 엔티티 메서드에 둔다. 예: `Reservation.confirm()`.

#### Reader/Writer와 포트가 뜻하는 것

- **Reader/Writer는 CQRS가 아니다.**
  - Implement 계층 컴포넌트를 역할(조회·저장·검증)로 나눠 부르는 이름이다.
  - 읽기 모델과 쓰기 모델을 따로 두지 않는다. 같은 엔티티와 같은 DB를 쓴다.
  - 도메인의 Repository는 그 도메인의 Reader/Writer만 쓴다. 다른 도메인은 그 Reader를 통해 읽는다.
  - 예: `MemberReader.readActive`, `AccommodationReader.readPublished`.
- **포트는 헥사고날 아키텍처 전체를 도입한다는 뜻이 아니다.**
  - 계층 구조는 그대로이고, 순환 의존이 생기는 곳에만 의존 역전(DIP)을 쓴다.
  - 필요로 하는 쪽 도메인이 인터페이스를 소유하고(`<도메인>/port`), 제공하는 쪽 도메인의 Implement 컴포넌트가 구현한다.
  - 예: accommodation과 search는 위시리스트 포함 여부만 필요하다. 그래서 `AccommodationWishlistReader`와 `SearchWishlistReader`를 각자 소유하고, `WishlistReader`가 둘 다 구현한다.
  - wishlist → accommodation 의존은 그대로 두면서 반대 방향만 없앤다.

#### Business 입출력과 도메인 레코드

Business의 입력과 출력, 도메인 레코드를 두는 기준이다. wishlist(PR 7b)에서 정했고 새 코드도 따른다.

- **입력**: Business는 요청 DTO 대신 원시값이나 도메인 값을 받는다. 예: `createWishlist(String name, Long memberId)`.
  Controller가 `request.name()`처럼 꺼내 넘긴다. 필드가 많으면 요청 DTO에 `toXxx()`를 두고 도메인 입력 record를 만든다.
  도메인 입력 record의 이름은 [코딩 컨벤션의 이름](../development/coding-convention.md#이름)을 따른다.
- **출력**: 엔티티 ID나 도메인 레코드를 돌려준다. 엔티티는 Business 밖으로 내보내지 않는다. OSIV를 꺼 두어(`spring.jpa.open-in-view: false`) 영속성 컨텍스트가 트랜잭션과 함께 닫히므로, 그 밖에서는 지연 로딩도 할 수 없다. 응답 DTO는 `XxxResponse.from(도메인 레코드)`로 Controller에서 만든다.
  UTC `LocalDateTime` → `Instant` 변환이나 요청에 따라 필드를 null로 비우는 일처럼 응답 모양만 바꾸는 규칙은 `from`에 둔다.
  엔티티 전체 값이 필요한 응답은 `XxxDetail.from(엔티티)` 레코드를 쓴다(예: `CommonCodeDetail`).
- **기준 시각에 따른 값**: 조회 결과의 상태처럼 기준 시각으로 정해지는 값은 Business가 계산해 도메인 레코드에 담는다(예: `PublicPromotionCoupon.of(coupon, savedCount, now)`). 응답 DTO는 담긴 값을 옮기기만 한다.
  보유 쿠폰의 상태는 예외다. 목록을 거르는 데도 쓰므로 `MemberCouponRepositoryImpl`의 조회 식 하나가 정하고 SELECT와 WHERE가 함께 쓴다.
- **시도마다 새 트랜잭션을 여는 흐름**: 재시도 횟수·시간 예산과 시도별 트랜잭션 설정(`TransactionTemplate`의 전파·격리 수준·제한 시간)은 Business에 둔다. 시도 한 번의 데이터 작업은 Implement에 둔다. 잠금과 트랜잭션 계약을 한 곳에서 볼 수 있게 하기 위해서다.
- **다른 도메인이 쓰는 기능**: Service가 아니라 Reader/Writer에 둔다. Service는 Controller용 흐름만 갖는다.
  예: 숙소의 코드 검증은 `CommonCodeService`가 아니라 `CommonCodeReader.isValidCode`를 쓴다.
- **값 정규화 규칙**: 코드 대문자화처럼 저장 값의 규칙은 엔티티 정적 메서드에 둔다(예: `CommonCode.normalizeCode`). 공백을 지워야 하는 입력은 검증 전에 필요하므로 요청 DTO에서 지운다(예: 역할 변경 사유, `MemberAdminRequestDto`). 공통 코드 식별자는 지우지 않고 앞뒤 공백이 붙으면 400으로 거절한다.
- **엔티티 입력**: 엔티티 팩터리와 변경 메서드는 요청 DTO나 외부 연동 결과(`GeocodeResult` 등) 대신 도메인 입력 레코드나 값을 받는다(예: `Address.createAddress(NewAddress, 위도, 경도)`). 변환은 요청 DTO의 `toXxx()`가 맡는다.
- **잠금 후 다시 읽기**: `EntityManager.refresh(..., PESSIMISTIC_WRITE)`처럼 영속성 컨텍스트를 직접 다루는 일은 Repository 커스텀 메서드에 둔다(예: `MemberRepository.refreshWithWriteLock`). Business·Implement는 `EntityManager`를 직접 쓰지 않는다.
- **도메인 레코드 위치**: Business가 반환하는 조회 결과는 도메인 루트 패키지에 둔다(예: `WishlistSummary`, `WishlistAccommodationItem`).
  QueryDSL이 `@QueryProjection`으로 바로 만들어도 된다. Implement 안에서만 쓰는 projection(소유자 확인용 헤더, native query 인터페이스)은 `repository/projection`에 남긴다.
  `repository` 패키지의 타입은 엄격 규칙에서 Data Access로 분류되므로 Business가 직접 받으면 안 된다.
- **커서 페이징**: `CursorRequest`, `CursorResponse.PageInfo`, `CursorPageInfoCreator`는 도메인과 무관한 `core.support` 타입이다.
  그래서 Business가 `CursorPageRequest`를 받고, 도메인 레코드 목록과 `PageInfo`를 묶은 결과(예: `WishlistSummaryPage`)를 돌려준다.

### ArchUnit으로 규칙 강제

규칙은 `core/core-api/src/test/java/kr/kro/airbob/architecture`의 ArchUnit 테스트가 강제한다.
`./gradlew :core:core-api:test --tests 'kr.kro.airbob.architecture*'`로 몇 초 안에 실행된다.
코드 규칙(`CodingRulesTest`)은 [코딩 컨벤션의 코드 규칙](../development/coding-convention.md#코드-규칙)에, 이름 규칙(`NamingRulesTest`, `TestNamingRulesTest`)은 [코딩 컨벤션의 이름](../development/coding-convention.md#이름)에, 테스트 분류(`TestClassificationRulesTest`)는 [코딩 컨벤션의 테스트](../development/coding-convention.md#테스트)에 있다.

- **`LayeredArchitectureTest`(엄격)**: 애플리케이션 코드(`kr.kro.airbob.core..`)에 규칙 1~4와 이름 규칙을 적용한다.
  `core.support`가 도메인·Presentation·설정에 의존하지 않는지도 확인한다.
  `core.domain.<도메인>`은 엔티티와 Service·Reader가 한 패키지에 있어서, 동결 테스트가 패키지 이름(`dto`·`api`·`service`)으로는 규칙 7을 검사하지 못한다.
  그래서 엄격 테스트가 엔티티의 `@Service`·`@Component` 의존을 따로 막는다.
  `@Scheduled`·`@KafkaListener` 메서드를 가진 컴포넌트는 진입점으로 보고 Implement 규칙(4)에서 빼며, 대신 `core..`의 어떤 클래스도 진입점에 의존하지 못하게 한다.
  모든 규칙은 적어도 한 클래스에 적용되어야 통과한다. 패키지 이름이 바뀌어 규칙이 아무것도 검사하지 않게 되면 실패한다.
  이전 중에는 빈 패키지를 허용했지만(`allowEmptyShould`) 이전이 끝나 PR 17j에서 뺐다.
- **`LegacyDependencyFreezeTest`(동결)**: 애플리케이션 전체에 규칙 5~7을 적용한다.
  - 현재 위반은 `core/core-api/src/test/resources/archunit_store`에 기록되어 있다.
  - 기록에 없는 위반이 생기면 실패한다.
  - 위반을 고치면 다음 실행에서 저장소의 해당 줄이 자동으로 지워진다. 줄어든 저장소를 수정과 함께 커밋한다.
  - 위반 메시지는 클래스 이름이나 도메인 이름만 담는다. 생성자 인자 추가 같은 무관한 변경이 기존 위반을 새 위반으로 바꾸지 않게 하기 위해서다.
  - 지금 남은 위반은 도메인 순환 간선 2개(reservation ↔ payment, 위 "reservation의 경계")뿐이다. 동결 시점부터 PR마다 줄어든 수는 [이전 기록](migration-history.md#archunit-동결-위반의-변화)에 있다.

새 위반을 저장소에 직접 추가해서 테스트를 통과시키지 않는다. 의도적으로 기준선을 다시 잡아야 하면
`archunit.properties`에 `freeze.refreeze=true`를 잠시 두고 한 번 실행한 뒤 되돌리고, 이유를 PR에 남긴다.
테스트는 저장소 루트를 작업 디렉터리로 실행해야 저장소 경로를 찾는다. Gradle로 실행하면 이 조건이 맞춰진다.

### 템플릿과 다르게 가는 부분

2026-12-06에 템플릿 저장소의 파일을 모두 읽어 airbob과 대조하고, 항목마다 템플릿대로 할지 정했다. 2026-12-10에 다시 대조해 찾은 차이 4개도 정했다. 이 절은 지금 코드가 템플릿과 다른 점과 그 이유를 적는다. 항목별 상태(예정·완료·하지 않음·미정)는 [이전 기록](migration-history.md#pr-로드맵)의 "차이" 행에 있다.

- **엔티티를 core-api의 도메인 모델로 유지한다.** 템플릿은 엔티티를 storage 모듈(`storage/db-core`)에 두고, core-api의 도메인 계층은 도메인 레코드를 쓴다. airbob은 엔티티가 상태 전이 로직을 갖고, 결제·예약·재고가 한 트랜잭션의 잠금 순서로 묶여 있어 나누지 않기로 했다(2026-12-09. 검토한 방식과 이유는 [이전 기록의 엔티티 분리 결정](migration-history.md#엔티티-분리-결정)). 그래서 `core-enum`과 `storage/db-core` 모듈이 없고, `BaseEntity`와 데이터소스·JPA 설정은 core-api에 있다.
- **버전은 `gradle/libs.versions.toml`로 관리한다.** `gradle.properties`는 git에 올리지 않는 로컬 JDK 설정 파일이기 때문이다.
- **HTTP 클라이언트는 Feign 대신 기존 RestClient를 유지하고, client 모듈은 HTTP 전송만 맡는다.** 템플릿의 client 모듈은 스스로 Spring 빈과 설정 yml을 갖고 응답을 클라이언트 모델로 바꾼다. airbob은 설정·빈 연결과, 결과를 도메인 결과로 바꾸는 판단(결제 실패 분류 등)을 core-api 어댑터에 둔다.
- **코드 모양은 [코딩 컨벤션](../development/coding-convention.md)을 따른다.** 템플릿의 spring-javaformat 대신 네이버 Java 컨벤션을 Spotless로 강제한다. 템플릿과 달리 Lombok(`@RequiredArgsConstructor`, `@Slf4j`, `@Getter`)을 쓴다.
- **REST Docs 테스트는 웹 계층 컨텍스트에서 쓴다.** 템플릿의 `RestDocsTest`는 `standaloneSetup`으로 컨트롤러 하나만 띄운다. airbob의 `ControllerDocsTest`는 세션 필터·관리자 필터·인자 리졸버·예외 처리를 함께 띄운 컨텍스트(`ControllerTestApplication`)에서 실제 MVC 요청으로 문서를 써서, 모든 API의 공통 오류 표를 확인한다.
- **헬스 확인은 actuator로 한다.** 템플릿의 `HealthController`(`GET /health`) 대신 배포 스크립트와 컨테이너 헬스체크가 `/actuator/health`를 쓰고, readiness 그룹에 재고 준비 같은 애플리케이션 지표를 넣는다. actuator 노출도 템플릿(`prometheus`만)보다 넓지만(oci는 `health, info, prometheus, metrics`), 외부의 `/actuator` 요청은 nginx가 404로 막는다. 템플릿의 비동기 설정(`AsyncConfig`, `AsyncExceptionHandler`)은 `@Async`를 쓰는 곳이 없어 두지 않았다.
- **실행 프로필은 배포 환경을 따른다.** 템플릿의 local(H2)·local-dev·dev·staging·live 대신 dev(로컬 Compose)·oci(운영)다(실험실용 aws 프로필은 2026-12-09 보관 도구 은퇴 때 제거). MySQL 전용 쿼리 때문에 H2 프로필이 맞지 않고, API 문서를 정적 리소스로 제공해 템플릿의 `spring.web.resources.add-mappings: false`도 쓰지 않는다.
- **데이터소스는 Boot 자동 설정(`spring.datasource`)을 쓰고, 템플릿의 풀·드라이버 튜닝 값을 따르지 않는다.** 템플릿의 `socketTimeout` 3초, `connection-timeout` 1.1초 같은 값은 다른 부하를 가정한 것이다. `socketTimeout` 3초면 실행이 3초를 넘어 DB 응답이 없는 갱신·집계 쿼리가 airbob의 트랜잭션 한도(만료·견적 정리 10초)에 닿기 전에 실패한다.
- **로거 수준은 템플릿과 달리 `org.springframework`를 WARN으로 올리지 않는다.** 수준은 `logging.yml`의 프로필별 `logging.level`로 정하고, Tomcat 기동이나 Kafka 파티션 할당 같은 Spring의 INFO 줄을 운영 로그에 남긴다.
- **템플릿대로 하기로 정한 차이는 모두 맞췄다**(2026-12-06·12-10 결정, [이전 기록](migration-history.md#pr-로드맵)의 "완료" 행). 배치 페치 크기(`hibernate.default_batch_fetch_size: 100`)도 템플릿처럼 기본 설정에 두어 `test`를 포함한 모든 프로필에 적용한다. 버전은 템플릿과 같은 Spring Boot 4.1 줄(4.1.3)·Java 25·Jackson 3이고, Gradle은 템플릿의 9.5.1보다 새 9.9.3이다. 로깅은 템플릿처럼 `support/logging`의 프로필별 logback 파일과 OpenTelemetry 스타터를 쓰되, 패턴에 날짜·UTC와 스레드 열을 더했고 트레이스는 내보내지 않는다. Sentry는 아직 정하지 않았다.
- **응답 형식은 템플릿을 따른다.** `ApiResponse{result, data, error}`와 `ErrorMessage{code, message, data}`이고, 템플릿처럼 null인 키도 남긴다([이전 기록](migration-history.md)).
  템플릿과 다른 점은 세 가지다.
  - `ErrorMessage`는 응답 DTO 관례대로 record로 둔다. JSON은 같다.
  - `ResultType`은 `ApiResponse` 안의 중첩 enum이다. 템플릿은 `response` 패키지의 최상위 enum이지만, 이 저장소는 그 패키지의 최상위 클래스 이름을 `*Response`로 정한다([코딩 컨벤션의 이름](../development/coding-convention.md#이름)). JSON은 같다.
  - 템플릿은 `error.data`의 모양을 정하지 않는다. airbob은 필드 오류만 data로 보내고, 입력 검증(C001)과 숙소 게시 검증(A009) 모두 `ErrorField(field, reason)` 목록으로 담는다. 거절한 입력 값은 돌려주지 않는다.
- **예외는 템플릿 모델(`CoreException(ErrorType)`)을 따른다.** `ErrorType`(HTTP 상태, 코드 이름 enum `ErrorCode`, 메시지, `LogLevel`), `CoreException`, `ApiControllerAdvice`가 템플릿 모양이다. 예외를 고르는 규칙은 [코딩 컨벤션의 설계](../development/coding-convention.md#설계)에 있다. `BaseException`을 상속하던 예외 클래스 85개를 이 모델로 합쳤다([이전 기록](migration-history.md)).
  템플릿과 다른 점은 세 가지다.
  - `CoreException`에 원인 예외를 받는 생성자를 하나 더 둔다. 로그가 스택 트레이스를 찍을 때 바꿔 던진 예외의 원인이 함께 보이게 하기 위해서다.
  - `LogLevel`은 HTTP 상태로 정한다. 500은 ERROR(서버 결함, 사람이 바로 봄), 503은 WARN(일시적인 의존성 장애·경합), 4xx는 INFO(클라이언트 오류는 정상 흐름)다. `ErrorCodeContractTest`가 확인한다.
  - INFO는 스택 트레이스 없이 코드와 메시지 한 줄만 남긴다. 템플릿은 모든 레벨에서 남기지만, 예상된 4xx의 스택 트레이스는 원인을 알려 주지 않고 운영 로그만 키운다. WARN은 원인 예외가 있을 때만(ES 장애처럼) 원인까지 스택 트레이스를 남기고, 원인 없는 경합·중단·준비 중 거절(CP012·CP015·R025·R026·P007)은 한 줄만 남긴다. ERROR는 템플릿처럼 언제나 남긴다.
  - 이 로그 정책은 `ApiControllerAdvice`의 공통 `CoreException` 처리기의 것이다. 재고 잠금 경합(R025)은 분류기가 NOWAIT 경합을 확인한 뒤 원인 없이 던져 WARN 한 줄로 남고, 처리기가 `Retry-After: 1`을 붙인다. 숙소 행 경합은 JPA 조회라서 처리기보다 먼저 Hibernate `SqlExceptionHelper`가 같은 경합을 WARN(`3572/HY000`)과 ERROR(DB 메시지)로 남긴다. 예외 통합 전부터 있던 동작이고, 확인된 NOWAIT만 거르는 방법은 로직 검증 트랙에서 다룬다.
  - 필드 오류(A009)는 템플릿의 `CoreException(ErrorType, Object data)`로 `ErrorField(field, reason)` 목록을 넘긴다. 처리기는 템플릿처럼 data를 그대로 응답의 `error.data`에 싣고, 로그 한 줄에도 data를 붙인다.
