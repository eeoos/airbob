"""일회용 측정 컨테이너와 호스트의 관측, 앱에 요청을 보내지 않고 MySQL과 Docker에서 직접 읽음"""
import http.client
import json
import os
import re
import socket
import statistics
import subprocess
import threading
import time

SAMPLE_SECONDS = 0.25
HOST_SAMPLE_SECONDS = 2

# 쿠폰 테이블을 읽거나 쓴 문장이 들어 있는, 아직 끝나지 않은 앱 트랜잭션의 커넥션 수
# 암묵적으로 시작한 트랜잭션은 시작한 문장 안에 중첩되므로 그 문장부터 확인
# 견적 INSERT의 coupon_id 열은 테이블 이름 앞의 예약어로 걸러짐
CONNECTIONS_SQL = """
SELECT ROUND(UNIX_TIMESTAMP(NOW(3)) * 1000), COUNT(*), COALESCE(SUM(uses_coupon), 0) FROM (
  SELECT EXISTS (
    SELECT 1 FROM (
      SELECT THREAD_ID, EVENT_ID, SQL_TEXT FROM performance_schema.events_statements_current
      UNION ALL
      SELECT THREAD_ID, EVENT_ID, SQL_TEXT FROM performance_schema.events_statements_history) s
    WHERE s.THREAD_ID = x.THREAD_ID AND s.EVENT_ID >= COALESCE(x.NESTING_EVENT_ID, x.EVENT_ID)
      AND s.SQL_TEXT REGEXP '(from|into|join|update)[[:space:]]+`?(member_)?coupon') AS uses_coupon
  FROM performance_schema.events_transactions_current x
  JOIN performance_schema.threads t ON t.THREAD_ID = x.THREAD_ID
  WHERE t.PROCESSLIST_USER = '%s' AND x.STATE = 'ACTIVE') open_transactions;
"""
TRANSACTIONS_SQL = """
SELECT COALESCE(SUM(COUNT_STAR), 0) FROM performance_schema.events_transactions_summary_by_user_by_event_name
WHERE USER = '%s';
"""
# 발급 경로가 DB로 판정하거나 저장할 때 쓰는 두 테이블의 문장 수와, 그 가운데 저장 INSERT의 수와 걸린 시간(마이크로초)
# 발급은 요청 스레드가 아닌 가상 스레드에서 돌아 앱의 요청당 SQL 지표에 잡히지 않으므로 MySQL에서 셈
# 주기 작업만 쓰는 격리·장애 기록 테이블은 뺌
STATEMENTS_SQL = """
SELECT COALESCE(SUM(COUNT_STAR), 0),
       COALESCE(SUM(IF(DIGEST_TEXT LIKE 'INSERT INTO `member_coupon`%', COUNT_STAR, 0)), 0),
       COALESCE(SUM(IF(DIGEST_TEXT LIKE 'INSERT INTO `member_coupon`%', SUM_TIMER_WAIT, 0)) DIV 1000000, 0)
FROM performance_schema.events_statements_summary_by_digest
WHERE SCHEMA_NAME = 'airbobdb' AND DIGEST_TEXT REGEXP '(FROM|INTO|JOIN|UPDATE) `(member_)?coupon` ';
"""


class MysqlSession:
    """mysql 클라이언트 하나를 띄워 두고 한 행짜리 조회를 거듭 실행"""

    def __init__(self, container, password):
        self.process = subprocess.Popen(
            ['docker', 'exec', '-i', '-e', 'MYSQL_PWD', container, 'mysql', '-uroot', '--batch',
             '--skip-column-names', '--unbuffered'],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True,
            env=os.environ | {'MYSQL_PWD': password})

    def row(self, sql):
        self.process.stdin.write(sql.strip() + '\n')
        self.process.stdin.flush()
        line = self.process.stdout.readline()
        if not line:
            raise OSError('MySQL 관측 연결이 끊김')
        return [int(value) for value in line.split('\t')]

    def close(self):
        self.process.stdin.close()
        self.process.wait(timeout=10)


class DockerSocket(http.client.HTTPConnection):
    def __init__(self, path):
        super().__init__('localhost', timeout=5)
        self.path = path

    def connect(self):
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.settimeout(self.timeout)
        self.sock.connect(self.path)


def container_cpu_seconds(path, container):
    connection = DockerSocket(path)
    try:
        connection.request('GET', f'/containers/{container}/stats?stream=false&one-shot=true')
        return json.load(connection.getresponse())['cpu_stats']['cpu_usage']['total_usage'] / 1e9
    finally:
        connection.close()


def parse_dropped_connections(netstat):
    """앱의 연결 대기열이 넘쳐 커널이 버린 연결 요청의 누적 수, 버려진 쪽은 1초 넘게 지나 다시 보냄"""
    names, values = (line.split()[1:] for line in netstat.splitlines() if line.startswith('TcpExt:'))
    return int(dict(zip(names, values))['ListenOverflows'])


