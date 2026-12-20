# Logstash Accommodation Reindex

`accommodations`는 물리 인덱스가 아니라 애플리케이션이 읽고 쓰는 alias다. 재색인은
`accommodations-vYYYYMMDDhhmmss` 버전 인덱스를 별도로 채운 뒤 alias를 원자 전환한다.
검색 요청은 작업 내내 기존 인덱스를 사용한다.

## Safety Contract

- 모든 애플리케이션 인스턴스에서 숙소 색인 consumer를 먼저 중지한다.
- consumer offset은 유지하며 `ACCOMMODATION_INDEX.events`의 refresh 이벤트를 Kafka에 쌓아 둔다. 중지한
  시점의 offset을 기록해 두면 되돌릴 때 그 뒤 변경을 다시 반영할 수 있다(아래 Rollback).
- Logstash는 `LOGSTASH_TARGET_INDEX`가 없으면 시작되지 않으며 live alias에 직접 쓰지 않는다.
- Logstash는 게시 상태와 관계없이 모든 숙소를 ID 순으로 읽는다. 게시 숙소는 전체 문서, 나머지는 `id`와
  `status`만 담은 숨김 문서로 쓴다. 숙소 행은 지워지지 않으므로 페이지를 나눠 읽는 사이 기존 숙소를
  건너뛰지 않는다.
- 시작 전 MySQL의 숙소 UID가 하나라도 새 인덱스에 없거나, 새 인덱스에 끝난 뒤 MySQL에 없는 UID가 있으면
  alias를 변경하지 않는다. 재색인 도중 새로 생긴 숙소는 새 인덱스에 없어도 된다. 새 숙소는 초안이라 평소에도
  검색 문서가 없고(생성은 검색 갱신 이벤트를 남기지 않음), 게시하면 그 이벤트가 색인한다.
- 재색인 도중 다른 작업이 alias를 바꾸면 현재 작업은 alias를 변경하지 않는다.
- Logstash는 분리 실행한 단일 컨테이너 ID로만 추적한다. 제한 시간을 넘기면 그 컨테이너만
  중지·제거하고 alias를 변경하지 않는다.
- alias 전환 요청 전까지 실패하면 기존 alias와 인덱스를 유지한다. 실패한 새 인덱스도 조사 전에는 삭제하지 않는다.
- 전환 후 consumer를 재개하면 쌓인 이벤트가 MySQL 최신 상태로 새 인덱스를 보정한다. Logstash는 각 숙소를
  같은 문장에서 읽은 검색 번호(번호 행이 없으면 0)를 외부 버전(`external_gte`)으로 쓴다. 읽은 뒤 바뀐 숙소는
  이벤트의 번호가 더 커서 덮어쓰고, 숨김 문서의 번호도 그대로 이어진다
  ([`accommodation-indexing-operations.md`](accommodation-indexing-operations.md)의 검색 번호).

검색은 중단되지 않지만 consumer를 멈춘 동안에는 기존 검색 결과가 일시적으로 오래될 수 있다.

## Prerequisites

실행 호스트에 `bash`, `curl`, `jq`, Docker Compose가 필요하다. MySQL volume이 이미
생성되어 있다면 Logstash 전용 읽기 계정을 만든다.

```sql
CREATE USER IF NOT EXISTS 'logstash'@'%' IDENTIFIED BY 'logstash';
GRANT SELECT ON airbobdb.* TO 'logstash'@'%';
FLUSH PRIVILEGES;
```

`docker/mysql/init`으로 새 MySQL을 초기화하면 계정이 자동 생성된다.

## One-time Alias Bootstrap

애플리케이션은 `accommodations` 물리 인덱스를 자동 생성하지 않는다. Elasticsearch의
`action.auto_create_index` 역시 꺼져 있다. 인덱스와 alias가 모두 없으면 애플리케이션
bootstrap이 canonical mapping으로 빈 `accommodations-vbootstrap` 인덱스와 write alias를
원자적으로 생성한다. consumer는 alias가 하나의 version index를 가리키고
`is_write_index: true`인지 검증된 뒤에만 시작한다. 애플리케이션을 먼저 기동하지
않은 새 환경에서는 재색인 스크립트가 첫 버전 인덱스와 alias를 생성할 수 있다.

