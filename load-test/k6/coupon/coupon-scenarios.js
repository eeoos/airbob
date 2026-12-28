// 한 회차의 구간별 발급 부하와 발급 결과 확인, 또는 한 이벤트의 상세 조회 부하를 예약 견적 부하와 함께 보내는 k6 스크립트
// run_local_e2e.py나 run_promotion_detail.py가 STEP_SPEC과 세션 파일을 넘겨 실행
import http from 'k6/http';
import exec from 'k6/execution';
import { SharedArray } from 'k6/data';
import { Counter, Trend } from 'k6/metrics';
import {
  CHECK_STATUSES, classifyCouponIssueResponse, classifyIssueCheck, clockSteppedBack, OUTCOMES, scenarioMetric,
  summarizeDetailSegments, summarizeSegments, waitedMs,
} from './coupon-benchmark-fixture.js';

const spec = JSON.parse(__ENV.STEP_SPEC);
const sessions = new SharedArray('sessions', () => JSON.parse(open(__ENV.SESSION_FILE)));
const quoteSessions = new SharedArray('quote-sessions', () => JSON.parse(open(__ENV.QUOTE_SESSION_FILE)));
const quote = spec.quote;

const startedAt = new Trend('scenario_started_at');
const issueElapsed = new Trend('coupon_issue_elapsed', true);
const outcomes = Object.fromEntries(OUTCOMES.map((name) => [name, new Counter(`coupon_issue_${name}`)]));
const checkElapsed = new Trend('coupon_check_elapsed', true);
const checkStatuses = Object.fromEntries(CHECK_STATUSES.map((name) => [name, new Counter(`coupon_check_${name}`)]));
const detailElapsed = new Trend('promotion_detail_elapsed', true);
const detailFailed = new Counter('promotion_detail_failed');
const detailInTime = new Counter('promotion_detail_in_time');
const quoteElapsed = new Trend('reservation_quote_elapsed', true);
const quoteFailed = new Counter('reservation_quote_failed');
const pulseLateness = new Trend('generator_pulse_lateness', true);
const clockStepBacks = new Counter('generator_clock_step_backs');

const REQUEST_TIMEOUT = '30s';
const GRACEFUL_STOP = '35s';
// 화면이 발급에 성공한 뒤 처음 저장을 확인하는 시각
const CHECK_DELAY_SECONDS = 1;
const PULSES_PER_SECOND = 20;
// 5초 동안 멈춰도 박동이 빠지지 않는 수, 하나라도 빠지면 뒤의 예정 시각이 밀려 지연을 잴 수 없음
const PULSE_VUS = 100;

const scenarios = {};
const thresholds = {};
// k6는 임계값에 적힌 태그 조합만 요약에 남기므로, 늘 참인 임계값으로 구간별 집계를 요청
// 벽시계로 잰 시간은 음수일 수 있어(elapsedSince) min>=0은 늘 참이 아님
function keep(scenario, names) {
  for (const [name, expression] of names) thresholds[scenarioMetric(name, scenario)] = [expression];
}
for (const segment of spec.segments) {
  const common = { executor: 'constant-arrival-rate', timeUnit: '1s', duration: `${segment.seconds}s`,
    startTime: `${segment.startSeconds}s`, gracefulStop: GRACEFUL_STOP };
  if (spec.promotionId) {
    scenarios[`detail-${segment.name}`] = { ...common, exec: 'readDetail', rate: segment.rate,
      preAllocatedVUs: segment.vus, maxVUs: segment.vus };
    keep(`detail-${segment.name}`, [['http_reqs', 'count>=0'], ['scenario_started_at', 'max>=0'],
      ['promotion_detail_elapsed', 'max>=0'], ['promotion_detail_failed', 'count>=0'],
      ['promotion_detail_in_time', 'count>=0']]);
  } else {
    scenarios[`issue-${segment.name}`] = { ...common, exec: 'issue', rate: segment.rate,
      preAllocatedVUs: segment.vus, maxVUs: segment.vus };
    keep(`issue-${segment.name}`, [['http_reqs', 'count>=0'], ['scenario_started_at', 'max>=0'],
      ['coupon_issue_elapsed', 'max>=0'], ...OUTCOMES.map((name) => [`coupon_issue_${name}`, 'count>=0'])]);
  }
  if (segment.checkVus) {
    scenarios[`check-${segment.name}`] = { ...common, exec: 'checkIssue', rate: segment.rate,
      startTime: `${segment.startSeconds + CHECK_DELAY_SECONDS}s`, preAllocatedVUs: segment.checkVus,
      maxVUs: segment.checkVus };
    keep(`check-${segment.name}`, [['http_reqs', 'count>=0'], ['coupon_check_elapsed', 'max>=0'],
      ...CHECK_STATUSES.map((name) => [`coupon_check_${name}`, 'count>=0'])]);
  }
  if (quote) {
    scenarios[`quote-${segment.name}`] = { ...common, exec: 'createQuote', rate: quote.perSecond,
      preAllocatedVUs: quote.vus, maxVUs: quote.vus };
    keep(`quote-${segment.name}`, [['http_reqs', 'count>=0'], ['reservation_quote_failed', 'count>=0'],
      ['reservation_quote_elapsed', 'max>=0']]);
  }
}
// 요청을 보내지 않고 제시간에 시작했는지만 재는 박동, 발생기 자원이 모자라면 늦어지거나 빠짐
scenarios.pulse = { executor: 'constant-arrival-rate', exec: 'pulse', rate: PULSES_PER_SECOND, timeUnit: '1s',
  duration: `${spec.durationSeconds}s`, preAllocatedVUs: PULSE_VUS, maxVUs: PULSE_VUS };
