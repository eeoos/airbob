#!/usr/bin/env python3
"""이벤트 상세(GET /api/v1/promotions/{promotionId})에 조회 부하를 보내는 로컬 측정

jar를 여러 개 주면 컨테이너를 매번 새로 띄우며 번갈아 재어 비교
컨테이너, 이벤트, 세션, 관측은 run_local_e2e.py의 것을 그대로 사용
사용법과 결과 읽는 법은 load-test/README.md
"""
import argparse
import json
from pathlib import Path
import signal
import time

from local_diagnostics import Diagnostics, host_sample, summarize_connections, summarize_host
from local_workloads import observation_reasons, require, shown
from run_local_e2e import JAR, ROOT, Measurement, Stack, environment_record, run, save

QUOTES_PER_SECOND = 50
MEMBERS = 2000
# 발생기와 CPU를 덜 다투게 앱과 MySQL을 각각 묶음
APP_AND_MYSQL_CPUS = 2
# 2개로는 막 뜬 앱이 초당 500건도 밀려 코드가 컴파일되기를 기다리게 되므로 예열하는 동안만 더 줌
WARMUP_CPUS = 6
# 요청을 한 번에 많이 보내는 k6의 메모리 회수를 덜 자주 하게 함
K6_ENVIRONMENT = {'GOGC': '400'}

# 앱이 airbobdb에 보낸 SELECT, 관측 연결은 데이터베이스를 고르지 않아 섞이지 않고 이 조회 자신만 뺌
SELECTS_SQL = """
SELECT COUNT_STAR, DIGEST_TEXT FROM performance_schema.events_statements_summary_by_digest
WHERE SCHEMA_NAME = 'airbobdb' AND DIGEST_TEXT LIKE 'SELECT%' AND DIGEST_TEXT NOT LIKE '%performance_schema%';
"""


def detail_step(name, rate, seconds, quotes=True):
    """한 이벤트의 상세를 초당 rate건씩 보내는 단계, 동시에 기다릴 수 있는 요청은 1,500개까지"""
    return {'name': name, 'durationSeconds': seconds, 'quotes': quotes, 'segments': [
        {'name': 'steady', 'rate': rate, 'seconds': seconds, 'vus': min(max(rate, 100), 1500), 'startSeconds': 0,
         'offset': 0, 'planned': rate * seconds}]}


SMOKE = [detail_step('smoke', 10, 3)]
# 어느 jar나 같은 수의 요청으로 예열되도록 느린 jar도 밀리지 않는 속도로 보냄
WARMUP = [detail_step('warmup-500', 500, 10), detail_step('warmup-1000', 1000, 40)]
# 견적 없는 두 단계는 요청 수가 두 배일 때 SELECT 수가 늘어나는지 보려고 요청 속도만 다르게 둠
STEPS = [detail_step('selects-300', 300, 10, quotes=False), detail_step('selects-600', 600, 10, quotes=False),
         detail_step('load-1000', 1000, 15), detail_step('load-2000', 2000, 15), detail_step('load-6000', 6000, 15)]


def run_order(jars, rounds):
    """회차마다 순서를 뒤집어 늘 같은 jar가 먼저 재이지 않게 함"""
    return [(number, jar) for number in range(1, rounds + 1) for jar in (jars if number % 2 else reversed(jars))]


def parse_selects(rows):
    """문장 모양 → 앱이 뜬 뒤 실행한 수"""
    return {text: int(count) for count, text in (row.split('\t', 1) for row in rows.splitlines())}


def count_selects(before, after, seconds):
    ran = {text: count - before.get(text, 0) for text, count in after.items() if count > before.get(text, 0)}
    total = sum(ran.values())
    return {'total': total, 'perSecond': round(total / seconds, 2),
            'byStatement': dict(sorted(ran.items(), key=lambda item: -item[1]))}


def invalid_reasons(row):
    reasons = observation_reasons(row)
    if not all(segment['database']['samples'] for segment in row['client']['segments']):
        reasons.append('커넥션 표본 없음')
    return reasons


def measure_step(measurement, step, promotion, directory):
    directory.mkdir()
    stack = measurement.stack
    first = measurement.first_issue_member
    idle = host_sample()
    before = parse_selects(stack.sql(SELECTS_SQL))
    with Diagnostics(stack) as diagnostics:
        client = measurement.run_k6(step, {'promotionId': promotion}, range(first, first + MEMBERS), directory,
                                    K6_ENVIRONMENT)
    selects = count_selects(before, parse_selects(stack.sql(SELECTS_SQL)), step['durationSeconds'])
    for segment in client['segments']:
        segment['database'] = summarize_connections(diagnostics.connections, segment['startedAtEpochMs'] or 0,
                                                    step['durationSeconds'])
    row = {'client': client, 'selects': selects, 'server': diagnostics.server,
           'host': summarize_host(diagnostics.hosts) | {'cpuPercentBefore': idle['cpuPercent']},
           'diagnosticErrors': diagnostics.errors}
    save(directory / 'samples.json', {'connections': diagnostics.connections, 'hosts': diagnostics.hosts})
    return row | {'invalidReasons': invalid_reasons(row)}


