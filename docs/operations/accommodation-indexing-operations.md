# Accommodation indexing operations

숙소 검색 문서는 MySQL을 원본으로 삼고, Kafka 레코드는 “이 숙소 UID의 현재 상태를 다시
읽어라”는 wake-up signal로만 사용한다. 숙소·이미지·리뷰·예약의 색인 관련 변경은 모두
[`AccommodationSearchRefreshRequestedV1`](../../core/core-api/src/main/java/kr/kro/airbob/core/domain/search/messaging/event/AccommodationSearchRefreshRequestedV1.java)로
수렴한다.

[`AccommodationSearchRefreshListener`](../../core/core-api/src/main/java/kr/kro/airbob/core/domain/search/messaging/kafka/AccommodationSearchRefreshListener.java)가
이벤트를 받은 뒤
[`AccommodationSearchSnapshotReader`](../../core/core-api/src/main/java/kr/kro/airbob/core/domain/search/AccommodationSearchSnapshotReader.java)로
현재 MySQL snapshot을 읽는다. 현재 `PUBLISHED`면 전체 문서를 저장하고, 게시 중단·삭제·초안이면
`id`와 `status`만 담은 숨김 문서로 덮어쓴다. 검색 질의는 `status = PUBLISHED`만 고르므로 숨김 문서는
결과와 전체 건수에 나오지 않는다. 숙소 행이 없는 UID는 아무것도 쓰지 않는다(`[ES-INDEX] Skipped indexing
of missing accommodation` 경고). 이벤트 생성 당시의 숙소 필드를 payload로 전달하지 않으므로 늦게 도착한
이벤트가 최신 문서를 과거 상태로 되돌리지 않는다.

## 검색 번호

snapshot을 읽은 색인 처리가 쓰기 전에 멈춘 사이 다른 처리가 더 새 상태를 반영하면, 늦게 끝난
처리가 새 문서를 덮거나 지운 문서를 되살릴 수 있다. 이를 막으려고 숙소 UID마다 검색 번호를
MySQL `accommodation_search_version`(V43)에 둔다.

- 검색 갱신을 요청한 트랜잭션이 커밋 직전에 그 숙소의 번호를 하나 올린다. 한 트랜잭션에서 여러
  번 요청해도 번호와 이벤트는 하나씩이고, 되돌려진 트랜잭션은 올리지 않는다. 번호 행은 트랜잭션의
  마지막 잠금이라 숙소 행 잠금과 교착하지 않는다.
- snapshot은 번호와 문서를 한 읽기 전용 트랜잭션에서 읽고, 전체 문서와 숨김 문서 모두 그 번호를
  Elasticsearch 외부 버전(`external_gte`)으로 쓴다. 번호 행이 없는 숙소는 0이다. 더 큰 번호의 문서가
  있으면 쓰지 않고 건너뛴다(`[ES-INDEX] Skipped stale ...` 로그). 같은 번호는 다시 쓴다.
- 게시 중단·삭제도 문서를 지우지 않고 숨김 문서로 덮어쓴다. 지우면 삭제 기록이 `index.gc_deletes`(기본
  60초) 동안만 남아, snapshot을 읽고 60초보다 늦게 끝난 옛 저장이 지운 문서를 되살릴 수 있기 때문이다.
  숨김 문서는 번호를 계속 들고 있어 늦은 옛 저장을 시간과 관계없이 막는다.
- V43 이전 바이너리가 쓴 문서는 Elasticsearch 내부 버전을 갖고 있어 새 번호(0부터)보다 클 수
  있다. V43을 배포한 뒤에는 아래 전체 재색인으로 새 version index를 만들어야 이벤트 색인이
  다시 반영된다. Logstash도 이벤트 색인과 같은 번호로 쓴다.
- V43 뒤 이전 바이너리가 돌면, 그 바이너리는 Elasticsearch 내부 버전으로 써서 쓸 때마다 문서 버전을
  하나씩 올리므로 문서 버전이 번호보다 높아질 수 있다. 그러면 새 바이너리로 돌아온 뒤 그 숙소의
  이벤트 색인이 건너뛰어질 수 있으므로 전체 재색인을 다시 한다.
- OCI 배포에는 아직 재색인 경로가 없다. 재색인 스크립트는 배포 디렉터리로 동기화되지만, 그 스크립트가
  읽는 매핑 파일(`accommodations-index.json`)은 동기화 대상이 아니고 Elasticsearch 포트는 호스트에
  열려 있지 않다. 그래서 V43은 운영 데이터 재적재 때 검색 인덱스를 새로 만들면서 함께 배포하고, 그
  전에 기존 인덱스를 둔 채 V43만 배포하지 않는다. 문서에 `checkInTime`을 더한 mapping도 기존 인덱스에
  쓸 수 없어 같은 재적재 때 함께 배포한다. OCI 재색인 경로는 재적재 작업에서 마련한다.

## Kafka topics

topic 자동 생성은 운영에서 꺼져 있다. 배포 bootstrap이 다음 세 topic을 같은 partition
수로 생성했는지 확인한다.

- `ACCOMMODATION_INDEX.events`
- `ACCOMMODATION_INDEX.events.RETRY`
- `ACCOMMODATION_INDEX.events.DLT`

기본값은 총 4회 시도, 시도 간격 30초다.
`ACCOMMODATION_INDEXING_KAFKA_ATTEMPTS`와
`ACCOMMODATION_INDEXING_KAFKA_BACKOFF_MS`로 조정할 수 있다. retry/DLT publisher는
원본의 framework retry header를 정리해 header가 무한히 누적되지 않게 한다.

