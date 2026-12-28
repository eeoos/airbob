#!/usr/bin/env python3
"""운영용 jar와 일회용 MySQL·Redis·쿠폰 Redis·Kafka 컨테이너를 띄우고 실제 발급 API에 k6 부하를 보내는 로컬 측정

로컬 compose의 컨테이너와 데이터는 쓰지 않음, 끝나면 이 실행이 만든 컨테이너와 네트워크만 삭제
사용법과 결과 읽는 법은 load-test/README.md
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import signal
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid

from local_diagnostics import Diagnostics, host_sample, summarize_connections, summarize_host
from local_workloads import evaluate, load_plan, quote_vus, require, shown, summarize_delays

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
JAR = ROOT / 'build/libs/airbob.jar'
REBUILD_PATH = '/api/v1/admin/coupon-issuance/rebuild'
KOREA = timezone(timedelta(hours=9))
# 저장이 밀린 채 이만큼 지나면 남은 수를 결과에 적고 넘어감
SAVE_WAIT_SECONDS = 180

# 운영 compose(docker-compose.oci.yml)와 같은 버전, 설정, 메모리 한도
MYSQL_IMAGE, REDIS_IMAGE, KAFKA_IMAGE = 'mysql:8.4.11', 'redis:7.2-alpine', 'apache/kafka:3.7.0'
K6_IMAGE = 'grafana/k6:1.5.0'
MYSQL_OPTIONS = ['--character-set-server=utf8mb4', '--collation-server=utf8mb4_0900_ai_ci', '--default-time-zone=+00:00',
                 '--innodb-buffer-pool-size=1G', '--innodb-redo-log-capacity=128M', '--server-id=1',
                 '--log-bin=mysql-bin', '--binlog-format=ROW', '--binlog-row-image=FULL', '--gtid-mode=ON',
                 '--enforce-gtid-consistency=ON', '--binlog-expire-logs-seconds=86400']
REDIS_OPTIONS = ['redis-server', '--appendonly', 'yes', '--maxmemory', '512mb', '--maxmemory-policy', 'noeviction']
COUPON_REDIS_OPTIONS = ['redis-server', '--save', '', '--appendonly', 'yes', '--appendfsync', 'always',
                        '--maxmemory', '256mb', '--maxmemory-policy', 'noeviction']
KAFKA_ENVIRONMENT = {
    'KAFKA_NODE_ID': '1', 'KAFKA_PROCESS_ROLES': 'broker,controller',
    'KAFKA_LISTENERS': 'PLAINTEXT://:9092,CONTROLLER://:9093', 'KAFKA_ADVERTISED_LISTENERS': 'PLAINTEXT://kafka:9092',
    'KAFKA_CONTROLLER_LISTENER_NAMES': 'CONTROLLER',
    'KAFKA_LISTENER_SECURITY_PROTOCOL_MAP': 'CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT',
    'KAFKA_CONTROLLER_QUORUM_VOTERS': '1@kafka:9093', 'KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR': '1',
    'KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR': '1', 'KAFKA_TRANSACTION_STATE_LOG_MIN_ISR': '1',
    'KAFKA_AUTO_CREATE_TOPICS_ENABLE': 'false', 'CLUSTER_ID': 'airbob-kafka-cluster',
    'KAFKA_HEAP_OPTS': '-Xms512m -Xmx1g'}
JAVA_OPTIONS = ['-Xms512m', '-Xmx1536m', '-XX:+UseG1GC', '-XX:MaxGCPauseMillis=200', '-Duser.timezone=UTC']

QUOTE_MEMBERS = 200
QUOTE_ACCOMMODATIONS = 50
QUOTE_CHECK_IN_DAYS = 60
SEED_SQL = """
SET SESSION cte_max_recursion_depth = 1000000;
INSERT INTO member (id, email, nickname, password, role, status, created_at, updated_at)
WITH RECURSIVE n AS (SELECT 1 AS id UNION ALL SELECT id + 1 FROM n WHERE id < {members})
SELECT id, CONCAT('load-', id, '@coupon.local'), 'load', 'no-login', IF(id = 1, 'ADMIN', 'MEMBER'), 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM n;
INSERT INTO address (id, latitude, longitude, postal_code, city, country, street, created_at, updated_at)
SELECT id, 37.5, 127.0, '04524', '서울', '대한민국', '세종대로', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
FROM member WHERE id <= {accommodations};
INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, created_at, updated_at)
SELECT id, 4, 0, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM member WHERE id <= {accommodations};
INSERT INTO accommodation (id, accommodation_uid, member_id, name, description, type, base_price, currency, address_id,
                           occupancy_policy_id, time_zone_id, check_in_time, check_out_time, status, created_at, updated_at)
