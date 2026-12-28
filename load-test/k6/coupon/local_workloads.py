"""로컬 쿠폰 부하의 계획 검사와 회차 판정, 인프라와 요청 없이 계산만"""
from copy import deepcopy
import json
import math
from pathlib import Path

OUTCOMES = ('success', 'sold_out', 'duplicate', 'not_issuable', 'unavailable', 'unknown', 'authentication',
            'no_response', 'unexpected')
# 앱이 부하나 장애를 감당하지 못해 나올 수 있는 응답, 회차를 무효로 만들지 않고 실패한 응답으로 집계
OVERLOAD_OUTCOMES = ('unavailable', 'unknown', 'no_response', 'unexpected')

# openspec 변경 coupon-redis-kafka-issuance의 design 목표값
GOAL_PEAK_P95_MS = 200
GOAL_PEAK_P99_MS = 500
GOAL_COUPON_CONNECTIONS = 3
GOAL_QUOTE_P95_RATIO = 1.5
GOAL_PEAK_SAVE_P95_MS = 3_000
GOAL_PEAK_SAVE_MAX_MS = 10_000
GOAL_USUAL_SAVE_P95_MS = 1_000
GOAL_RECOVERY_SECONDS = 60

# VU마다 연결을 하나씩 열어 두므로 발급과 견적의 합이 Tomcat 기본 max-connections를 넘으면 발급과 무관한 대기가 생김
MAX_CONNECTIONS = 8192

# 발생기 자원 부족의 기준
MAX_PULSE_LATENESS_P99_MS = 100
MIN_MEMORY_FREE_PERCENT = 10


def require(condition, message):
    if not condition:
        raise ValueError(message)


def quote_vus(quotes_per_second):
    """견적이 구간마다 여는 연결 수"""
    return quotes_per_second * 10


def prepare_case(name, case, quotes_per_second):
    """단계와 구간에 시작 시각, 예정 요청 수, 겹치지 않는 회원 범위를 채움"""
    first_member = 0
    for step in case['steps']:
        members = step.setdefault('members', 'new')
        require(members in ('new', 'issued', 'none'), f'{name}: members 값 오류 {members}')
        require(step['expect'] and set(step['expect']) <= set(OUTCOMES), f'{name}: expect 값 오류')
        start = planned = 0
        for segment in step['segments']:
            segment.update(startSeconds=start, offset=planned, planned=segment['rate'] * segment['seconds'])
            start += segment['seconds']
            planned += segment['planned']
        quotes = quote_vus(quotes_per_second) if step.get('quotes') else 0
        require(sum(segment['vus'] + segment.get('checkVus', 0) + quotes for segment in step['segments'])
                <= MAX_CONNECTIONS,
                f'{name}: vus 합이 연결 한도를 넘음')
        step.update(durationSeconds=start, planned=planned, firstMember=first_member)
        if members == 'new':
            first_member += planned
            require(step['expect'] != ['success'] or case['stock'] >= first_member, f'{name}: 재고가 요청 수보다 적음')
    case['members'] = first_member
    return case


def prepare_plan(plan):
    prepare_case('warmup', plan['warmup'], plan['quotesPerSecond'])
    for name, case in plan['cases'].items():
        prepare_case(name, case, plan['quotesPerSecond'])
    return plan


def load_plan(path):
    """파일의 부하에 fsync 비교와 장애 시험을 더함, 같은 구간 정의를 되풀이해 적지 않으려고 여기서 만듦"""
    plan = json.loads(Path(path).read_text())
    plan['cases']['spike-2000-everysec'] = deepcopy(plan['cases']['spike-2000']) | {'appendfsync': 'everysec'}
    for name, fault in plan.pop('faults').items():
        case = deepcopy(plan['faultCase'])
        case['steps'][0]['fault'] = fault
        plan['cases'][f'fault-{name}'] = case
    del plan['faultCase']
    return prepare_plan(plan)


def percentile(values, percent):
    """가장 가까운 순위 방식, 값이 없으면 없음"""
    ordered = sorted(values)
    return ordered[max(0, math.ceil(len(ordered) * percent / 100) - 1)] if ordered else None