keep('pulse', [['dropped_iterations', 'count>=0']]);

export const options = { scenarios, thresholds,
  // 앱 컨테이너를 다시 시작하면 주소가 바뀔 수 있어 장애 시험에서는 이름을 다시 찾음
  ...(spec.fault ? { dns: { ttl: '1s' } } : {}),
  summaryTrendStats: ['min', 'p(50)', 'p(95)', 'p(99)', 'max', 'count'] };

// 요청에 걸린 벽시계 시간, Docker VM이 시각을 맞추며 뒤로 물리면 음수가 되므로 세어 두고 그 단계를 무효로 판정
function elapsedSince(begin) {
  const elapsed = Date.now() - begin;
  if (elapsed < 0) clockStepBacks.add(1);
  return elapsed;
}

// 이 반복이 맡은 회원의 순서, 실행기가 예정보다 한 건 더 시작할 수 있어 다음 구간의 회원이면 없음
function memberPosition(kind) {
  const segment = spec.segments.find((candidate) => `${kind}-${candidate.name}` === exec.scenario.name);
  const index = exec.scenario.iterationInTest;
  return index < segment.planned ? segment.offset + index : null;
}

export function issue() {
  const position = memberPosition('issue');
  if (position === null) return;
  startedAt.add(exec.scenario.startTime);
  const cookies = sessions.length === 0 ? {} : { SESSION_ID: sessions[position % sessions.length] };
  const begin = Date.now();
  const response = http.post(`${__ENV.BASE_URL}/api/v1/coupons/${spec.couponId}/issue`, null,
    { cookies, timeout: REQUEST_TIMEOUT });
  // 연결을 기다린 시간까지 사용자가 겪는 시간이라 k6의 http_req_duration 대신 직접 잼
  issueElapsed.add(elapsedSince(begin));
  const outcome = classifyCouponIssueResponse(response.status, response.body);
  outcomes[outcome].add(1);
  // 답한 발급이 모두 저장됐는지 회원별로 대조할 기록, run_local_e2e.py가 읽음
  if (outcome === 'success') console.log(`issued ${position} ${Date.now()}`);
  // 발급되지 않았다고 답한(CP012) 회원에게 저장된 쿠폰이 없는지 대조할 기록
  if (outcome === 'unavailable') console.log(`unavailable ${position} ${Date.now()}`);
  if (['unexpected', 'no_response', 'not_issuable'].includes(outcome)) {
    console.warn(`issue ${outcome}: status=${response.status} error=${response.error} body=${response.body}`);
  }
}

