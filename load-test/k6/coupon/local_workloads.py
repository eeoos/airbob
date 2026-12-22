"""로컬 쿠폰 부하의 계획 검사와 회차 판정, 인프라와 요청 없이 계산만"""
import json
from pathlib import Path

OUTCOMES = ('success', 'sold_out', 'duplicate', 'not_issuable', 'contended', 'authentication', 'no_response',
            'unexpected')
# 앱이 부하를 감당하지 못해 나올 수 있는 응답, 회차를 무효로 만들지 않고 실패한 응답으로 집계
OVERLOAD_OUTCOMES = ('contended', 'no_response', 'unexpected')

# openspec 변경 coupon-redis-kafka-issuance의 design 목표값
GOAL_PEAK_P95_MS = 200
GOAL_PEAK_P99_MS = 500
GOAL_COUPON_CONNECTIONS = 3
GOAL_QUOTE_P95_RATIO = 1.5

# VU마다 연결을 하나씩 열어 두므로 합이 Tomcat 기본 max-connections(8,192)를 넘으면 발급과 무관한 대기가 생김
# 견적이 구간마다 여는 연결 500개씩을 뺀 값
MAX_ISSUE_CONNECTIONS = 6600

# 발생기 자원 부족의 기준
MAX_PULSE_LATENESS_P99_MS = 100
MIN_MEMORY_FREE_PERCENT = 10


def require(condition, message):
    if not condition:
        raise ValueError(message)


def prepare_case(name, case):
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
        require(sum(segment['vus'] for segment in step['segments']) <= MAX_ISSUE_CONNECTIONS, f'{name}: vus 합이 연결 한도를 넘음')
        step.update(durationSeconds=start, planned=planned, firstMember=first_member)
        if members == 'new':
            first_member += planned
            require(step['expect'] != ['success'] or case['stock'] >= first_member, f'{name}: 재고가 요청 수보다 적음')
    case['members'] = first_member
    return case


def prepare_plan(plan):
    prepare_case('warmup', plan['warmup'])
    for name, case in plan['cases'].items():
        prepare_case(name, case)
    return plan


def load_plan(path):
    return prepare_plan(json.loads(Path(path).read_text()))


def goal(name, value, limit):
    return {'name': name, 'value': value, 'limit': limit, 'passed': value is not None and value <= limit}


def invalid_reasons(step, row):
    reasons = []
    generator = row['client']['generator']
    lateness = generator['latenessP99Ms']
    if (generator['pulses'] < generator['plannedPulses'] * 0.99 or lateness is None
            or lateness > MAX_PULSE_LATENESS_P99_MS):
        reasons.append(f"발생기 지연: 박동 {generator['pulses']}/{generator['plannedPulses']}, p99 {lateness}ms")
    memory = row['host']['minMemoryFreePercent']
    if memory is None or memory < MIN_MEMORY_FREE_PERCENT:
        reasons.append(f'호스트 여유 메모리 부족: {memory}%')
    if row['diagnosticErrors']:
        reasons.append('관측 실패: ' + ', '.join(sorted(set(row['diagnosticErrors']))))
    strange = {name: count for segment in row['client']['segments'] for name, count in segment['outcomes'].items()
               if count and name not in step['expect'] and name not in OVERLOAD_OUTCOMES}
    if strange:
        reasons.append(f'기대하지 않은 응답: {strange}')
    return reasons


def evaluate(step, row):
    """무효 사유와 design 목표별 통과 여부, 목표 미달과 무효를 구분"""
    segments = row['client']['segments']
    inventory = row['inventory']
    outcomes = {name: sum(s['outcomes'][name] for s in segments) for name in OUTCOMES}
    sent = sum(s['sent'] for s in segments)
    stored = inventory['issued'] - inventory['issuedBeforeStep']
    goals = [
        goal('보내지 못한 요청', sum(s['unsent'] for s in segments), 0),
        goal('실패한 발급 응답', sum(outcomes[name] for name in OVERLOAD_OUTCOMES if name not in step['expect']), 0),
        goal('실패한 견적 응답', sum(s['quotes']['failed'] for s in segments if 'quotes' in s), 0),
        goal('초과·중복 발급', inventory['overIssued'] + inventory['duplicated'], 0),
        goal('답한 발급의 유실', max(0, outcomes['success'] - stored), 0),
    ]
    by_name = {s['name']: s for s in segments}
    peak = by_name.get('peak')
    if peak:
        goals += [goal('급증 구간 p95', peak['durationMs']['p95'], GOAL_PEAK_P95_MS),
                  goal('급증 구간 p99', peak['durationMs']['p99'], GOAL_PEAK_P99_MS),
                  goal('발급이 쓰는 DB 커넥션', peak['database']['couponConnectionsMax'], GOAL_COUPON_CONNECTIONS)]
        before = by_name.get('before')
        if before and 'quotes' in before:
            usual, busy = before['quotes']['durationMs']['p95'], peak['quotes']['durationMs']['p95']
            goals.append(goal('급증 중 견적 p95 배율', round(busy / usual, 2) if usual and busy else None,
                              GOAL_QUOTE_P95_RATIO))
    per_request = {key: round(row['server'][key] / sent, 2) if sent else None
                   for key in ('sqlStatements', 'transactions')}
    if not set(step['expect']) - {'sold_out', 'duplicate'}:
        # 트랜잭션 수에는 앱의 주기 작업도 섞이므로 판정은 발급 경로에서만 센 SQL 수로
        goals.append(goal('거절의 DB 사용', per_request['sqlStatements'], 0))
    return {'invalidReasons': invalid_reasons(step, row), 'goals': goals, 'outcomes': outcomes,
            'perRequest': per_request}