def dropped_connections(container):
    return parse_dropped_connections(subprocess.run(
        ['docker', 'exec', container, 'cat', '/proc/net/netstat'], capture_output=True, text=True, timeout=10,
        check=True).stdout)


def parse_host(top, pressure):
    cpus = re.findall(r'CPU usage: [\d.]+% user, [\d.]+% sys, ([\d.]+)% idle', top)
    free = re.search(r'System-wide memory free percentage: (\d+)%', pressure)
    return {'cpuPercent': round(100 - float(cpus[-1]), 1) if cpus else None,
            'memoryFreePercent': int(free[1]) if free else None}


def host_sample():
    def output(*arguments):
        return subprocess.run(arguments, capture_output=True, text=True, timeout=10).stdout
    # top의 첫 표본은 부팅 뒤 평균이라 1초 간격의 둘째 표본 사용
    return parse_host(output('top', '-l', '2', '-s', '1', '-n', '0'), output('memory_pressure', '-Q'))


def extreme(samples, key, choose):
    values = [sample[key] for sample in samples if sample.get(key) is not None]
    return choose(values) if values else None


def summarize_host(samples):
    return {'samples': len(samples), 'maxCpuPercent': extreme(samples, 'cpuPercent', max),
            'minMemoryFreePercent': extreme(samples, 'memoryFreePercent', min)}


def summarize_connections(samples, started_ms, seconds):
    """한 구간에 든 표본의 커넥션 수, 표본이 없으면 값도 없음"""
    inside = [s for s in samples if started_ms <= s['atMs'] < started_ms + seconds * 1000]
    if not inside:
        return {'samples': 0, 'couponConnectionsMax': None, 'couponConnectionsMean': None, 'openConnectionsMax': None}
    coupon = [s['couponConnections'] for s in inside]
    return {'samples': len(inside), 'couponConnectionsMax': max(coupon),
            'couponConnectionsMean': round(statistics.mean(coupon), 2),
            'openConnectionsMax': max(s['openConnections'] for s in inside)}


class Diagnostics:
    """with 블록 동안 DB 커넥션, 호스트 자원, 컨테이너 CPU를 관측, 컨테이너를 멈추는 시험에서는 호스트만 관측"""

    def __init__(self, stack, host_only=False):
        self.stack, self.host_only = stack, host_only
        self.connections, self.hosts, self.errors = [], [], []
        self.stop = threading.Event()

    def totals(self):
        """MySQL과 앱 컨테이너가 뜬 뒤의 누적값"""
        statements, saves, save_micros = self.session.row(' '.join(STATEMENTS_SQL.split()))
        return {'transactions': self.session.row(TRANSACTIONS_SQL % self.stack.db_user)[0],
                'couponStatements': statements, 'saveStatements': saves, 'saveMicros': save_micros,
                'droppedConnections': dropped_connections(self.stack.containers['app'])}

    def cpu_seconds(self):
        return {name: container_cpu_seconds(self.stack.docker_socket, container)
                for name, container in self.stack.containers.items()}

    def repeat(self, interval, sample, target):
        while not self.stop.is_set():
            started = time.monotonic()
            try:
                target.append(sample())
            except Exception as error:  # 관측 실패는 회차를 무효로 만들 근거라 이름만 남기고 계속
                self.errors.append(type(error).__name__)
            self.stop.wait(max(0, interval - (time.monotonic() - started)))

    def connection_sample(self):
        # k6와 같은 Docker VM의 시계로 구간과 맞춤
        at, opened, coupon = self.sampling.row(' '.join((CONNECTIONS_SQL % self.stack.db_user).split()))
        return {'atMs': at, 'openConnections': opened, 'couponConnections': coupon}

    def __enter__(self):
        samplers = [(HOST_SAMPLE_SECONDS, host_sample, self.hosts)]
        if not self.host_only:
            self.session = MysqlSession(self.stack.containers['mysql'], self.stack.db_password)
            self.sampling = MysqlSession(self.stack.containers['mysql'], self.stack.db_password)
            self.started = time.monotonic()
            self.before = {'totals': self.totals(), 'cpu': self.cpu_seconds()}
            samplers.append((SAMPLE_SECONDS, self.connection_sample, self.connections))
        self.threads = [threading.Thread(target=self.repeat, args=sampler) for sampler in samplers]
        for thread in self.threads:
            thread.start()
        return self

    def __exit__(self, *_):
        self.stop.set()
        for thread in self.threads:
            thread.join(timeout=30)
        self.server = {}
        if self.host_only:
            return
        after = {'totals': self.totals(), 'cpu': self.cpu_seconds()}
        elapsed = time.monotonic() - self.started
        self.server = {name: after['totals'][name] - self.before['totals'][name] for name in after['totals']}
        # 급증 앞뒤와 밀린 저장이 끝날 때까지의 표본 모두에서 고른 값
        self.server['couponConnectionsMax'] = extreme(self.connections, 'couponConnections', max)
        self.server['cpuCores'] = {name: round((after['cpu'][name] - self.before['cpu'][name]) / elapsed, 2)
                                   for name in after['cpu']}
        self.session.close()
        self.sampling.close()