## Alias bootstrap과 listener readiness

애플리케이션은 concrete index `accommodations`를 직접 쓰지 않는다. 시작 시
[`ElasticsearchAccommodationIndexAliasBootstrap`](../../core/core-api/src/main/java/kr/kro/airbob/core/domain/search/infrastructure/elasticsearch/ElasticsearchAccommodationIndexAliasBootstrap.java)이
다음을 확인한다.

1. `accommodations` alias가 정확히 하나의 `accommodations-v*` index를 가리킨다.
2. 그 alias target이 write index다.
3. alias가 없으면 canonical mapping으로 `accommodations-vbootstrap`과 write alias를 함께
   만든다.
4. 같은 이름의 concrete index나 불완전한 bootstrap index가 있으면 자동으로 덮지 않고
   기동을 실패시킨다.

alias readiness가 확보된 뒤에만 색인 listener가 자동 시작된다. readiness 실패를
consumer lag 문제로 오해하지 말고 alias/index 상태를 먼저 복구한다.

## Full reindex

전체 MySQL projection을 다시 적재할 때 Logstash를 live alias에 직접 연결하지 않는다.
색인 listener를 중지하고 canonical mapping의 새 version index를 채운 뒤 검증하고 alias를
원자 전환한다. 전체 절차는 [`logstash-reindex.md`](logstash-reindex.md)를 따른다.

one-shot Logstash 컨테이너에는 기본 3,600초 runtime watchdog이 있다. timeout이나 비정상
exit이면 해당 실행 컨테이너만 정리하고 alias 전환 전에 중단한다. 실패한 대상 index는
자동 삭제하지 않으므로 원인 확인 전에 alias를 수동 전환하거나 index를 삭제하지 않는다.

alias 전환 뒤 listener를 재개하고 `ACCOMMODATION_INDEX.events` consumer lag가 0으로
돌아올 때까지 기다린다. 마지막으로 대표 문서를 MySQL snapshot과 비교한다.

## DLT response

DLT handler는 원인 사건과 별도의 새 트랜잭션에서 durable operator alert를 outbox에
저장하고, 그 commit이 성공한 뒤 DLT record를 ACK한다. 저장이 실패하면 ACK하지 않고
`MESSAGING_KAFKA_DLT_INCIDENT_RETRY_INTERVAL_MS`(기본 30초, poll 대기 시간 단위로 늘어남)가 지난 뒤 같은
record를 다시 처리한다. 기다리는 동안 색인 DLT listener의 모든 partition이 멈추고, 같은 partition의 뒤
record는 실패한 record가 저장될 때까지 기다린다. 되풀이는 record가 DLT에 남아 있는 동안(브로커 기본 보관
기간 7일, 실패가 시작된 때가 아니라 record 시각 기준)만이다. 자세한 동작은 [운영자 알림 운영](operator-alert-operations.md)의 "원인 사건 DLT의 알림
저장"에 있다. 알림에는 가능한 경우 숙소 UID와 원본 topic/partition/offset만
포함한다. 원본 좌표 헤더 셋 중 하나라도 없거나 원본 topic이 색인 topic이 아니면 DLT record 자신의
좌표를 쓴다. payload, exception message, retry header는 알림에 복사하지 않는다.

DLT에서 색인 이벤트를 자동 재발행하지 않는 이유는 장애가 해결되기 전 retry loop를 다시
만들지 않기 위해서다.

1. Elasticsearch alias/readiness와 MySQL 연결 상태를 확인한다.
2. 원본 좌표로 incident를 찾고, UID가 안전하게 식별되면 MySQL의 현재 숙소 상태를
   확인한다.
3. 원인을 해결한다.
4. DLT value/header를 main topic에 복사하지 않는다. 애플리케이션의 canonical publisher를
   통해 해당 UID의 **새** refresh V1을 만들거나 승인된 전체 reindex를 수행한다.
5. 현재 MySQL snapshot과 Elasticsearch 문서가 일치하는지 확인한다.

poison DLT는 숙소 UID가 없을 수 있다. 이때 임의 payload를 복원하거나 추측하지 않고 원본
좌표와 upstream 변경 이력으로 대상을 확인한다. DLT topic과 consumer offset은 조사 증거를
보존할 때까지 삭제하지 않는다.

## Search outage behavior

Elasticsearch 연결 실패나 오류 응답은 “검색 결과 없음”이 아니다. 검색 API는 `SE001`과
HTTP 503을 반환한다. 클라이언트는 이를 빈 검색 결과로 캐시하지 않고 재시도 가능한 장애로
취급한다.

검색 조회는 전용 클라이언트를 쓴다. 연결 풀에서 2초 안에 연결을 얻지 못하거나 호출이 10초를
넘겨도 `SE001`과 HTTP 503을 반환한다. 그래서 Elasticsearch가 정상이어도 검색 요청이 몰려 풀이
차면 `SE001`이 늘 수 있다. `SE001`이 늘면 Elasticsearch 상태와 함께 검색 요청량도 확인한다.

## Thumbnail projection

게시된 숙소의 썸네일이 업로드·삭제되면 이미지 변경과 같은 MySQL 트랜잭션에 단일 refresh
outbox 이벤트를 저장한다. 초안·미게시 숙소는 다시 게시할 때 전체 document refresh가
생기므로 이미지 변경 시 별도 색인 이벤트를 만들지 않는다.
