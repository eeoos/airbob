# 운영자 알림 운영

운영자 알림은 내구 통합 이벤트다. 업무 전이가 `OPERATOR_ALERT_REQUESTED` 이벤트를 MySQL outbox에
넣으면 Debezium이 `OPERATOR_ALERT.events`로 내보내고, 전용 consumer가 허용 목록의 메시지만 Slack으로
보낸다. 전송 실패는 `OPERATOR_ALERT.events.RETRY`를 거쳐 마지막에 `OPERATOR_ALERT.events.DLT`에 남는다.
알림 DLT handler는 Slack을 부르지도 새 알림을 만들지도 않으므로 알림 장애가 알림 폭주로 번지지 않는다.

## 켜기

메인 애플리케이션은 listener와 Slack 전송을 기본으로 켠다. webhook은 운영자 알림 전용 변수를 먼저
보고, 없으면 기존 배포 변수를 쓴다.

```text
OPERATOR_ALERT_SLACK_WEBHOOK_URL -> SLACK_WEBHOOK_URL -> 빈 값
```

`application-test.yaml`은 listener와 Slack adapter를 명시적으로 끈다. 알림을 받을 곳이 없는 비운영
환경은 `OPERATOR_ALERT_KAFKA_AUTO_STARTUP=false`와 `OPERATOR_ALERT_SLACK_ENABLED=false`로 덮어쓴다.
운영은 기존 `SLACK_WEBHOOK_URL`이 있으면 새 변수가 필요 없다.

`OPERATOR_ALERT_SLACK_CONNECT_TIMEOUT` 기본값은 `2s`, `OPERATOR_ALERT_SLACK_READ_TIMEOUT` 기본값은
`10s`다. listener가 켜져 있는데 Slack 설정이 꺼져 있거나 비어 있으면 전송 실패다. 재시도를 거쳐 전용
DLT에 남고, 전달된 것으로 ack되지 않는다.

Kafka topic 자동 생성은 끈 채로 둔다. listener를 켜기 전에 main·retry·DLT topic을 같은 partition 수로
만든다.

## 전송과 재시도

- 알림 하나는 처음 시도를 포함해 기본 4번(`OPERATOR_ALERT_KAFKA_ATTEMPTS`), 30초 간격
  (`OPERATOR_ALERT_KAFKA_BACKOFF_MS`)으로 보낸다. Slack이 2xx로 답해야 전달이다. `429`, `5xx`,
  `429`가 아닌 `4xx`(잘못된 webhook의 `404` 등), 리다이렉트, 연결·읽기 시간 초과, 꺼진 설정은 모두 전송
  실패라 재시도를 거쳐 DLT에 남는다. 기본 설정에서 재시도 대기의 합이 90초이고, 실제로는 여기에 전송
  시간(읽기 시간 초과면 시도마다 최대 10초)과 consumer 지연이 더해진다.
- 전달은 적어도 한 번이다. Slack 전송 뒤 ack가 커밋되기 전에 consumer가 재시작하면 같은 알림이 다시
  간다. 같은 알림인지는 `alert_uid`로 안다.
- 계약에 맞지 않는 값(해석할 수 없는 값, 허용 목록 밖의 종류·topic 등)은 다시 시도해도 결과가 같으므로
  재시도 없이 바로 DLT로 가고, 식별자 없는 고정 poison 값으로 바뀐다.

## 개인정보 계약

이벤트 payload에는 다음만 담는다.

- 알림 UUID와 대상 UUID
- 허용 목록의 알림 종류와 요약 코드
- 선택적으로, 허용 목록의 출처 topic과 0 이상의 partition·offset
- `DAILY_COUPON_NOT_PREPARED`에만, 쿠폰 이벤트 ID와 이벤트 날짜

결제 키, 공급자 응답, 예외 메시지, 입력 payload, 사용자가 입력한 문장, 자격 증명, webhook URL은 절대
넣지 않는다. 재시도 producer는 엄격한 이벤트 계약으로 해석한 뒤 정규화한 대상 key를 쓰고, 검증한 재시도
좌표만 옮긴다. 올바르지 않은 값은 식별자 없는 고정 poison 값이 된다. 들어온 key, 사용자 헤더, 예외 헤더,
계약 밖 payload 필드는 재시도·DLT 레코드로 옮기지 않는다.