def summarize_delays(delays):
    return {'count': len(delays), 'p50': percentile(delays, 50), 'p95': percentile(delays, 95),
            'p99': percentile(delays, 99), 'max': max(delays, default=None)}


def shown(value):
    """사람이 읽는 출력용 값, 판정에는 쓰지 않음"""
    if value is None:
        return '-'
    return round(value, 3) if isinstance(value, float) else value


def goal(name, value, limit):
    return {'name': name, 'value': value, 'limit': limit, 'passed': value is not None and value <= limit}


# 이미 받은 회원이 이 답을 받으면 시험 조건이 아니라 발급 기록이 틀린 것
REJUDGED_OUTCOMES = ('success', 'sold_out')


def requested_during_peak(step, segments, at):
    """정상 종료는 끝날 때까지 몇 초가 걸리므로 멈추라고 명령한 시각으로 판단"""
    started = next(segment['startedAtEpochMs'] for segment in segments if segment['name'] == 'peak')
    seconds = next(segment['seconds'] for segment in step['segments'] if segment['name'] == 'peak')
    return started is not None and started <= at < started + seconds * 1000


def observation_reasons(row):
    """어느 부하에서나 측정을 믿을 수 없게 하는 발생기, 호스트, 관측의 문제"""
    reasons = []
    generator = row['client']['generator']
    lateness = generator['latenessP99Ms']
    if generator['droppedPulses'] or lateness is None or lateness > MAX_PULSE_LATENESS_P99_MS:
        reasons.append(f"발생기 지연: 박동 {generator['pulses']}/{generator['plannedPulses']}, "
                       f"빠짐 {generator['droppedPulses']}, p99 {shown(lateness)}ms")
    if generator['clockStepBacks']:
        reasons.append(f"측정 중 시각이 뒤로 물림: 음수로 나온 응답 시간 {generator['clockStepBacks']}건")
    memory = row['host']['minMemoryFreePercent']
    if memory is None or memory < MIN_MEMORY_FREE_PERCENT:
        reasons.append(f'호스트 여유 메모리 부족: {memory}%')
    if row['diagnosticErrors']:
        reasons.append('관측 실패: ' + ', '.join(sorted(set(row['diagnosticErrors']))))
    return reasons


def invalid_reasons(step, row):
    reasons = observation_reasons(row)
    segments = row['client']['segments']
    unobserved = [segment['name'] for segment in segments if not segment['database']['samples']]
    # 장애 시험은 MySQL이나 앱이 멈춰 관측이 끊기므로 DB를 표본으로 보지 않음
    if unobserved and 'fault' not in row:
        reasons.append('커넥션 표본 없음: ' + ', '.join(unobserved))
    if 'fault' in row and not row['fault']['acknowledgedUnsaved']:
        reasons.append('장애 순간에 저장을 기다리던 발급이 없음')
    if 'fault' in row and not requested_during_peak(step, segments, row['fault']['stopRequestedAtEpochMs']):
        reasons.append('급증 구간 밖에서 낸 장애')
    answered = sum(segment['outcomes']['success'] for segment in segments)
    if row['acknowledged'] != answered:
        reasons.append(f"받은 회원 기록 누락: 성공 응답 {answered}, 기록 {row['acknowledged']}")
    unavailable = sum(segment['outcomes']['unavailable'] for segment in segments)
    if row['unavailable'] not in (None, unavailable):
        reasons.append(f"CP012를 받은 회원 기록 누락: 응답 {unavailable}, 기록 {row['unavailable']}")
    judged = REJUDGED_OUTCOMES if step.get('members') == 'issued' else ()
    strange = {name: count for segment in segments for name, count in segment['outcomes'].items()
               if count and name not in (*step['expect'], *OVERLOAD_OUTCOMES, *judged)}
    if strange:
        reasons.append(f'기대하지 않은 응답: {strange}')
    return reasons