SELECT id, UUID_TO_BIN(UUID()), 1, CONCAT('측정 숙소 ', id), '측정용', 'ENTIRE_PLACE', 100000, 'KRW', id, id, 'Asia/Seoul',
       '15:00:00', '11:00:00', 'PUBLISHED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
FROM member WHERE id <= {accommodations};
INSERT INTO accommodation_inventory_day (accommodation_id, stay_date, state)
WITH RECURSIVE d AS (SELECT -1 AS day UNION ALL SELECT day + 1 FROM d WHERE day < 130)
SELECT a.id, UTC_DATE() + INTERVAL d.day DAY, 'FREE' FROM accommodation a CROSS JOIN d;
"""


def run(arguments, timeout=120, **options):
    result = subprocess.run(arguments, capture_output=True, text=True, timeout=timeout, **options)
    require(result.returncode == 0, f'{arguments[0]} {arguments[1]} 실패: {result.stderr.strip()[-500:]}')
    return result.stdout.strip()


def epoch_ms(docker_time):
    """Docker가 적은 UTC 시각(나노초까지)을 밀리초로"""
    return round(datetime.fromisoformat(re.sub(r'(\.\d{6})\d*Z$', r'\1+00:00', docker_time)).timestamp() * 1000)


def save(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n')


def wait_until(ready, seconds, message, interval=1):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            if ready():
                return
        except (ValueError, OSError):
            pass
        time.sleep(interval)
    raise ValueError(message)


class Stack:
    """측정 한 번에 쓰고 버리는 컨테이너 묶음"""

    db_user, db_password = 'airbob', 'local-only'

    def __init__(self, run_id, jar=JAR, cpus=None):
        """cpus는 앱과 MySQL이 각각 쓸 수 있는 CPU 수, 없으면 제한하지 않음"""
        self.jar, self.cpus = jar, cpus
        # 다른 작업 폴더에서 같은 초에 실행해도 서로의 자원을 지우지 않게 무작위 값을 붙임
        self.name = f'airbob-coupon-{run_id}-{uuid.uuid4().hex[:6]}'
        self.k6_name = self.name + '-k6'
        self.containers = {}
        self.docker_socket = run(['docker', 'context', 'inspect', '--format', '{{.Endpoints.docker.Host}}']).removeprefix(
            'unix://')

    def create(self, role, image, *options, command=(), environment=None):
        if self.cpus and role in ('app', 'mysql'):
            options = (*options, '--cpus', str(self.cpus))
        variables = [item for key, value in (environment or {}).items() for item in ('--env', f'{key}={value}')]
        self.containers[role] = run(['docker', 'create', '--pull', 'never', '--name', f'{self.name}-{role}',
                                     '--network', self.name, '--network-alias', role, *variables, *options, image,
                                     *command])
        return self.containers[role]

    def start(self, output):
        run(['docker', 'network', 'create', self.name])
        self.create('mysql', MYSQL_IMAGE, '--memory', '2g', command=MYSQL_OPTIONS, environment={
            'MYSQL_ROOT_PASSWORD': self.db_password, 'MYSQL_DATABASE': 'airbobdb', 'MYSQL_USER': self.db_user,
            'MYSQL_PASSWORD': self.db_password, 'TZ': 'UTC'})
        self.create('redis', REDIS_IMAGE, '--memory', '640m', command=REDIS_OPTIONS)
        self.create('redis-coupon', REDIS_IMAGE, '--memory', '512m', command=COUPON_REDIS_OPTIONS)
        self.create('kafka', KAFKA_IMAGE, '--memory', '1536m', '--volume',
                    f'{ROOT}/docker/kafka/init-topics.sh:/opt/airbob/init-topics.sh:ro', environment=KAFKA_ENVIRONMENT)
        run(['docker', 'start', *self.containers.values()])
        with ThreadPoolExecutor() as pool:
            for done in [pool.submit(self.wait_for_mysql), pool.submit(self.create_topics), pool.submit(self.create_app)]:
                done.result()
        self.start_app(output)

    def mysql_answers(self):
        # 초기화용 임시 서버는 TCP를 열지 않으므로 TCP로 확인
        # 출력이 있는 조회라야 준비된 것으로 봄
        return run(['docker', 'exec', '--env', f'MYSQL_PWD={self.db_password}', self.containers['mysql'],
                    'mysql', '--protocol=tcp', '--host=127.0.0.1', '-uroot', '-e', 'SELECT 1'])

    def wait_for_mysql(self):
        wait_until(self.mysql_answers, 180, 'MySQL이 뜨지 않음')

    def create_topics(self):
        run(['docker', 'exec', '--env', 'KAFKA_BOOTSTRAP_SERVERS=kafka:9092', self.containers['kafka'], 'bash', '-c',
             'until /opt/kafka/bin/kafka-broker-api-versions.sh --bootstrap-server kafka:9092 >/dev/null 2>&1; '
             'do sleep 1; done; bash /opt/airbob/init-topics.sh'], timeout=300)

    def create_app(self):
        base_image = re.search(r'^ARG APP_BASE_IMAGE=(\S+)', (ROOT / 'docker/app/Dockerfile').read_text(), re.M)[1]
        app = self.create('app', base_image, '--memory', '2g', '--publish', '127.0.0.1::8080', command=[
            'java', *JAVA_OPTIONS, '-jar', '/app.jar'], environment={
            'SPRING_PROFILES_ACTIVE': 'oci',
            'SPRING_DATASOURCE_URL':
                'jdbc:mysql://mysql:3306/airbobdb?serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true',
            'SPRING_DATASOURCE_USERNAME': self.db_user, 'SPRING_DATASOURCE_PASSWORD': self.db_password,
            'REDIS_HOST': 'redis', 'COUPON_REDIS_HOST': 'redis-coupon', 'KAFKA_BOOTSTRAP_SERVERS': 'kafka:9092',
            'SPRING_KAFKA_ADMIN_AUTO_CREATE': 'false', 'SPRING_KAFKA_LISTENER_MISSING_TOPICS_FATAL': 'true',
            # 발급과 견적이 쓰지 않는 외부 의존성은 끄거나 닿지 않는 주소로 둠
            # Elasticsearch가 없어 색인 별칭 준비를 끄면 색인 리스너도 함께 꺼야 앱이 뜸
            'ACCOMMODATION_DETAIL_CACHE_ENABLED': 'false', 'ACCOMMODATION_INDEX_BOOTSTRAP_ENABLED': 'false',
            'ACCOMMODATION_INDEXING_AUTO_STARTUP': 'false',
            'ELASTICSEARCH_URIS': 'http://127.0.0.1:9', 'ELASTICSEARCH_USERNAME': 'unused', 'ELASTIC_PASSWORD': 'unused',
            'GOOGLE_API_ENABLED': 'false', 'GOOGLE_API_KEY': 'unused', 'TOSS_PAYMENTS_ENABLED': 'false',
            'TOSS_SECRET_KEY': 'unused', 'OPERATOR_ALERT_SLACK_ENABLED': 'false', 'AWS_S3_WRITE_ENABLED': 'false',
            'AWS_S3_BUCKET_NAME': 'unused', 'CLOUDFRONT_DOMAIN': 'http://127.0.0.1:9', 'AWS_ACCESS_KEY_ID': 'unused',
            'AWS_SECRET_ACCESS_KEY': 'unused'})
        run(['docker', 'cp', str(self.jar), f'{app}:/app.jar'])

    def app_answers(self):
        # 다시 시작하면 호스트 포트가 바뀜
        self.origin = 'http://' + run(['docker', 'port', self.containers['app'], '8080/tcp']).splitlines()[0]
        return json.loads(self.http('GET', '/actuator/health'))['status'] == 'UP'

    def start_app(self, output):
        app = self.containers['app']
        run(['docker', 'start', app])
        def alive():
            return run(['docker', 'inspect', '--format', '{{.State.Running}}', app]) == 'true'
        try:
            wait_until(lambda: not alive() or self.app_answers(), 180, '앱이 뜨지 않음')
            require(alive(), f'앱이 기동 중에 종료됨, {output}/app.log 확인')
        finally:
            self.save_app_log(output)

    def save_app_log(self, output):
        # 요청마다 INFO 한 줄이라 전체 대신 경고와 오류, 시작 로그만 보관
        log = subprocess.run(['docker', 'logs', self.containers['app']], capture_output=True, text=True).stdout
        kept = [line for index, line in enumerate(log.splitlines()) if index < 300 or re.search(r'WARN|ERROR', line)]
        (output / 'app.log').write_text('\n'.join(kept[:5000]) + '\n')

    def sql(self, statement):
        return run(['docker', 'exec', '-i', '--env', f'MYSQL_PWD={self.db_password}', self.containers['mysql'], 'mysql',
                    '-uroot', '--default-character-set=utf8mb4', '--batch', '--skip-column-names', 'airbobdb'],
                   timeout=300, input=statement)

    def number(self, statement):
        return int(self.sql(statement))

    def http(self, method, path, body=None, session=None):
        headers = {'Content-Type': 'application/json'} | ({'Cookie': f'SESSION_ID={session}'} if session else {})
        request = urllib.request.Request(self.origin + path, method=method, headers=headers,
                                         data=json.dumps(body).encode() if body is not None else None)
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                return response.read().decode()
        except urllib.error.HTTPError as error:
            raise ValueError(f'{method} {path} → {error.code} {error.read().decode()[:300]}') from None

    def create_sessions(self, member_ids):
        """SessionRedisRepository와 같은 형식의 세션을 Redis에 바로 저장, 대량 로그인의 비밀번호 계산 생략"""
        now = int(time.time() * 1000)
        sessions = {member: str(uuid.uuid4()) for member in member_ids}
        commands = []
        for member, session in sessions.items():
            commands += [f'SET AUTH_SESSION_GENERATION:{member} load PX 43200000',
                         f'HSET AUTH_SESSION:{session} member_id {member} generation load issued_at {now} last_used_at {now}',
                         f'PEXPIRE AUTH_SESSION:{session} 3600000']
        replies = run(['docker', 'exec', '-i', self.containers['redis'], 'redis-cli'], input='\n'.join(commands) + '\n',
                      timeout=300).splitlines()
        require(len(replies) == len(commands) and not any('ERR' in reply for reply in replies), '세션 저장 실패')
        return sessions

    def coupon_redis(self, *command):
        return run(['docker', 'exec', self.containers['redis-coupon'], 'redis-cli', '-e', *command])

    def clock_ms(self):
        """컨테이너들이 함께 쓰는 Docker VM의 시각, 앱·k6·MySQL의 시각과 견줄 때 씀"""
        seconds, micros = run(['docker', 'exec', self.containers['redis'], 'redis-cli', 'TIME']).split()
        return int(seconds) * 1000 + int(micros) // 1000

    def kafka_answers(self):
        run(['docker', 'exec', self.containers['kafka'], 'bash', '-c', '</dev/tcp/kafka/9092'])
        return True

    def restart(self, fault):
        """한 컨테이너를 강제 종료하거나 정상으로 멈춘 뒤 다시 시작, 이름이 아닌 이 실행이 만든 컨테이너 ID로 지정"""
        role, container = fault['target'], self.containers[fault['target']]
        answers = {'app': self.app_answers, 'redis-coupon': lambda: self.coupon_redis('PING') == 'PONG',
                   'kafka': self.kafka_answers, 'mysql': self.mysql_answers}[role]
        requested_at = self.clock_ms()
        run(['docker', 'stop' if fault['graceful'] else 'kill', container])
        finished = run(['docker', 'inspect', '--format', '{{.State.FinishedAt}}', container])
        time.sleep(fault['downSeconds'])
        run(['docker', 'start', container])
        started_at = self.clock_ms()
        wait_until(answers, 180, f'{role}가 다시 뜨지 않음', interval=0.2)
        return {**fault, 'stopRequestedAtEpochMs': requested_at, 'stoppedAtEpochMs': epoch_ms(finished),
                'startedAtEpochMs': started_at, 'recoveredAtEpochMs': self.clock_ms()}

    def stop(self):
        subprocess.run(['docker', 'rm', '--force', '--volumes', self.k6_name, *self.containers.values()],
                       capture_output=True)
        subprocess.run(['docker', 'network', 'rm', self.name], capture_output=True)


class Measurement:
    def __init__(self, stack, plan, output):
        self.stack, self.plan, self.output = stack, plan, output
        self.rows = []

    def seed(self, members):
        # 1번은 관리자이자 숙소 주인, 다음 QUOTE_MEMBERS명은 견적 전용, 나머지가 발급 회원
        self.first_issue_member = 2 + QUOTE_MEMBERS
        self.last_member = 1 + QUOTE_MEMBERS + members
        self.stack.sql(SEED_SQL.format(members=max(self.last_member, QUOTE_ACCOMMODATIONS),
                                       accommodations=QUOTE_ACCOMMODATIONS))

    def refresh_sessions(self):
        self.sessions = self.stack.create_sessions(range(1, self.last_member + 1))
        self.stack.http('GET', '/api/v1/members/me/coupons', session=self.sessions[self.last_member])

    def open_issuance(self):
        """빈 쿠폰 Redis에서는 발급이 멈춰 있으므로 재건으로 열기, 앱이 발급 중단을 기록한 뒤 15초 동안은 거절됨"""
        wait_until(lambda: self.stack.http('POST', REBUILD_PATH, session=self.sessions[1]), 60, '발급이 열리지 않음')

    def admin(self, method, path, body=None):
        return json.loads(self.stack.http(method, path, body, self.sessions[1]))['data']

    def prepare_stock(self, coupon):
        """이벤트를 켠 뒤라 앱의 5분 주기 작업이 먼저 준비했으면(CP009) 그대로 진행"""
        try:
            self.admin('POST', f'/api/v1/admin/coupons/{coupon}/stock/prepare')
        except ValueError as error:
            if '"CP009"' not in str(error):
                raise

    def create_coupon(self, name, stock):
        """재고를 준비한 오늘 회차, 한 이벤트의 하루에 회차는 하나라 부를 때마다 이벤트도 새로 만듦"""
        starts_in = 10 + stock // 2000
        starts_at = time.monotonic() + starts_in
        start = datetime.now(KOREA) + timedelta(seconds=starts_in)
        day, start_time = start.date().isoformat(), start.strftime('%H:%M:%S')
        # 회차의 발급은 한국 시간 01시부터 그날 안에만 열리고, 발급이 끝나기 전에 부하와 저장이 끝나야 함
        require('01:00:00' <= start_time < '23:45:00', '회차를 열 수 있는 한국 시간 01:00~23:45에만 실행할 수 있음')
        promotion = self.admin('POST', '/api/v1/admin/promotions', {
            'name': name, 'coupon_name': name, 'start_date': day, 'end_date': day, 'discount_type': 'FIXED_AMOUNT',
            'discount_value': 1000, 'total_quantity': stock, 'issue_start_time': start_time,
            'issue_end_time': '23:59:59', 'usable_days': 2})['id']
        coupon = self.admin('POST', f'/api/v1/admin/promotions/{promotion}/coupons', {'event_date': day})['id']
        # 이미지가 있어야 켤 수 있지만 이 환경에는 S3가 없어 주소만 DB에 저장
        self.stack.sql(f"UPDATE promotion SET image_url = 'http://127.0.0.1:9/unused.png' WHERE id = {promotion};")
        self.admin('PATCH', f'/api/v1/admin/promotions/{promotion}', {'is_active': True})
        self.prepare_stock(coupon)
        time.sleep(max(0, starts_at - time.monotonic()) + 1)
        return coupon

    def step_members(self, step, coupon):
        if step['members'] == 'none':
            return []
        if step['members'] == 'issued':
            rows = self.stack.sql(f'SELECT member_id FROM member_coupon WHERE coupon_id = {coupon} ORDER BY id;')
            return [int(member) for member in rows.split()]
        first = self.first_issue_member + step['firstMember']
        return list(range(first, first + step['planned']))

    def issued(self, coupon):
        return self.stack.number(f'SELECT COUNT(*) FROM member_coupon WHERE coupon_id = {coupon};')

    def wait_for_saves(self):
        """저장 대기가 빌 때까지 기다리고 남은 수를 돌려줌, 시간 초과로 답한 요청이 뒤늦게 확정될 수 있어 두 번 이어서 비어야 끝"""
        deadline = time.monotonic() + SAVE_WAIT_SECONDS
        empty = pending = 0
        while empty < 2 and time.monotonic() < deadline:
            time.sleep(1)
            pending = int(self.stack.coupon_redis('ZCARD', 'pending'))
            empty = 0 if pending else empty + 1
        return pending

    def saves(self, coupon):
        """회원마다 (확정 시각, 저장 시각) 밀리초, 저장 시각은 앱이 INSERT를 보내기 직전의 시각"""
        rows = self.stack.sql(f"""
            SELECT member_id, TIMESTAMPDIFF(MICROSECOND, '1970-01-01', issued_at) / 1000,
                   TIMESTAMPDIFF(MICROSECOND, '1970-01-01', created_at) / 1000
            FROM member_coupon WHERE coupon_id = {coupon};""")
        return {int(member): (float(issued), float(saved))
                for member, issued, saved in (row.split('\t') for row in rows.splitlines())}

    def inject(self, fault, coupon):
        """확정된 발급 수로 급증 도중을 골라 장애를 냄"""
        wait_until(lambda: int(self.stack.coupon_redis('HGET', f'campaign:{coupon}', 'last') or 0) >= fault['afterIssued'],
                   60, '장애를 낼 만큼 발급되지 않음', interval=0.05)
        return self.stack.restart(fault)

    def run_k6(self, step, target, members, directory, k6_environment):
        """target은 발급할 회차(couponId)나 상세를 조회할 이벤트(promotionId)"""
        spec = {**target, 'durationSeconds': step['durationSeconds'], 'segments': step['segments']}
        if step.get('quotes'):
            spec['quote'] = {'perSecond': self.plan['quotesPerSecond'], 'vus': quote_vus(self.plan['quotesPerSecond']),
                             'accommodationIds': list(range(1, QUOTE_ACCOMMODATIONS + 1)),
                             'firstCheckIn': (date.today() + timedelta(days=7)).isoformat(),
                             'checkInDays': QUOTE_CHECK_IN_DAYS}
        spec['fault'] = 'fault' in step
        quote_sessions = [self.sessions[member] for member in range(2, 2 + QUOTE_MEMBERS)]
        with tempfile.TemporaryDirectory(prefix='airbob-coupon-') as private:
            for name, sessions in (('sessions', [self.sessions[member] for member in members]),
                                   ('quote', quote_sessions)):
                (Path(private) / f'{name}.json').write_text(json.dumps(sessions))
            environment = {**k6_environment, 'K6_NO_USAGE_REPORT': 'true', 'BASE_URL': 'http://app:8080', 'STEP_SPEC': json.dumps(spec),
                           'SESSION_FILE': '/input/sessions.json', 'QUOTE_SESSION_FILE': '/input/quote.json'}
            # Docker Desktop의 포트 전달은 초당 5,000건에서 연결을 끊으므로 앱과 같은 네트워크 안에서 실행
            command = ['docker', 'run', '--rm', '--pull', 'never', '--name', self.stack.k6_name,
                       '--network', self.stack.name, '--user', str(os.getuid()),
                       '--volume', f'{HERE}:/scripts:ro', '--volume', f'{private}:/input:ro',
                       *(item for pair in environment.items() for item in ('--env', '='.join(pair))),
                       K6_IMAGE, 'run', '--quiet', '--address', '', '/scripts/coupon-scenarios.js']
            with (directory / 'client.json').open('w') as result, (directory / 'k6.log').open('w') as log:
                code = subprocess.run(command, stdout=result, stderr=log, timeout=step['durationSeconds'] + 300).returncode
        require(code == 0, f'k6가 {code}로 끝남, {directory}/k6.log 확인')
        return json.loads((directory / 'client.json').read_text())

    def measure_step(self, label, step, coupon, case):
        directory = self.output / label
        directory.mkdir()
        members = self.step_members(step, coupon)
        issued_before = self.issued(coupon)
        idle = host_sample()
        fault = None
        with Diagnostics(self.stack, host_only='fault' in step) as diagnostics, ThreadPoolExecutor() as pool:
            injected = pool.submit(self.inject, step['fault'], coupon) if 'fault' in step else None
            client = self.run_k6(step, {'couponId': coupon}, members, directory, case.get('k6Environment', {}))
            if injected:
                fault = injected.result()
            pending = self.wait_for_saves()
        issued, saves = self.issued(coupon), self.saves(coupon)
        log = (directory / 'k6.log').read_text()
        acknowledged = answers(log, 'issued', members)
        denied = answers(log, 'not-issued', members)
        # 이미 받은 회원은 CP012를 받아도 쿠폰이 있으므로, 한 번만 요청하는 새 회원만 대조
        unavailable = answers(log, 'unavailable', members) if step['members'] == 'new' else None
        for segment, planned in zip(client['segments'], step['segments']):
            segment['database'] = summarize_connections(diagnostics.connections, segment['startedAtEpochMs'] or 0,
                                                        planned['seconds'])
            asked = members[planned['offset']:planned['offset'] + planned['planned']] if step['members'] == 'new' else []
            segment['saveDelayMs'] = summarize_delays(
                [saves[member][1] - saves[member][0] for member in asked if member in saves])
        row = {
            'client': client, 'server': diagnostics.server, 'acknowledged': len(acknowledged),
            'wrongNotIssued': sum(1 for member, at in denied.items() if acknowledged.get(member, at) < at),
            'unavailable': None if unavailable is None else len(unavailable),
            'savedAfterUnavailable': None if unavailable is None else len(unavailable.keys() & saves.keys()),
            'inventory': {'stock': case['stock'], 'issuedBeforeStep': issued_before, 'issued': issued,
                          'overIssued': max(0, issued - case['stock']), 'duplicated': issued - len(saves),
                          'lost': len(acknowledged.keys() - saves.keys()), 'pending': pending,
                          'quarantined': self.stack.number(
                              f'SELECT COUNT(*) FROM coupon_issue_quarantine WHERE coupon_id = {coupon};')},
            'couponRedisUsedMemory': int(re.search(r'used_memory:(\d+)', self.stack.coupon_redis('INFO', 'memory'))[1]),
            'host': summarize_host(diagnostics.hosts) | {'cpuPercentBefore': idle['cpuPercent']},
            'diagnosticErrors': diagnostics.errors}
        if fault:
            finished_at = client['segments'][0]['startedAtEpochMs'] + step['durationSeconds'] * 1000
            row['fault'] = fault | summarize_fault(fault, saves, acknowledged, finished_at)
        save(directory / 'samples.json', {'connections': diagnostics.connections, 'hosts': diagnostics.hosts})
        return row | evaluate(step, row)

    def run_case(self, name, case, round_number):
        coupon = self.create_coupon(f'{name}-{round_number}', case['stock'])
        for step in case['steps']:
            label = f'{len(self.rows) + 1:02d}-{name}-{step["name"]}-r{round_number}'
            row = {'label': label, 'case': name, 'step': step['name'], 'round': round_number, 'couponId': coupon,
                   'appendfsync': self.stack.coupon_redis('CONFIG', 'GET', 'appendfsync').split()[1],
                   'memberCouponRowsBefore': self.stack.number('SELECT COUNT(*) FROM member_coupon;')}
            row |= self.measure_step(label, step, coupon, case)
            self.rows.append(row)
            save(self.output / 'results.json', self.rows)
            print(describe(row), flush=True)
            time.sleep(5)

    def run(self, names, rounds):
        cases = {name: self.plan['cases'][name] for name in names}
        self.seed(max(case['members'] for case in [self.plan['warmup'], *cases.values()]))
        for round_number in range(1, rounds + 1):
            self.refresh_sessions()
            if round_number == 1:
                self.open_issuance()
            for name, case in cases.items():
                self.stack.coupon_redis('CONFIG', 'SET', 'appendfsync', case.get('appendfsync', 'always'))
                if case.get('warmup'):
                    self.run_case('warmup', self.plan['warmup'], round_number)
                self.run_case(name, case, round_number)


def answers(log, kind, members):
    """k6가 남긴 회원별 기록, 회원 → 시각(밀리초)"""
    return {members[int(position)]: int(at) for position, at in re.findall(rf'msg="{kind} (\d+) (\d+)"', log)}


def summarize_fault(fault, saves, acknowledged, finished_at):
    """
    장애 순간에 저장 전이던 발급과 복구 뒤 밀린 저장이 끝난 시각, 복구는 다시 뜬 구성 요소가 응답하기 시작한 때
    201이 끊긴 시간은 부하가 끝난 시각까지 세어, 다시 나오지 않아도 짧게 보이지 않음
    """
    stopped, recovered = fault['stoppedAtEpochMs'], fault['recoveredAtEpochMs']
    waiting = [saved for issued, saved in saves.values() if issued <= recovered]
    times = sorted([*acknowledged.values(), finished_at])
    return {'acknowledgedUnsaved': sum(1 for member, at in acknowledged.items()
                                       if at <= stopped and (member not in saves or saves[member][1] > stopped)),
            'savedAfterRecoverySeconds': max(0, max(waiting) - recovered) / 1000 if waiting else None,
            'savedAfterStartSeconds': max(0, max(waiting) - fault['startedAtEpochMs']) / 1000 if waiting else None,
            'longestSecondsWithoutSuccess': max((after - before for before, after in zip(times, times[1:])), default=0) / 1000}


def describe(row):
    lines = [f"[{row['label']}] " + ('유효' if not row['invalidReasons'] else '무효 · ' + ' · '.join(row['invalidReasons']))]
    for segment in row['client']['segments']:
        outcomes = ', '.join(f'{name} {count}' for name, count in segment['outcomes'].items() if count)
        quotes, checks = segment.get('quotes'), segment.get('checks')
        lines.append(f"  {segment['name']}: 예정 {segment['planned']} 보냄 {segment['sent']} 못 보냄 {segment['unsent']} ({outcomes}) "
                     f"p95 {shown(segment['durationMs']['p95'])}ms p99 {shown(segment['durationMs']['p99'])}ms "
                     f"쿠폰 커넥션 최대 {segment['database']['couponConnectionsMax']}")
        if segment['saveDelayMs']['count']:
            delay = segment['saveDelayMs']
            lines.append(f"    저장 {delay['count']} 지연 p95 {shown(delay['p95'])}ms 최대 {shown(delay['max'])}ms")
        if checks:
            lines.append(f"    확인 {checks['sent']}/{checks['planned']} {checks['statuses']} p95 {shown(checks['durationMs']['p95'])}ms")
        if quotes:
            lines.append(f"    견적 {quotes['sent']}/{quotes['planned']} 실패 {quotes['failed']} p95 {shown(quotes['durationMs']['p95'])}ms")
    inventory, server = row['inventory'], row['server']
    lines.append(f"  발급 {inventory['issued']}/{inventory['stock']} 초과 {inventory['overIssued']} 중복 {inventory['duplicated']} "
                 f"유실 {inventory['lost']} 저장 대기 {inventory['pending']} 격리 {inventory['quarantined']} · "
                 f"쿠폰 Redis {row['appendfsync']} {row['couponRedisUsedMemory'] / 1e6:.1f}MB")
    lines.append(f"  서버 {server} · 요청당 {row['perRequest']} · 호스트 {row['host']}")
    if 'fault' in row:
        lines.append(f"  장애 {row['fault']}")
    lines.append('  목표 미달: ' + (', '.join(f"{g['name']} {shown(g['value'])} (목표 {g['limit']})"
                                          for g in row['goals'] if not g['passed']) or '없음'))
    return '\n'.join(lines)


def environment_record(stack, arguments):
    containers = run(['docker', 'ps', '--format', '{{.Names}}']).splitlines()
    return {
        'arguments': vars(arguments), 'startedAt': datetime.now(timezone.utc).isoformat(timespec='seconds'),
        'commit': run(['git', '-C', str(ROOT), 'rev-parse', 'HEAD']),
        'dirty': bool(run(['git', '-C', str(ROOT), 'status', '--porcelain'])),
        'jarSha256': hashlib.sha256(stack.jar.read_bytes()).hexdigest(), 'appAndMysqlCpus': stack.cpus,
        'images': {role: run(['docker', 'inspect', '--format', '{{.Config.Image}} {{.Image}}', container])
                   for role, container in stack.containers.items()},
        'javaOptions': JAVA_OPTIONS, 'mysqlOptions': MYSQL_OPTIONS, 'redisOptions': REDIS_OPTIONS,
        'couponRedisOptions': COUPON_REDIS_OPTIONS,
        'schemaVersion': stack.sql('SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1;'),
        'mysqlDurability': stack.sql("SHOW GLOBAL VARIABLES WHERE Variable_name IN "
                                     "('innodb_flush_log_at_trx_commit', 'sync_binlog');"),
        'host': run(['sysctl', '-n', 'machdep.cpu.brand_string', 'hw.ncpu', 'hw.memsize']).splitlines(),
        'docker': run(['docker', 'info', '--format', '{{.NCPU}} CPU, {{.MemTotal}} bytes']),
        'k6': run(['docker', 'image', 'inspect', '--format', '{{index .RepoDigests 0}}', K6_IMAGE]),
        # 측정과 무관하게 이미 떠 있던 컨테이너, 이 도구는 건드리지 않음
        'otherContainers': [name for name in containers if not name.startswith(stack.name)]}


def main():
    plan = load_plan(HERE / 'local-workloads.json')
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('cases', nargs='+', choices=sorted(plan['cases']), help='차례로 실행할 부하 이름')
    parser.add_argument('--rounds', type=int, default=1, help='전체를 되풀이할 횟수')
    arguments = parser.parse_args()
    require(JAR.is_file(), f'{JAR}가 없음, ./gradlew :core:core-api:bootJar로 먼저 빌드')
    signal.signal(signal.SIGTERM, lambda *_: (_ for _ in ()).throw(KeyboardInterrupt()))

    run_id = time.strftime('%Y%m%d-%H%M%S')
    output = ROOT / 'build/k6/coupon-local' / run_id
    output.mkdir(parents=True)
    print(f'결과: {output}', flush=True)
    stack = Stack(run_id)
    try:
        stack.start(output)
        save(output / 'environment.json', environment_record(stack, arguments))
        print(f'앱 준비됨: {stack.origin}', flush=True)
        Measurement(stack, plan, output).run(arguments.cases, arguments.rounds)
        stack.save_app_log(output)
    finally:
        stack.stop()


if __name__ == '__main__':
    main()
