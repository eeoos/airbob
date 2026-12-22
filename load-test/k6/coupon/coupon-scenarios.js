// 한 캠페인에 구간별 발급 부하와 예약 견적 부하를 함께 보내는 k6 스크립트
// run_local_e2e.py가 STEP_SPEC과 세션 파일을 넘겨 실행
import http from 'k6/http';
import exec from 'k6/execution';
import { SharedArray } from 'k6/data';
import { Counter, Trend } from 'k6/metrics';
import { classifyCouponIssueResponse, OUTCOMES, scenarioMetric, summarizeSegments } from './coupon-benchmark-fixture.js';

const spec = JSON.parse(__ENV.STEP_SPEC);
const sessions = new SharedArray('sessions', () => JSON.parse(open(__ENV.SESSION_FILE)));
const quoteSessions = new SharedArray('quote-sessions', () => JSON.parse(open(__ENV.QUOTE_SESSION_FILE)));
const quote = spec.quote;

const startedAt = new Trend('scenario_started_at');
const issueElapsed = new Trend('coupon_issue_elapsed', true);
const outcomes = Object.fromEntries(OUTCOMES.map((name) => [name, new Counter(`coupon_issue_${name}`)]));
const quoteElapsed = new Trend('reservation_quote_elapsed', true);
const quoteFailed = new Counter('reservation_quote_failed');
const pulseLateness = new Trend('generator_pulse_lateness', true);

const REQUEST_TIMEOUT = '30s';
const GRACEFUL_STOP = '35s';
const PULSES_PER_SECOND = 20;
// 5초 동안 멈춰도 박동이 빠지지 않는 수, 하나라도 빠지면 뒤의 예정 시각이 밀려 지연을 잴 수 없음
const PULSE_VUS = 100;

const scenarios = {};
const thresholds = {};
// k6는 임계값에 적힌 태그 조합만 요약에 남기므로, 늘 참인 임계값으로 구간별 집계를 요청
function keep(scenario, names) {
  for (const [name, expression] of names) thresholds[scenarioMetric(name, scenario)] = [expression];
}
for (const segment of spec.segments) {
  const common = { executor: 'constant-arrival-rate', timeUnit: '1s', duration: `${segment.seconds}s`,
    startTime: `${segment.startSeconds}s`, gracefulStop: GRACEFUL_STOP };
  scenarios[`issue-${segment.name}`] = { ...common, exec: 'issue', rate: segment.rate,
    preAllocatedVUs: segment.vus, maxVUs: segment.vus };
  keep(`issue-${segment.name}`, [['http_reqs', 'count>=0'], ['scenario_started_at', 'min>=0'],
    ['coupon_issue_elapsed', 'min>=0'], ...OUTCOMES.map((name) => [`coupon_issue_${name}`, 'count>=0'])]);
  if (quote) {
    scenarios[`quote-${segment.name}`] = { ...common, exec: 'createQuote', rate: quote.perSecond,
      preAllocatedVUs: quote.vus, maxVUs: quote.vus };
    keep(`quote-${segment.name}`, [['http_reqs', 'count>=0'], ['reservation_quote_failed', 'count>=0'],
      ['reservation_quote_elapsed', 'min>=0']]);
  }
}
// 요청을 보내지 않고 제시간에 시작했는지만 재는 박동, 발생기 자원이 모자라면 늦어지거나 빠짐
scenarios.pulse = { executor: 'constant-arrival-rate', exec: 'pulse', rate: PULSES_PER_SECOND, timeUnit: '1s',
  duration: `${spec.durationSeconds}s`, preAllocatedVUs: PULSE_VUS, maxVUs: PULSE_VUS };
keep('pulse', [['dropped_iterations', 'count>=0']]);

export const options = { scenarios, thresholds,
  summaryTrendStats: ['min', 'p(50)', 'p(95)', 'p(99)', 'max', 'count'] };

export function issue() {
  const segment = spec.segments.find((candidate) => `issue-${candidate.name}` === exec.scenario.name);
  const index = exec.scenario.iterationInTest;
  // 실행기가 예정보다 한 건 더 시작할 수 있어 다음 구간의 회원을 쓰지 않게 멈춤
  if (index >= segment.planned) return;
  startedAt.add(exec.scenario.startTime);
  const cookies = sessions.length === 0 ? {} : { SESSION_ID: sessions[(segment.offset + index) % sessions.length] };
  const begin = Date.now();
  const response = http.post(`${__ENV.BASE_URL}/api/v1/coupons/${spec.couponId}/issue`, null,
    { cookies, timeout: REQUEST_TIMEOUT });
  // 연결을 기다린 시간까지 사용자가 겪는 시간이라 k6의 http_req_duration 대신 직접 잼
  issueElapsed.add(Date.now() - begin);
  const outcome = classifyCouponIssueResponse(response.status, response.body);
  outcomes[outcome].add(1);
  if (['unexpected', 'no_response', 'not_issuable'].includes(outcome)) {
    console.warn(`issue ${outcome}: status=${response.status} error=${response.error} body=${response.body}`);
  }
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
  quoteElapsed.add(Date.now() - begin);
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
  return { stdout: JSON.stringify({
    segments: summarizeSegments(data.metrics, spec.segments, quote ? quote.perSecond : 0),
    generator: {
      pulses: lateness.count || 0,
      plannedPulses: spec.durationSeconds * PULSES_PER_SECOND,
      droppedPulses: data.metrics[scenarioMetric('dropped_iterations', 'pulse')]?.values.count || 0,
      latenessP99Ms: lateness['p(99)'] ?? null,
      latenessMaxMs: lateness.max ?? null,
    },
  }, null, 2) };
}
