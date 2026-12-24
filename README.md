# Airbob

## 프로젝트 소개

숙소 검색·예약·위시리스트·리뷰 기능을 제공하는 숙박 예약 플랫폼입니다.

2025년 6~7월 3인 팀으로 개발했으며, 프로젝트 종료 후에는 개인적으로
학습한 내용을 적용하고 다양한 트래픽·장애 상황을 재현하며
성능 병목과 정합성 문제를 분석하고 개선했습니다.

- **팀 개발:** 숙소 후기·위시리스트·최근 본 숙소 기능 개발
- **개인 고도화:** 숙소 상세 조회 캐시·쿠폰 발급·쿼리 최적화·인프라 개선

Java · Spring Boot · JPA · QueryDSL · MySQL · Redis


Website: [Airbob](https://www.airbob.cloud/) <br>
API 문서: [Airbob API](https://api.airbob.cloud/docs/index.html) <br>

<details>
<summary>체험 계정</summary>

- GUEST:
    - 이메일: demo@airbob.test
    - 비밀번호: airbobdemo213
- HOST:
    - 이메일: host@airbob.test
    - 비밀번호: airbobhost213
</details>

<details>
<summary>주요 도시 검색 결과</summary>
    
- [코펜하겐](https://www.airbob.cloud/search?destination=Copenhagen)
- [바르셀로나](https://www.airbob.cloud/search?destination=Barcelona)
- [토론토](https://www.airbob.cloud/search?destination=Toronto)

    
</details>
    
## 주요 개선 성과 요약
아래는 별도 실험의 결과입니다. 측정 환경·부하·집계 방식은 항목별 상세 문서에 기록했습니다.

| 개선 항목 | 개선 전 → 후 | 측정 조건 |
|---|---|---|
| [숙소 상세 캐시](docs/performance/cache.md) | 처리량 **1,100 → 5,000 RPS** | 앱 1대, 숙소 20개 반복 조회 |
| [캐시 동시 미스 대응](docs/performance/cache.md) | DB 로딩 **300 → 1회** | 앱 2대, 같은 숙소에 300건 버스트 |
| [Redis 장애 시 요청 병합](docs/performance/cache.md) | DB 로딩 **300 → 19회** | 앱 1대, 같은 숙소에 300건 버스트 |
| [쿠폰 발급 경합 완화](docs/performance/coupon.md) | 처리 가능 부하 **125 → 500** RPS | 앱 1대, 각 부하에서 120초씩 3회 |
| [최근 본 숙소 N+1 제거](docs/performance/recently-viewed.md) | SELECT **103 → 3회**, p95 **83.82 → 21.06ms** | 숙소 100개·원본 리뷰 집계 유지·20 RPS |
| [위시리스트 벌크 삭제](docs/performance/bulk-write.md) | DELETE **1,000 → 1회** | 위시리스트에 담긴 숙소 1,000개 삭제 |
| [리뷰 집계 요약 테이블](docs/performance/review-summary.md) | p95 **18.42 → 11.03ms** | 위시리스트 숙소 50개, 20 RPS, 3회 중앙값 |
| [ALB·ASG 자동 확장](docs/performance/asg.md) | p95 **803 → 7ms** | 6,000 RPS·15분, 앱 1대 고정 대비 2→4대 확장, 각 1회 |

최근 본 숙소의 N+1 행은 원본 리뷰 집계를 유지한 비교입니다. 현재 운영 API는 리뷰 요약까지 적용해 유효 숙소 1~100개에서 SELECT 2회를 사용합니다.

DB 로딩은 숙소 상세 데이터를 읽는 로더의 실행 횟수이며, 로딩 한 번에 여러 SQL이 실행될 수 있습니다.

## 목차

- [시스템 아키텍처](#시스템-아키텍처)
- [숙소 상세 캐시](#숙소-상세-캐시)
- [쿠폰 동시 발급](#쿠폰-동시-발급)
- [쿼리 관측과 리뷰 집계](#쿼리-관측과-리뷰-집계)
- [ALB·ASG 자동 확장](#albasg-자동-확장)

## 시스템 아키텍처

### 서비스 구성

![Airbob 서비스 구성도](https://github.com/user-attachments/assets/5403df04-380b-4ec4-874e-c4e6c6176a16)

### 인프라 구성

애플리케이션 서버는 **c6i.large**(2 vCPU, 4 GiB)를 사용했습니다. CPU 크레딧을 사용하지 않는 인스턴스를 선택해, 장시간 부하에서도 크레딧 소진에 따른 성능 제한 없이 캐시·쿼리 개선과 Scale-Out에 따른 처리량·응답 시간 변화를 비교하고자 했습니다.

![AWS 인프라 구성도 · AZ 분산 배치안](https://github.com/user-attachments/assets/afde963c-b9ff-4ba5-a7bc-b33818ac7b4d)
> AWS 프리티어 크레딧 소진 이후에는 OCI에서 Docker Compose로 서비스를 운영하고 있습니다.  
> 성능 실험에 쓴 AWS 환경 구성 도구는 측정을 마친 뒤 저장소에서 정리하고 보관 태그(`archive/aws-lab-20261209`)로 남겼습니다.

### ERD

![Airbob ERD](https://github.com/user-attachments/assets/f72c32f1-82a2-47ba-93e4-524f5e78d0ef)

> 가독성을 위해 이력(history) 테이블은 생략했습니다.

## 기술적 의사결정

### 숙소 상세 캐시

캐시를 적용하면 반복 조회의 DB 비용은 줄어들지만, 캐시가 비어 있을 때 같은 숙소로 요청이 몰리거나, Redis 장애로 요청이 DB에 우회하면 중복 조회가 다시 발생합니다.

| 상황 | 조정 방법 | 적용 범위 |
|---|---|---|
| Redis 정상 · 캐시 미스 | 숙소별 분산 락을 획득한 뒤 캐시 재확인 | 여러 앱 인스턴스의 캐시 로딩 |
| Redis 조회 실패 · 락 획득 실패 | 같은 숙소의 진행 중인 조회 결과를 `CompletableFuture`로 공유 | 같은 JVM 안의 DB 우회 조회 |
| DB 조회 중 데이터 변경 | 조회 시작 시 발급한 permit이 유효할 때만 캐시 저장 | 무효화 이전 조회의 뒤늦은 캐시 쓰기 |

락을 얻은 요청도 캐시를 다시 확인합니다. 기다리는 동안 앞선 요청이 값을 채웠다면 DB 조회를 생략할 수 있기 때문입니다. 락 대기 시간 초과 시에도 캐시를 한 번 더 확인한 뒤 우회 여부를 결정합니다.

Redis를 사용할 수 없는 경로에서는 [같은 JVM 안의 요청을 병합](core/core-api/src/main/java/kr/kro/airbob/core/domain/accommodation/cache/AccommodationDetailLocalLoadCoordinator.java)합니다. 서로 다른 앱의 조회까지 합칠 수는 없으며, 선행 조회 대기가 설정된 상한을 넘으면 해당 요청은 독립적으로 DB를 조회합니다. 이 경로는 캐시에 결과를 쓰지 않습니다.

#### 캐시를 삭제한 뒤에도 예전 값이 돌아올 수 있다

조회 A가 DB에서 예전 데이터를 읽고 캐시 저장 직전에 멈췄다고 가정합니다. 그사이 변경 B가 DB를 수정하고 캐시를 삭제해도, A가 뒤늦게 예전 값을 저장하면 다음 요청부터 다시 오래된 데이터를 읽게 됩니다.

이를 막기 위해 DB 조회 전에 고유한 쓰기 허가인 `permit`을 Redis에 기록합니다. 무효화는 캐시와 permit을 함께 삭제하고, 조회 결과 저장은 permit 비교와 쓰기를 하나의 Lua 연산으로 수행합니다.

```mermaid
sequenceDiagram
    participant A as 조회 A
    participant R as 상세 캐시 Redis
    participant DB as MySQL
    participant B as 변경 B

    A->>R: 캐시 미스 확인 · permit P 등록
    A->>DB: 숙소 상세 조회
    DB-->>A: 변경 전 데이터
    Note over A: 캐시 저장 직전 지연

    B->>DB: 업무 데이터 변경 · COMMIT
    B->>R: after-commit 무효화
    Note over R: Lua로 캐시와 permit을 함께 삭제

    A->>R: permit P가 일치하면 결과 저장
    R-->>A: permit이 사라졌으므로 저장 거부
```

permit 비교와 저장을 별도 요청으로 나누면 그 사이에 무효화가 끼어들 수 있어 [하나의 Lua 연산](core/core-api/src/main/java/kr/kro/airbob/core/domain/accommodation/cache/AccommodationDetailRedisStore.java)으로 처리합니다. 무효화보다 늦게 끝난 조회가 캐시를 다시 채우지 못하는지는 [경합 테스트](core/core-api/src/test/java/kr/kro/airbob/domain/accommodation/cache/AccommodationDetailCacheInvalidationRaceIntegrationTest.java)로 확인합니다. 이미 시작한 조회에는 이전 데이터가 반환될 수 있지만, 그 결과가 캐시에 남아 후속 요청에 반복 제공되는 것을 막습니다.

### 쿠폰 동시 발급

발급 요청이 한꺼번에 몰릴 때 응답이 MySQL 커밋을 기다리지 않도록, 쿠폰 전용 Redis가 발급을 확정하고 Kafka와 MySQL은 확정된 결과를 저장만 합니다.

처음에는 조건부 UPDATE로 쿠폰 행 하나의 카운터를 늘렸습니다. 같은 쿠폰의 모든 요청이 그 행의 잠금을 커밋까지 기다렸습니다. 다음에는 수량만큼 재고 행을 미리 만들고 `SKIP LOCKED`로 잠기지 않은 행을 가져가게 했습니다. 카운터 경합은 사라졌고, 같은 AWS 환경의 앱 1대에서 통과한 지속 부하가 125 RPS에서 500 RPS로 늘었습니다. 하지만 초당 1,000건을 5초 동안 보낸 시험은 통과하지 못했습니다. 예정한 요청을 다 보내지 못했고, 도달한 요청의 p95도 2.1초였습니다. 응답이 여전히 커밋을 기다리고, 커넥션 풀도 예약·결제와 함께 쓰는 구조였습니다.

```mermaid
flowchart LR
    Client["회원"] -->|"발급 요청"| App["앱"]
    App -->|"1. 판정과 확정"| Redis[("쿠폰 전용 Redis")]
    App -->|"2. 확정된 발급 발행"| Kafka[["Kafka"]]
    App -->|"3. 201"| Client
    Kafka -->|"최대 500건씩"| Consumer["저장 소비자"]
    Consumer -->|"한 트랜잭션"| MySQL[("MySQL")]
    Consumer -->|"저장됨 표시"| Redis
```

- [Lua 스크립트](core/core-api/src/main/java/kr/kro/airbob/core/domain/coupon/redis/CouponIssuanceScripts.java) 하나가 발급 기간, 중복, 매진을 판정하고 발급 번호, 회원 기록, 저장 대기를 함께 씁니다. 매진과 중복은 MySQL에 닿지 않습니다.
- [발급 서비스](core/core-api/src/main/java/kr/kro/airbob/core/domain/coupon/CouponIssueService.java)는 Kafka가 메시지를 받은 뒤에 201로 답합니다. 저장되기 전에 앱이나 Redis, Kafka 하나가 죽어도 저장 대기나 메시지가 남아 이어서 저장합니다.
- MySQL은 회원·쿠폰 유니크 제약과 캠페인별 발급 번호 유니크 제약으로 중복과 초과를 마지막으로 막습니다. 저장할 수 없는 발급은 버리지 않고 격리해 관리자가 처리합니다.

#### 실패와 "모름"을 구분하기

Redis에 요청을 보낸 뒤 연결이 끊기면 발급됐는지 알 수 없습니다. 이를 실패로 답하면, 실패했다고 들은 회원에게 쿠폰이 들어옵니다.

1. 보내기 전에 끊겼거나 Redis가 오류로 답했으면 발급되지 않은 것이 분명하므로 `CP012`로 답합니다.
2. 2초 안에 결과를 알 수 없으면 `CP015`로 답합니다. 늦게 확정된 발급도 이어서 발행합니다.
3. 저장이 30초 넘게 밀리면 새 발급을 멈춥니다. 결과를 모르는 발급이 쌓이는 것을 막기 위해서입니다.

총수량을 넘는 동시 요청과 같은 회원의 동시 요청은 [발급 API 테스트](core/core-api/src/test/java/kr/kro/airbob/core/api/controller/v1/coupon/CouponIssueApiIntegrationTest.java)에서, Redis가 멈추거나 늦게 답하는 경우와 Kafka 발행이 실패하는 경우는 [장애 테스트](core/core-api/src/test/java/kr/kro/airbob/core/api/controller/v1/coupon/CouponIssueOutageApiIntegrationTest.java)에서 확인합니다. Redis는 실제 컨테이너를 멈추고, Kafka 실패는 발행 결과를 바꿔 재현합니다.

Redis 한 대와 확정된 뒤 저장까지의 지연을 운영해야 하고, Redis가 기록을 통째로 잃으면 관리자가 재건할 때까지 발급이 멈춥니다. 위 수치는 이전 두 구조의 [측정 결과](docs/performance/coupon.md)이며, 새 구조는 아직 측정하지 않았습니다. 선택 이유는 [ADR 0001](docs/adr/0001-coupon-issuance-redis-kafka.md)에 있습니다.

### 쿼리 관측과 리뷰 집계

HTTP 요청 단위로 Hibernate SQL 발생 횟수를 집계하고 응답 시간과 함께 관측했습니다. 최근 본 숙소의 주소 접근에 따른 추가 SELECT는 DTO 프로젝션과 JOIN으로, 위시리스트 삭제의 개별 DELETE는 벌크 삭제로 줄였습니다.

리뷰 집계는 다른 종류의 문제였습니다. 이미 여러 숙소의 리뷰를 묶어 한 번에 조회해도, 매 요청마다 원본 리뷰를 읽고 COUNT·AVG를 계산하는 비용이 남았습니다. 이 경우에는 쿼리 횟수와 함께 실행 시간·읽은 행 수를 봐야 했습니다.

```mermaid
flowchart LR
    subgraph Before["원본 리뷰를 매번 집계"]
        direction TB
        BQ["목록 조회 요청"] --> BR[("원본 리뷰")]
        BR --> BA["숙소별 COUNT · AVG"]
        BA --> BO["목록 응답"]
    end
    subgraph After["변경 시 요약 갱신 · 조회 시 JOIN"]
        direction TB
        Change["리뷰 생성 · 수정 · 삭제"] --> TX["같은 DB 트랜잭션"]
        TX --> AR[("원본 리뷰 변경")]
        TX --> Summary[("숙소별 리뷰 요약 증분 갱신")]
        AQ["목록 조회 요청"] --> Join["숙소 + 요약 JOIN"]
        Summary --> Join
        Join --> AO["목록 응답"]
    end
    Before -->|"집계 시점 변경"| After
```

요약 테이블에 리뷰 수·평점 합계·평균을 유지하고, [리뷰 변경과 요약 갱신](core/core-api/src/main/java/kr/kro/airbob/core/domain/accommodation/repository/AccommodationReviewSummaryRepository.java)을 같은 트랜잭션에서 처리합니다. 반복 읽기의 계산은 줄어들지만, 리뷰를 쓸 때 요약 갱신 비용이 추가되고 같은 숙소의 요약 행에서 경합이 생길 수 있습니다.

위시리스트 숙소 50개·20 RPS의 AWS 비교에서 3회 p95 중앙값은 **18.42ms → 11.03ms**였습니다. 최근 본 숙소의 N+1 제거와 리뷰 요약 적용은 각각 따로 측정했습니다. 

요청별 SQL 계측은 Hibernate를 거치는 범위입니다. 직접 JDBC나 백그라운드 작업은 이 지표에 포함되지 않으므로 필요한 실험에서는 MySQL 실행계획과 statement digest를 함께 확인합니다.

### ALB·ASG 자동 확장

AWS 실험 환경에서는 CPU 목표 50%로 앱을 1~4대 자동 확장·축소했습니다. 증설된 앱이 요청을 받기 시작한 직후 CPU와 응답 지연이 높아지는 구간을 관측해, ALB Slow Start 120초로 신규 앱의 요청 비중을 점진적으로 늘렸습니다.

```mermaid
flowchart LR
    Load["k6 부하 발생기"] --> ALB["ALB"]
    ALB --> Existing["기존 앱"]
    ALB -->|"Slow Start 120초"| New["신규 앱"]
    Existing --> Metrics["CPU 관측"]
    New --> Metrics
    Metrics --> Policy["ASG<br/>목표 CPU 50% · 앱 1~4대"]
    Policy -.->|"앱 수 조절"| Existing
    Policy -.->|"앱 증설"| New
```

ASG는 필요한 앱 수를 조절하고, Slow Start는 새로 등록된 앱에 요청이 배분되는 속도를 조절합니다.

| 같은 부하 단계의 비교 | CPU 50% 정책 | CPU 50% + Slow Start 120초 |
|---|---:|---:|
| 증가 구간 p95 | 1,400ms | 155ms |
| 증가 구간 완료 RPS | 3,401.3 | 3,499.7 |
| 전체 60분 미시작 요청 | 68,487건 | 0건 |

앱 1대 고정 구성과 최종 구성의 동일한 6,000 RPS·15분 피크 구간을 비교하면 p95는 **803ms → 7ms**, 완료 처리량은 **5,727.3 → 6,000.0 RPS**였습니다. 최종 구성은 해당 구간에 2대에서 4대로 확장했으며, 유입 감소 후에는 다시 1대로 돌아왔습니다.

각 구성은 1회 실행했고, 추가 앱이 준비된 시점과 실제 앱 수에도 차이가 있었습니다. 미시작 요청은 p95에 포함되지 않으므로 응답 시간과 완료 처리량, 앱 수를 함께 비교했습니다. 