export function checkIssue() {
  const position = memberPosition('check');
  if (position === null) return;
  const begin = Date.now();
  const response = http.get(`${__ENV.BASE_URL}/api/v1/coupons/${spec.couponId}/issue`,
    { cookies: { SESSION_ID: sessions[position % sessions.length] }, timeout: REQUEST_TIMEOUT });
  checkElapsed.add(elapsedSince(begin));
  const status = classifyIssueCheck(response.status, response.body);
  checkStatuses[status].add(1);
  // 이미 201을 받은 회원이면 틀린 답이라 받은 시각과 견줄 기록
  if (status === 'NOT_ISSUED') console.log(`not-issued ${position} ${begin}`);
  if (status === 'failed') {
    console.warn(`check failed: status=${response.status} error=${response.error} body=${response.body}`);
  }
}

export function readDetail() {
  const position = memberPosition('detail');
  if (position === null) return;
  startedAt.add(exec.scenario.startTime);
  const begin = Date.now();
  const response = http.get(`${__ENV.BASE_URL}/api/v1/promotions/${spec.promotionId}`,
    { cookies: { SESSION_ID: sessions[position % sessions.length] }, timeout: REQUEST_TIMEOUT });
  // 캐시에 있으면 1ms가 안 걸려 벽시계로는 가를 수 없음, 벽시계는 뒤로 물렸는지 볼 때만 씀
  const waited = waitedMs(response.timings);
  if (clockSteppedBack(Date.now() - begin, waited)) clockStepBacks.add(1);
  detailElapsed.add(waited);
  if (response.status !== 200) {
    detailFailed.add(1);
    console.warn(`detail failed: status=${response.status} error=${response.error} body=${response.body}`);
    return;
  }
  // 밀린 요청은 부하가 끝난 뒤에도 답을 받으므로, 감당한 양은 구간이 끝나기 전에 받은 답으로만 셈
  const { seconds } = spec.segments.find((candidate) => `detail-${candidate.name}` === exec.scenario.name);
  if (Date.now() < exec.scenario.startTime + seconds * 1000) detailInTime.add(1);
}

function dateAfter(first, days) {
  return new Date(Date.parse(first) + days * 86400000).toISOString().slice(0, 10);
}

export function createQuote() {
  const index = exec.scenario.iterationInTest;
  if (index >= quote.perSecond * spec.segments.find((s) => `quote-${s.name}` === exec.scenario.name).seconds) return;
  const checkIn = index % quote.checkInDays;
  const begin = Date.now();
  const response = http.post(`${__ENV.BASE_URL}/api/v1/reservation-quotes`, JSON.stringify({
    accommodation_id: quote.accommodationIds[index % quote.accommodationIds.length],
    check_in_date: dateAfter(quote.firstCheckIn, checkIn),
    check_out_date: dateAfter(quote.firstCheckIn, checkIn + 2),
    guest_count: 2,
  }), { cookies: { SESSION_ID: quoteSessions[index % quoteSessions.length] },
    headers: { 'Content-Type': 'application/json' }, timeout: REQUEST_TIMEOUT });
  quoteElapsed.add(elapsedSince(begin));
  if (response.status !== 201) {
    quoteFailed.add(1);
    console.warn(`quote failed: status=${response.status} error=${response.error} body=${response.body}`);
  }
}

export function pulse() {
  const scheduled = exec.scenario.startTime + (exec.scenario.iterationInTest * 1000) / PULSES_PER_SECOND;
  pulseLateness.add(Math.max(0, Date.now() - scheduled));
}

export function handleSummary(data) {
  const lateness = data.metrics.generator_pulse_lateness?.values || {};
  const summarize = spec.promotionId ? summarizeDetailSegments : summarizeSegments;
  return { stdout: JSON.stringify({
    segments: summarize(data.metrics, spec.segments, quote ? quote.perSecond : 0),
    generator: {
      pulses: lateness.count || 0,
      plannedPulses: spec.durationSeconds * PULSES_PER_SECOND,
      droppedPulses: data.metrics[scenarioMetric('dropped_iterations', 'pulse')]?.values.count || 0,
      latenessP99Ms: lateness['p(99)'] ?? null,
      latenessMaxMs: lateness.max ?? null,
      clockStepBacks: data.metrics.generator_clock_step_backs?.values.count || 0,
    },
  }, null, 2) };
}