이전 버전이 만든 `accommodations` 물리 인덱스가 있으면 스크립트는 데이터를 삭제하지
않고 중단한다. 현재 환경처럼 데이터 적재 전인 경우에만 문서 건수가 0인지 확인한 후
물리 인덱스를 한 번 제거하고 bootstrap한다.

```bash
curl 'http://localhost:9200/accommodations/_count?pretty'
curl -X DELETE 'http://localhost:9200/accommodations'
```

데이터가 있는 legacy 물리 인덱스는 위 명령으로 삭제하지 말고 별도 보존·전환 계획을
세워야 한다.

## Local Reindex

1. MySQL과 Elasticsearch를 시작한다.

```bash
docker compose up -d mysql elasticsearch
```

2. 모든 애플리케이션 인스턴스를 다음 설정으로 기동해 숙소 색인 consumer만 멈춘다.

```text
ACCOMMODATION_INDEXING_AUTO_STARTUP=false
```

3. 되돌릴 때를 위해 색인 consumer 그룹(본 topic과 재시도 topic)이 재개하면 읽기 시작할 offset을 모든
   파티션에 대해 파일로 남긴다. consumer는 레코드를 처리할 때만 커밋하므로 처리한 이벤트가 없는 파티션에는
   커밋이 없고, 그런 파티션은 재개 때 가장 앞 offset부터 읽는다(`auto-offset-reset: earliest`). 커밋한
   offset만 남기면 그 파티션은 되돌릴 때 빠진다.

```bash
# 배포에서 ACCOMMODATION_INDEXING_GROUP을 바꿨으면 그 이름
INDEXING_GROUP=accommodation-indexing-group

consumer_groups() {
  docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 "$@"
}

# 커밋한 파티션은 커밋 offset, 커밋이 없는 파티션은 가장 앞 offset
save_offsets() {
  local group="$1" topic="$2"
  consumer_groups --group "$group" --reset-offsets --all-topics \
    --to-current --dry-run --export > "committed-$group.csv"
  consumer_groups --group "$group" --reset-offsets --topic "$topic" \
    --to-earliest --dry-run --export > "earliest-$group.csv"
  awk -F, 'NF != 3 { next }
    FILENAME == ARGV[1] { committed[$1 FS $2] = $3; next }
    { key = $1 FS $2; print key FS ((key in committed) ? committed[key] : $3) }' \
    "committed-$group.csv" "earliest-$group.csv" > "reindex-offsets-$group.csv"
}

save_offsets "$INDEXING_GROUP" ACCOMMODATION_INDEX.events
save_offsets "$INDEXING_GROUP.RETRY" ACCOMMODATION_INDEX.events.RETRY
```

   두 파일에 topic의 모든 파티션이 한 줄씩 있는지 확인한다. consumer가 아직 돌고 있으면 명령이 그룹이 비활성이
   아니라며 실패한다.

4. 중지 상태를 확인한 운영자가 안전 확인 변수를 지정해 재색인한다.

```bash
CONFIRM_INDEXING_CONSUMER_PAUSED=true \
./scripts/reindex-accommodations.sh
```

5. 출력된 alias와 문서 수를 확인한 뒤 `ACCOMMODATION_INDEXING_AUTO_STARTUP=true`로
   모든 인스턴스의 consumer를 재개한다. 색인 consumer 그룹(`INDEXING_GROUP`) lag가 0으로
   돌아오는지 확인한다.

## OCI Reindex