로그에는 알림 UUID, topic, partition, offset만 남는다. 알림 DLT 로그의 좌표는 원본 topic 헤더가
`OPERATOR_ALERT.events`이고 원본 partition·offset이 모두 있을 때만 원본 좌표이고, 아니면 DLT 레코드
자신의 좌표다. 지표에는 값이 바뀌거나 민감한 태그가 없다.

- `airbob.operator.alert.delivered`: 전달에 성공한 처리마다 1
- `airbob.operator.alert.failure`: 실패한 Slack 전송 시도마다 1. 기본 설정에서 전달 흐름 하나에 최대 4이고,
  같은 알림을 다시 받으면 그만큼 더 센다. 계약에 맞지 않는 값은 세지 않는다
- `airbob.operator.alert.dlt`: 알림 DLT 레코드마다 1

## 원인 사건 DLT의 알림 저장

결제 작업·검색 색인·상세 캐시 DLT handler는 자기 트랜잭션에서 사건을 기록하고, 커밋된 뒤에만 DLT
레코드를 ack한다. 검색 색인·상세 캐시는 `OperatorAlertEnqueueService`로 알림만 저장하고, 결제는
`PaymentOperationDltIncidentService`가 작업 잠금, 격리된 세대의 재배차, 실행 이벤트 저장, 알림 저장을 한
트랜잭션에서 한다.

쿠폰 발급의 DLT는 원본 보관용이라 handler가 없다. 저장 소비자가 원본을 DLT에 남긴 뒤
`CouponIssueQuarantineRecorder`로 격리 기록과 알림을 한 트랜잭션에서 저장하고, 쿠폰 전용 Redis의 저장 대기에서 그
발급을 지운다. 같은 발급이 이미 격리됐거나 저장·취소가 끝났으면 알림을 새로 남기지 않는다.

