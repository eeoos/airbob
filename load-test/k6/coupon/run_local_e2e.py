#!/usr/bin/env python3
"""운영용 jar와 일회용 MySQL·Redis·Kafka 컨테이너를 띄우고 실제 발급 API에 k6 부하를 보내는 로컬 측정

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
from local_workloads import evaluate, load_plan, quote_vus, require

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
JAR = ROOT / 'build/libs/airbob.jar'
ISSUE_ROUTE = '/api/v1/coupons/{couponId}/issue'

# 운영 compose(docker-compose.oci.yml)와 같은 버전, 설정, 메모리 한도
MYSQL_IMAGE, REDIS_IMAGE, KAFKA_IMAGE = 'mysql:8.4.11', 'redis:7.2-alpine', 'apache/kafka:3.7.0'
K6_IMAGE = 'grafana/k6:1.5.0'
MYSQL_OPTIONS = ['--character-set-server=utf8mb4', '--collation-server=utf8mb4_0900_ai_ci', '--default-time-zone=+00:00',
                 '--innodb-buffer-pool-size=1G', '--innodb-redo-log-capacity=128M', '--server-id=1',
                 '--log-bin=mysql-bin', '--binlog-format=ROW', '--binlog-row-image=FULL', '--gtid-mode=ON',
                 '--enforce-gtid-consistency=ON', '--binlog-expire-logs-seconds=86400']
REDIS_OPTIONS = ['redis-server', '--appendonly', 'yes', '--maxmemory', '512mb', '--maxmemory-policy', 'noeviction']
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


def save(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n')


def wait_until(ready, seconds, message):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            if ready():
                return
        except (ValueError, OSError):
            pass
        time.sleep(1)
    raise ValueError(message)


class Stack:
    """측정 한 번에 쓰고 버리는 컨테이너 묶음"""

    db_user, db_password = 'airbob', 'local-only'

    def __init__(self, run_id):
        # 다른 작업 폴더에서 같은 초에 실행해도 서로의 자원을 지우지 않게 무작위 값을 붙임
        self.name = f'airbob-coupon-{run_id}-{uuid.uuid4().hex[:6]}'
        self.k6_name = self.name + '-k6'
        self.containers = {}
        self.docker_socket = run(['docker', 'context', 'inspect', '--format', '{{.Endpoints.docker.Host}}']).removeprefix(
            'unix://')

    def create(self, role, image, *options, command=(), environment=None):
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
        self.create('kafka', KAFKA_IMAGE, '--memory', '1536m', '--volume',
                    f'{ROOT}/docker/kafka/init-topics.sh:/opt/airbob/init-topics.sh:ro', environment=KAFKA_ENVIRONMENT)
        run(['docker', 'start', *self.containers.values()])
        with ThreadPoolExecutor() as pool:
            for done in [pool.submit(self.wait_for_mysql), pool.submit(self.create_topics), pool.submit(self.create_app)]:
                done.result()
        self.start_app(output)

    def wait_for_mysql(self):
        # 초기화용 임시 서버는 TCP를 열지 않으므로 TCP로 확인
        # 출력이 있는 조회라야 준비된 것으로 봄
        wait_until(lambda: run(['docker', 'exec', '--env', f'MYSQL_PWD={self.db_password}', self.containers['mysql'],
                                'mysql', '--protocol=tcp', '--host=127.0.0.1', '-uroot', '-e', 'SELECT 1']),
                   180, 'MySQL이 뜨지 않음')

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
            'REDIS_HOST': 'redis', 'KAFKA_BOOTSTRAP_SERVERS': 'kafka:9092',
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
        run(['docker', 'cp', str(JAR), f'{app}:/app.jar'])

    def start_app(self, output):
        app = self.containers['app']
        run(['docker', 'start', app])
        self.origin = 'http://' + run(['docker', 'port', app, '8080/tcp']).splitlines()[0]
        def alive():
            return run(['docker', 'inspect', '--format', '{{.State.Running}}', app]) == 'true'
        try:
            wait_until(lambda: not alive() or json.loads(self.http('GET', '/actuator/health'))['status'] == 'UP', 180,
                       '앱이 뜨지 않음')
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

    def issue_sql_metrics(self):
        """발급 경로의 요청 수와 SQL 문장 수(누적), 아직 요청이 없으면 0"""
        totals = {'count': 0, 'sum': 0}
        for line in self.http('GET', '/actuator/prometheus').splitlines():
            match = re.match(r'app_query_per_request_queries_(count|sum)\{(.*)\} (\S+)$', line)
            if match and f'path="{ISSUE_ROUTE}"' in match[2] and 'query_type="TOTAL"' in match[2]:
                totals[match[1]] += int(float(match[3]))
        return totals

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

    def create_campaign(self, name, stock):
        def at(seconds):
            return (datetime.now(timezone.utc) + timedelta(seconds=seconds)).strftime('%Y-%m-%dT%H:%M:%SZ')
        starts_in = 10 + stock // 2000
        starts_at = time.monotonic() + starts_in
        created = json.loads(self.stack.http('POST', '/api/v1/admin/coupons', {
            'name': name, 'discount_type': 'FIXED_AMOUNT', 'discount_value': 1000, 'issue_start_at': at(starts_in),
            'issue_end_at': at(86400), 'usable_from': at(starts_in), 'usable_until': at(172800), 'is_active': True,
            'total_quantity': stock}, self.sessions[1]))
        coupon = created['data']['id']
        self.stack.http('POST', f'/api/v1/admin/coupons/{coupon}/stock/prepare', session=self.sessions[1])
        time.sleep(max(0, starts_at - time.monotonic()) + 1)
        return coupon

    def step_sessions(self, step, coupon):
        if step['members'] == 'none':
            return []
        if step['members'] == 'issued':
            rows = self.stack.sql(f'SELECT member_id FROM member_coupon WHERE coupon_id = {coupon} ORDER BY id;')
            return [self.sessions[int(member)] for member in rows.split()]
        first = self.first_issue_member + step['firstMember']
        return [self.sessions[member] for member in range(first, first + step['planned'])]

    def issued(self, coupon):
        return self.stack.number(f'SELECT COUNT(*) FROM member_coupon WHERE coupon_id = {coupon};')

    def run_k6(self, step, coupon, directory):
        spec = {'couponId': coupon, 'durationSeconds': step['durationSeconds'], 'segments': step['segments']}
        if step.get('quotes'):
            spec['quote'] = {'perSecond': self.plan['quotesPerSecond'], 'vus': quote_vus(self.plan['quotesPerSecond']),
                             'accommodationIds': list(range(1, QUOTE_ACCOMMODATIONS + 1)),
                             'firstCheckIn': (date.today() + timedelta(days=7)).isoformat(),
                             'checkInDays': QUOTE_CHECK_IN_DAYS}
        quote_sessions = [self.sessions[member] for member in range(2, 2 + QUOTE_MEMBERS)]
        with tempfile.TemporaryDirectory(prefix='airbob-coupon-') as private:
            for name, sessions in (('sessions', self.step_sessions(step, coupon)), ('quote', quote_sessions)):
                (Path(private) / f'{name}.json').write_text(json.dumps(sessions))
            environment = {'K6_NO_USAGE_REPORT': 'true', 'BASE_URL': 'http://app:8080', 'STEP_SPEC': json.dumps(spec),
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

    def measure_step(self, label, step, coupon, stock):
        directory = self.output / label
        directory.mkdir()
        issued_before = self.issued(coupon)
        metrics_before = self.stack.issue_sql_metrics()
        idle = host_sample()
        with Diagnostics(self.stack) as diagnostics:
            client = self.run_k6(step, coupon, directory)
        metrics_after = self.stack.issue_sql_metrics()
        issued = self.issued(coupon)
        for segment, planned in zip(client['segments'], step['segments']):
            segment['database'] = summarize_connections(diagnostics.connections, segment['startedAtEpochMs'] or 0,
                                                        planned['seconds'])
        row = {
            'client': client,
            'server': {'requests': metrics_after['count'] - metrics_before['count'],
                       'sqlStatements': metrics_after['sum'] - metrics_before['sum'],
                       'transactions': diagnostics.transaction_count, 'cpuCores': diagnostics.cpu_cores},
            'inventory': {'stock': stock, 'issuedBeforeStep': issued_before, 'issued': issued,
                          'overIssued': max(0, issued - stock),
                          'duplicated': issued - self.stack.number(
                              f'SELECT COUNT(DISTINCT member_id) FROM member_coupon WHERE coupon_id = {coupon};')},
            'host': summarize_host(diagnostics.hosts) | {'cpuPercentBefore': idle['cpuPercent']},
            'diagnosticErrors': diagnostics.errors}
        save(directory / 'samples.json', {'connections': diagnostics.connections, 'hosts': diagnostics.hosts})
        return row | evaluate(step, row)

    def run_case(self, name, case, round_number):
        coupon = self.create_campaign(f'{name}-{round_number}', case['stock'])
        for step in case['steps']:
            label = f'{len(self.rows) + 1:02d}-{name}-{step["name"]}-r{round_number}'
            row = {'label': label, 'case': name, 'step': step['name'], 'round': round_number, 'couponId': coupon,
                   'memberCouponRowsBefore': self.stack.number('SELECT COUNT(*) FROM member_coupon;')}
            row |= self.measure_step(label, step, coupon, case['stock'])
            self.rows.append(row)
            save(self.output / 'results.json', self.rows)
            print(describe(row), flush=True)
            time.sleep(5)

    def run(self, names, rounds):
        cases = {name: self.plan['cases'][name] for name in names}
        self.seed(max(case['members'] for case in [self.plan['warmup'], *cases.values()]))
        for round_number in range(1, rounds + 1):
            self.refresh_sessions()
            for name, case in cases.items():
                if case.get('warmup'):
                    self.run_case('warmup', self.plan['warmup'], round_number)
                self.run_case(name, case, round_number)


def shown(value):
    return round(value, 3) if isinstance(value, float) else value


def describe(row):
    lines = [f"[{row['label']}] " + ('유효' if not row['invalidReasons'] else '무효 · ' + ' · '.join(row['invalidReasons']))]
    for segment in row['client']['segments']:
        outcomes = ', '.join(f'{name} {count}' for name, count in segment['outcomes'].items() if count)
        quotes = segment.get('quotes')
        lines.append(f"  {segment['name']}: 예정 {segment['planned']} 보냄 {segment['sent']} 못 보냄 {segment['unsent']} ({outcomes}) "
                     f"p95 {segment['durationMs']['p95']}ms p99 {segment['durationMs']['p99']}ms "
                     f"쿠폰 커넥션 최대 {segment['database']['couponConnectionsMax']}"
                     + (f" · 견적 {quotes['sent']}/{quotes['planned']} 실패 {quotes['failed']} p95 {quotes['durationMs']['p95']}ms"
                        if quotes else ''))
    lines.append(f"  발급 {row['inventory']['issued']}/{row['inventory']['stock']} 초과 {row['inventory']['overIssued']} "
                 f"중복 {row['inventory']['duplicated']} · 요청당 SQL {row['perRequest']['sqlStatements']} "
                 f"트랜잭션 {row['perRequest']['transactions'] or '-'} · CPU 코어 {row['server']['cpuCores']} · 호스트 {row['host']}")
    lines.append('  목표 미달: ' + (', '.join(f"{g['name']} {shown(g['value'])} (목표 {g['limit']})"
                                          for g in row['goals'] if not g['passed']) or '없음'))
    return '\n'.join(lines)


def environment_record(stack, arguments):
    containers = run(['docker', 'ps', '--format', '{{.Names}}']).splitlines()
    return {
        'arguments': vars(arguments), 'startedAt': datetime.now(timezone.utc).isoformat(timespec='seconds'),
        'commit': run(['git', '-C', str(ROOT), 'rev-parse', 'HEAD']),
        'dirty': bool(run(['git', '-C', str(ROOT), 'status', '--porcelain'])),
        'jarSha256': hashlib.sha256(JAR.read_bytes()).hexdigest(),
        'images': {role: run(['docker', 'inspect', '--format', '{{.Config.Image}} {{.Image}}', container])
                   for role, container in stack.containers.items()},
        'javaOptions': JAVA_OPTIONS, 'mysqlOptions': MYSQL_OPTIONS, 'redisOptions': REDIS_OPTIONS,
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