지금의 OCI 배포 디렉터리에는 스크립트가 읽는 매핑 파일이 없고 Elasticsearch 포트가 호스트에 열려 있지
않아, 아래 명령은 그대로 실행되지 않는다. 이 경로는 운영 데이터 재적재 작업에서 마련한다
([검색 번호](accommodation-indexing-operations.md#검색-번호)).

동일한 순서로 consumer를 중지하고 offset을 남긴 후 OCI Compose 파일을 지정한다. offset 기록은
`COMPOSE_FILE=docker-compose.oci.yml`을 export한 셸에서 실행한다(`docker compose`가 이 변수를 읽는다).

```bash
COMPOSE_FILE=docker-compose.oci.yml \
CONFIRM_INDEXING_CONSUMER_PAUSED=true \
LOGSTASH_JDBC_USER=logstash \
LOGSTASH_JDBC_PASSWORD='...' \
./scripts/reindex-accommodations.sh
```

Elasticsearch 보안이 활성화된 환경에서는 다음 변수도 함께 지정한다.

```text
ELASTICSEARCH_URL=https://...
ELASTICSEARCH_USERNAME=...
ELASTICSEARCH_PASSWORD=...
```

## Attested External MySQL Reindex

데이터셋 스냅샷을 만들 때는 schema-4 증명을 만든 쓰기 없는 MySQL 서버를 그대로 색인해야 한다.
`MYSQL_SOURCE_MODE=external`이면 호스트에서 읽는 숙소 UID 목록이 그 호스트와 포트를 쓰고, 일회용 Logstash
컨테이너는 컨테이너에서 닿는 JDBC URL을 명시해 쓴다. Compose의 `mysql` 서비스는 시작하거나 조회하지 않는다.
이 방식은 검토한 Airbob 커밋도 요구하며, 재색인 스크립트·파이프라인·JDBC 드라이버·Logstash·Compose·매핑
입력이 그 커밋과 다르면 거절한다.

Docker Desktop에서는 호스트에 공개한 MySQL 포트에 컨테이너가 `host.docker.internal`로 닿는다. MySQL에
쓰는 모든 것을 멈춘 채 증명과 같은 읽기 전용 계정을 쓴다.

```bash
export MYSQL_SOURCE_MODE=external
export MYSQL_HOST=127.0.0.1
export MYSQL_PORT=3307
export REINDEX_SOURCE_COMMIT=<reviewed-full-airbob-commit>
export LOGSTASH_JDBC_URL='jdbc:mysql://host.docker.internal:3307/airbobdb?serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true'
export LOGSTASH_JDBC_USER=airbob_attestor
read -rs LOGSTASH_JDBC_PASSWORD
export LOGSTASH_JDBC_PASSWORD

CONFIRM_INDEXING_CONSUMER_PAUSED=true \
CONFIRM_MYSQL_SOURCE_QUIESCED=true \
  ./scripts/reindex-accommodations.sh

unset LOGSTASH_JDBC_PASSWORD
```

`REINDEX_SOURCE_COMMIT`는 고른 불변 인프라 이미지 릴리스의 `gitCommit`이다. 스크립트는 그 커밋이 `HEAD`인지,
내용을 만드는 재색인 입력이 모두 그 커밋과 같은지 확인한다. Linux Docker 엔진도 호스트에 공개한 MySQL 포트에
설정한 JDBC 호스트 이름으로 닿아야 하며, Compose 서비스가 표준 `host-gateway` 매핑을 준다.

Elasticsearch API의 기본 연결 제한은 5초, 요청 전체 제한은 30초다.
`ELASTICSEARCH_CONNECT_TIMEOUT_SECONDS`와 `ELASTICSEARCH_MAX_TIME_SECONDS`로 조정할 수 있다.

Logstash 적재 제한 시간은 기본 3,600초이고 상태 확인 간격은 기본 2초다. 데이터 규모와
평상시 적재 시간을 기준으로 아래 값을 조정할 수 있다.

```text
LOGSTASH_MAX_RUNTIME_SECONDS=3600
LOGSTASH_POLL_INTERVAL_SECONDS=2
```

스크립트는 `docker compose run --no-deps -d`가 반환한 컨테이너 ID를 검증한 뒤 그 ID만
`inspect`, `logs`, `stop`, `rm` 대상으로 사용한다. Logstash가 제한 시간을 넘기거나
0이 아닌 코드로 종료되면 로그를 출력하고 비정상 종료한다. 이때 alias는 기존 인덱스를
계속 가리키며 실패한 버전 인덱스는 원인 조사와 재실행을 위해 보존된다. 스크립트를
중단해도 종료 trap은 캡처한 컨테이너만 제거하며 다른 Compose 컨테이너를 중지하지 않는다.

## Verification

```bash
curl 'http://localhost:9200/_alias/accommodations?pretty'
curl 'http://localhost:9200/accommodations/_count?pretty'
curl 'http://localhost:9200/accommodations/_search?size=1&pretty'
```

alias는 정확히 하나의 `accommodations-v...` 인덱스를 가리키며 해당 인덱스의
`is_write_index`가 `true`여야 한다.

문서 내용과 버전은 공개 숙소와 게시하지 않은 숙소를 하나씩 골라 MySQL과 대조한다. 검색 번호가 0인 숙소와
양수인 숙소가 섞이게 고른다.

```sql
SELECT BIN_TO_UUID(a.accommodation_uid) AS uid, a.status, COALESCE(sv.version, 0) AS search_version
FROM accommodation a
LEFT JOIN accommodation_search_version sv ON sv.accommodation_uid = a.accommodation_uid
WHERE a.status = 'PUBLISHED'   -- 게시하지 않은 숙소는 a.status <> 'PUBLISHED'
ORDER BY a.id
LIMIT 5;
```

```bash
curl 'http://localhost:9200/accommodations/_doc/<uid>?pretty'
```

consumer를 재개해 lag가 0이 되면 `_version`이 `search_version`과 같다. 재개하기 전에는 Logstash가 읽은 뒤
바뀐 숙소의 `_version`이 더 작을 수 있다(consumer를 멈춘 동안에도 변경은 검색 번호를 올린다). 그런 숙소는
재개해 lag가 0이 된 뒤 다시 대조한다.

공개 숙소의 `_source`는 전체 필드이고, 게시하지 않은 숙소의 `_source`는 `id`와 `status`뿐이다. 공개 숙소의
`amenityTypes`는 배열인지만 보지 말고 MySQL의 편의시설 코드와 같은지(순서 무관) 대조한다. 필터가 값을 읽지
못하면 빈 배열이 되어도 색인은 성공한다.

```sql
SELECT aa.amenity_code
FROM accommodation_amenity aa
JOIN accommodation a ON a.id = aa.accommodation_id
WHERE a.accommodation_uid = UUID_TO_BIN('<uid>');
```

## Post-Deploy Monitoring & Validation

consumer를 재개한 운영자가 최소 30분 동안 다음 항목을 확인한다.

- 색인 consumer 그룹(`INDEXING_GROUP`, 기본 `accommodation-indexing-group`) lag가 0으로 수렴하고
  다시 증가하지 않는다.
- `ACCOMMODATION_INDEX.events.DLT` 유입과 `accommodation-indexing-quarantined` 알림이 없다.
- 검색 API의 `SE001`/HTTP 503 비율이 배포 전 기준보다 증가하지 않는다.
- `GET /_alias/accommodations` 결과가 정확히 하나의 버전 인덱스와
  `is_write_index: true`를 유지한다.
- lag가 0일 때 MySQL 공개 숙소 수와 공개 문서 수(`GET /accommodations/_count?q=status:PUBLISHED`)가
  일치한다. 숨김 문서가 있어 전체 `_count`는 공개 숙소 수보다 크다.

DLT 유입, 지속적인 lag, 검색 오류율 증가, alias 또는 공개 문서 수 불일치가 발견되면
consumer를 중지하고 아래 rollback 절차를 적용한다.

재색인 출력에 `Logstash exceeded maximum runtime` 또는 `Logstash exited with code`가
나오면 consumer를 재개하거나 alias를 수동 전환하지 않는다. 출력된 Logstash 로그와
보존된 대상 인덱스를 조사한 뒤 새 버전 이름으로 처음부터 다시 실행한다.

## Rollback

새 인덱스에서 문제가 발견되면 먼저 모든 숙소 색인 consumer를 다시 중지한다. 아래의
`CURRENT_INDEX`와 `PREVIOUS_INDEX`를 실제 인덱스명으로 바꾸어 한 요청으로 되돌린다.
V43 이전 바이너리가 채운 인덱스로 되돌리면 그 문서의 내부 버전이 검색 번호보다 커서 이벤트
색인이 건너뛸 수 있으므로, 원인을 고친 뒤 새 버전 이름으로 다시 재색인한다.

```bash
curl -X POST 'http://localhost:9200/_aliases' \
  -H 'Content-Type: application/json' \
  -d '{
    "actions": [
      {"remove": {"index": "CURRENT_INDEX", "alias": "accommodations", "must_exist": true}},
      {"add": {"index": "PREVIOUS_INDEX", "alias": "accommodations", "is_write_index": true}}
    ]
  }'
```

이전 인덱스에는 consumer를 멈춘 뒤의 변경이 없다. consumer가 멈춘 상태에서 Local Reindex 3단계에 남긴
offset으로 두 그룹을 되돌리면, 그 뒤의 이벤트를 다시 처리해 그사이 바뀐 숙소를 이전 인덱스에 다시 색인한다.
이벤트는 UID만 담고 처리할 때 MySQL의 지금 상태와 번호로 문서를 만들므로 다시 처리해도 최신 상태가 남는다.
Kafka 보관 기간(업무 topic은 시간 기준만 있고 브로커 기본 7일)이 지난 offset은 되돌릴 수 없으므로, 재색인
뒤 그보다 오래됐으면 원인을 고친 뒤 새 버전 이름으로 다시 재색인한다. 이 도구는 보관 기간으로 지워진
offset을 오류 없이 남은 범위로 맞추므로 명령의 성공으로 판단하지 않는다.

```bash
# Local Reindex 3단계와 같은 그룹 이름과 함수
INDEXING_GROUP=accommodation-indexing-group

consumer_groups() {
  docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 "$@"
}

for group in "$INDEXING_GROUP" "$INDEXING_GROUP.RETRY"; do
  consumer_groups --group "$group" --reset-offsets \
    --from-file /dev/stdin --execute < "reindex-offsets-$group.csv"
done
```

consumer를 재개하고 Kafka lag와 검색 오류율을 확인한다. 이전 인덱스는 롤백 관찰 기간이
끝날 때까지 보존한다. 문서 필드를 더한 배포(아래 `checkInTime` 등)를 되돌릴 때는 이전 인덱스에 그 필드가 없어
새 바이너리의 색인이 거절되므로, 바이너리도 이전 버전으로 되돌린 뒤에 consumer를 재개한다.

alias 전환 요청이 승인된 뒤 검증 호출만 실패했다면 자동 롤백하지 않는다. 먼저
`GET /_alias/accommodations`로 실제 대상을 확인한 뒤 위 절차를 적용한다.

## Cleanup

alias가 가리키는 인덱스를 먼저 확인한다. 현재 대상이 아닌 이전 버전만 명시적인 이름으로
삭제한다. wildcard 삭제는 사용하지 않는다.

```bash
curl 'http://localhost:9200/_alias/accommodations?pretty'
curl -X DELETE 'http://localhost:9200/accommodations-vYYYYMMDDhhmmss'
```

## Indexed Fields

파이프라인은 다음 MySQL 데이터를 읽는다.

- `accommodation`, `address`, `occupancy_policy`
- `accommodation_search_version`(문서 버전)
- `accommodation_review_summary`
- `accommodation_amenity.amenity_code`
- 검색 가용 기간과 겹치는 확정·취소 처리 중 예약

`core/core-api/src/main/resources/elasticsearch/accommodations-index.json`이 애플리케이션 bootstrap과 재색인
버전 인덱스의 설정과
엄격한 mapping을 정의한다. 문서 필드를 바꿀 때 `AccommodationDocument`, Logstash SQL과
이 파일을 같은 변경에서 갱신해야 한다.

mapping이 `dynamic: strict`라 필드를 더한 바이너리는 기존 index에 문서를 쓰지 못한다(이벤트 색인이 실패한다).
그런 변경은 배포할 때 consumer를 멈추고 위 절차로 새 version index를 만들어 alias를 바꾼 뒤 consumer를
재개한다. 당일 체크인 마감에 쓰는 `checkInTime`(2026-12)이 그런 변경이고, OCI에서는 V43과 함께 운영 데이터
재적재 때 배포한다([검색 번호](accommodation-indexing-operations.md#검색-번호)).