def evaluate(step, row):
    """무효 사유와 design 목표별 통과 여부, 목표 미달과 무효를 구분"""
    segments = row['client']['segments']
    inventory = row['inventory']
    outcomes = {name: sum(s['outcomes'][name] for s in segments) for name in OUTCOMES}
    sent = sum(s['sent'] for s in segments)
    goals = [
        goal('초과·중복 발급', inventory['overIssued'] + inventory['duplicated'], 0),
        goal('답한 발급의 유실', inventory['lost'], 0),
        goal('저장되지 않고 남은 발급', inventory['pending'] + inventory['quarantined'], 0),
        goal('받은 회원에게 발급 안 됨으로 답함', row['wrongNotIssued'], 0),
    ]
    if row['savedAfterUnavailable'] is not None:
        goals.append(goal('CP012를 받은 회원에게 저장', row['savedAfterUnavailable'], 0))
    if outcomes['sold_out'] and step.get('members') != 'issued':
        goals.append(goal('매진인데 남은 재고', inventory['stock'] - inventory['issued'], 0))
    if step.get('members') == 'issued':
        goals.append(goal('받은 회원이 받은 중복 아닌 판정', sum(outcomes[name] for name in REJUDGED_OUTCOMES), 0))
    if 'fault' in row:
        goals.append(goal('복구 뒤 저장 완료(초)', row['fault']['savedAfterRecoverySeconds'], GOAL_RECOVERY_SECONDS))
    else:
        goals += load_goals(step, segments, outcomes, row['server'])
    per_request = {key: round(row['server'][key] / sent, 2) if sent and row['server'].get(key) is not None else None
                   for key in ('couponStatements', 'transactions')}
    if any('quotes' in s for s in segments):
        # 트랜잭션은 앱 전체에서 세므로 견적을 함께 보내면 발급의 몫을 가를 수 없음
        per_request['transactions'] = None
    if not set(step['expect']) - {'sold_out', 'duplicate'}:
        # 트랜잭션 수에는 앱의 주기 작업도 섞이므로 판정은 발급 경로만 쓰는 두 테이블의 문장 수로
        goals.append(goal('거절의 DB 사용', row['server']['couponStatements'], 0))
    return {'invalidReasons': invalid_reasons(step, row), 'goals': goals, 'outcomes': outcomes,
            'perRequest': per_request}


def load_goals(step, segments, outcomes, server):
    """장애가 없을 때만 지켜야 하는 응답, 저장 시간, DB 사용 목표"""
    checks = [s['checks'] for s in segments if 'checks' in s]
    goals = [
        goal('보내지 못한 요청', sum(s['unsent'] for s in segments), 0),
        goal('실패한 발급 응답', sum(outcomes[name] for name in OVERLOAD_OUTCOMES if name not in step['expect']), 0),
        goal('보내지 못한 견적', sum(s['quotes']['unsent'] for s in segments if 'quotes' in s), 0),
        goal('실패한 견적 응답', sum(s['quotes']['failed'] for s in segments if 'quotes' in s), 0),
        goal('보내지 못한 확인', sum(c['unsent'] for c in checks), 0),
        goal('실패한 확인 응답', sum(c['statuses']['failed'] for c in checks), 0),
    ]
    usual = [s['saveDelayMs']['p95'] for s in segments if s['name'] != 'peak' and s['saveDelayMs']['count']]
    if usual:
        goals.append(goal('평소 저장 지연 p95', max(usual), GOAL_USUAL_SAVE_P95_MS))
    by_name = {s['name']: s for s in segments}
    peak = by_name.get('peak')
    if peak:
        goals += [goal('급증 구간 p95', peak['durationMs']['p95'], GOAL_PEAK_P95_MS),
                  goal('급증 구간 p99', peak['durationMs']['p99'], GOAL_PEAK_P99_MS),
                  goal('급증 저장 지연 p95', peak['saveDelayMs']['p95'], GOAL_PEAK_SAVE_P95_MS),
                  goal('급증 저장 지연 최대', peak['saveDelayMs']['max'], GOAL_PEAK_SAVE_MAX_MS),
                  goal('발급이 쓰는 DB 커넥션', server['couponConnectionsMax'], GOAL_COUPON_CONNECTIONS)]
        before = by_name.get('before')
        if before and 'quotes' in before:
            quiet, busy = before['quotes']['durationMs']['p95'], peak['quotes']['durationMs']['p95']
            goals.append(goal('급증 중 견적 p95 배율', busy / quiet if quiet and busy else None,
                              GOAL_QUOTE_P95_RATIO))
    return goals