쿠폰 발급이 멈춘 원인도 알림으로 남긴다. DLT가 아니라 감시 작업이 원인마다 하나씩 저장하며, 요약 코드의 뜻과 할 일은
[쿠폰 발급 운영](coupon-issuance-operations.md#발급-중단-알림)에 있다. 켜진 이벤트의 오늘 회차를 발급 시작 1시간 전에도
준비하지 못하면 주기 작업이 이벤트와 날짜마다 알림을 하나 남긴다. 할 일은
[이벤트 준비 실패 알림](coupon-issuance-operations.md#이벤트-준비-실패-알림)에 있다.

아래는 DLT handler가 있는 세 흐름의 동작이다.

기록이 실패하면 ack하지 않고 `MESSAGING_KAFKA_DLT_INCIDENT_RETRY_INTERVAL_MS`(기본 30초)가 지난 뒤 같은
레코드를 다시 처리하며, 기록될 때까지 되풀이한다.

- 실제 대기는 적어도 이 간격이고, listener의 poll 대기 시간(기본 5초) 단위로 늘어난다.
- 기다리는 동안 그 DLT listener에 할당된 모든 partition이 멈춘다. main·retry listener는 따로 돌아 멈추지 않는다.
- 다시 처리할 때 같은 partition의 뒤 레코드는 실패한 레코드가 기록될 때까지 기다린다. 다른 partition의
  레코드는 poll 순서에 따라 먼저 처리될 수 있다.
- 되풀이는 레코드가 DLT topic에 남아 있는 동안만이다. DLT topic은 `cleanup.policy=delete`이고 보관 기간은
  브로커 기본값(7일)이다. Kafka는 ack 여부나 기록이 실패하기 시작한 때가 아니라 레코드 시각을 기준으로
  segment를 지운다. 그래서 오래 멈추면 실패한 레코드와 그 뒤에서 기다리던 레코드가 처리되기 전에 지워질 수
  있다.
- 같은 레코드를 다시 처리해도 알림 행은 하나다(아래 재처리 절의 중복 제거).

알림의 출처 좌표는 DLT 레코드의 원본 topic 헤더가 그 목적지의 topic이고 원본 partition·offset이 모두 있을
때만 원본 좌표다. 하나라도 없거나 다르면 원본과 섞지 않고 DLT 레코드 자신의 좌표(`<topic>.DLT`)를 쓴다.
프레임워크가 만든 DLT 레코드에는 원본 좌표가 늘 있으므로, DLT 좌표로 된 알림이 보이면 누군가 DLT에 직접
레코드를 넣었는지 확인한다.

## 장애 대응

1. 세 지표와 main·retry·DLT topic의 consumer lag를 확인한다.
2. webhook 값을 출력하지 않고 listener 활성화와 Slack 설정을 확인한다.
3. Slack `429`나 `5xx`면 endpoint 상태를 확인하고 Kafka의 정해진 재시도를 기다린다. 계속되는 `4xx`는
   webhook 설정을 고친 뒤 재처리한다.
4. 보관된 레코드는 알림 UUID와 Kafka 좌표로만 찾는다. 레코드 본문이나 헤더를 티켓·채팅에 붙이지 않는다.
5. 결제·검색 색인·상세 캐시 DLT의 consumer lag가 줄지 않고 `DLT incident was not recorded; redelivering`
   경고가 되풀이되면 사건 기록 트랜잭션이 실패하는 중이다. 경고의 `failure` 예외 클래스로 원인을 본다.
   검색 색인·상세 캐시는 알림 저장, 결제는 작업 잠금·재배차·실행 이벤트·알림 저장 중 하나다. 원인을 고치면
   DLT에 남아 있는 레코드가 다음 간격에 처리된다. 멈춘 동안 보관 기간이 지나 지워진 레코드는 다시 처리되지
   않으므로, 결제는 [결제 작업 런북](payment-operation-runbook.md)의 stale `QUEUED` 절차로 확인한다.
6. `COUPON_ISSUANCE.events`의 consumer lag가 줄지 않고 `Coupon issue batch was not processed` 경고가 되풀이되면 쿠폰
   발급의 저장이나 격리가 실패하는 중이다. 경고의 `failure`가 `UnsavableCouponIssueException`이면 격리(DLT 전송, 격리
   기록·알림 저장, Redis의 저장 대기 제거)가 실패한 것이므로 바로 앞의 오류 로그에서 원인을 본다. 원인을 고치면
   하던 시도가 끝나고 최대 5초를 쉰 뒤 다시 시도한다. DLT 전송은 실패로 끝나기까지 10초가 걸릴 수 있다.

## 재처리

원인을 고친 뒤 DLT 값이 `OPERATOR_ALERT_REQUESTED` 버전 `1`로 해석되는지 확인한다. 그 canonical 값을
`subject_uid`를 key로 `OPERATOR_ALERT.events`에 다시 넣는다. DLT 헤더는 복사하지 않는다. Kafka가 새 재시도
좌표를 만들어야 한다.

고정 poison 값(`event_type=UNKNOWN`)은 일부러 재처리할 수 없게 했다. 알림을 만든 쪽을 고치고 허용 목록의
새 알림 발생을 넣는다. 예외 원문이나 공급자 payload로 알림을 다시 만들지 않는다.

같은 종류·대상·발생의 알림을 여러 번 넣어도 안전하다. 알림 전용 MySQL adapter는
`INSERT ... AS incoming ON DUPLICATE KEY UPDATE` 문장 하나를 쓰고, 중복이면 바뀌는 칸이 없어 행을 고치지
않으며 binlog에도 행 변경이 남지 않는다(outbox는 insert만 받는다는 Debezium 계약). 그래서 동시 재시도도
outbox 행 하나로 모인다. 무관한 이벤트 ID 충돌은 중복으로 보지 않고 오류로 낸다. 업무 전이 안의 저장과 결제·쿠폰
발급 DLT의 사건 기록은 그 트랜잭션에 참여해 함께 롤백되고, 검색 색인·상세 캐시 DLT handler는 필요한 트랜잭션을
여는 `OperatorAlertEnqueueService`를 쓴다.