def limit_cpus(stack, cpus):
    """떠 있는 앱과 MySQL의 CPU 한도를 바꿈, 앱이 뜰 때 CPU 수를 보고 정한 스레드 수는 그대로"""
    run(['docker', 'update', '--cpus', str(cpus), stack.containers['app'], stack.containers['mysql']])


def open_promotion(measurement):
    """오늘 회차가 열린 이벤트를 만들고 상세가 실제로 그 회차를 보여 주는지 확인"""
    coupon = measurement.create_coupon('이벤트 상세 측정', 100)
    promotion = measurement.stack.number(f'SELECT promotion_id FROM coupon WHERE id = {coupon};')
    detail = json.loads(measurement.stack.http('GET', f'/api/v1/promotions/{promotion}'))['data']
    require(detail['coupon'] and detail['coupon']['issuance_status'] == 'OPEN', f'오늘 회차가 열리지 않음: {detail}')
    return promotion


def describe(row):
    segment, server = row['client']['segments'][0], row['server']
    duration, quotes = segment['durationMs'], segment.get('quotes')
    lines = [f"[{row['label']}] " + ('유효' if not row['invalidReasons'] else '무효 · ' + ' · '.join(row['invalidReasons'])),
             f"  상세: 예정 {segment['planned']} 보냄 {segment['sent']} 못 보냄 {segment['unsent']} 실패 {segment['failed']} "
             f"구간 안에 답함 {segment['answeredInTime']} p50 {shown(duration['p50'])}ms p95 {shown(duration['p95'])}ms "
             f"p99 {shown(duration['p99'])}ms",
             f"  앱의 SELECT {row['selects']['total']}(초당 {row['selects']['perSecond']}) 트랜잭션 {server['transactions']} · "
             f"CPU 앱 {server['cpuCores']['app']} MySQL {server['cpuCores']['mysql']} · "
             f"버려진 연결 {server['droppedConnections']} · 호스트 {row['host']}"]
    if quotes:
        lines.insert(2, f"  견적: {quotes['sent']}/{quotes['planned']} 실패 {quotes['failed']} "
                        f"p50 {shown(quotes['durationMs']['p50'])}ms p95 {shown(quotes['durationMs']['p95'])}ms")
    return '\n'.join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('jars', nargs='*', default=[str(JAR)],
                        help='잴 운영용 jar, 파일 이름이 결과의 이름이 되므로 커밋으로 지음, 없으면 build/libs/airbob.jar')
    parser.add_argument('--rounds', type=int, default=1, help='jar마다 되풀이할 횟수')
    parser.add_argument('--smoke', action='store_true', help='도구가 끝까지 도는지만 짧게 확인')
    arguments = parser.parse_args()
    jars = [Path(jar) for jar in arguments.jars]
    require(all(jar.is_file() for jar in jars), 'jar 파일이 없음, ./gradlew :core:core-api:bootJar로 먼저 빌드')
    require(len({jar.stem for jar in jars}) == len(jars), 'jar의 파일 이름이 서로 달라야 결과를 가를 수 있음')
    signal.signal(signal.SIGTERM, lambda *_: (_ for _ in ()).throw(KeyboardInterrupt()))

    run_id = time.strftime('%Y%m%d-%H%M%S')
    output = ROOT / 'build/k6/promotion-detail' / run_id
    output.mkdir(parents=True)
    print(f'결과: {output}', flush=True)
    rows = []
    for number, jar in run_order(jars, arguments.rounds):
        directory = output / f'r{number}-{jar.stem}'
        directory.mkdir()
        stack = Stack(run_id, jar, APP_AND_MYSQL_CPUS)
        try:
            stack.start(directory)
            save(directory / 'environment.json', environment_record(stack, arguments))
            measurement = Measurement(stack, {'quotesPerSecond': QUOTES_PER_SECOND}, directory)
            measurement.seed(MEMBERS)
            measurement.refresh_sessions()
            measurement.open_issuance()
            promotion = open_promotion(measurement)
            for step in SMOKE if arguments.smoke else [*WARMUP, *STEPS]:
                limit_cpus(stack, WARMUP_CPUS if step in WARMUP else APP_AND_MYSQL_CPUS)
                row = {'label': f'r{number}-{jar.stem}-{step["name"]}', 'jar': jar.stem, 'round': number,
                       'step': step['name'], 'rate': step['segments'][0]['rate'], 'seconds': step['durationSeconds']}
                row |= measure_step(measurement, step, promotion, directory / step['name'])
                rows.append(row)
                save(output / 'results.json', rows)
                print(describe(row), flush=True)
                time.sleep(5)
            stack.save_app_log(directory)
        finally:
            stack.stop()


if __name__ == '__main__':
    main()
