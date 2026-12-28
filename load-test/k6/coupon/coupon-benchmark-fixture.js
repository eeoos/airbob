// 쿠폰 발급 부하의 응답 분류와 결과 요약(k6와 테스트가 함께 쓰는 순수 함수)

export const OUTCOMES = ['success', 'sold_out', 'duplicate', 'not_issuable', 'unavailable', 'unknown', 'authentication',
  'no_response', 'unexpected'];
// 발급 결과 확인의 답, failed는 200이 아닌 응답
export const CHECK_STATUSES = ['SAVED', 'SAVING', 'NOT_ISSUED', 'failed'];

const ERROR_OUTCOMES = {
  '409:CP002': 'sold_out',
  '409:CP003': 'duplicate',
  '409:CP005': 'not_issuable',
  '503:CP012': 'unavailable',
  '503:CP015': 'unknown',
};

// 상태 코드만으로 성공을 정하지 않고 응답 본문의 result까지 확인
export function classifyCouponIssueResponse(status, body) {
  if (status === 0) return 'no_response';
  if (status === 401 || status === 403) return 'authentication';
  // 표에 없는 4xx(없는 캠페인, 잘못된 요청)는 부하가 아니라 시험 조건이 깨진 것이라 회차를 무효로 만드는 쪽으로 분류
  const unknown = status >= 400 && status < 500 ? 'not_issuable' : 'unexpected';
  let parsed;
  try {
    parsed = JSON.parse(body);
  } catch (_) {
    return unknown;
  }
  if (status === 201) return parsed?.result === 'SUCCESS' ? 'success' : 'unexpected';
  return ERROR_OUTCOMES[`${status}:${parsed?.error?.code}`] || unknown;
}

export function classifyIssueCheck(status, body) {
  if (status !== 200) return 'failed';
  try {
    const answer = JSON.parse(body)?.data?.status;
    return CHECK_STATUSES.includes(answer) ? answer : 'failed';
  } catch (_) {
    return 'failed';
  }
}

/** 연결을 기다린 때부터 답을 다 받을 때까지, k6의 blocked에 연결을 맺은 시간(connecting)이 들어 있어 따로 더하지 않음 */
export function waitedMs(timings) {
  return timings.blocked + timings.duration;
}

/** Docker VM이 시각을 맞추며 뒤로 물린 요청, 1ms보다 적게 물리면 벽시계 차이는 0이라 더 잘게 재서 기록한 시간도 확인 */
export function clockSteppedBack(wallMs, recordedMs) {
  return wallMs < 0 || recordedMs < 0;
}

// 실행기가 못 보낸 요청은 VU에 닿기 전에 버려져 사용자 태그가 없고 k6의 scenario 태그만 있음
export function scenarioMetric(name, scenario) {
  return `${name}{scenario:${scenario}}`;
}

function values(metrics, name, scenario) {
  return metrics[scenarioMetric(name, scenario)]?.values || {};
}

function percentiles(found) {
  // 견적 배율처럼 작은 값끼리 나누는 판정이 뒤집히지 않게 반올림은 출력할 때만 함
  const value = (name) => found[name] ?? null;
  return { p50: value('p(50)'), p95: value('p(95)'), p99: value('p(99)'), max: value('max') };
}

function summarizeQuotes(metrics, segment, quotesPerSecond) {
  const quote = `quote-${segment.name}`;
  const planned = quotesPerSecond * segment.seconds;
  const sent = values(metrics, 'http_reqs', quote).count || 0;
  return {
    planned,
    sent,
    unsent: planned - sent,
    failed: values(metrics, 'reservation_quote_failed', quote).count || 0,
    durationMs: percentiles(values(metrics, 'reservation_quote_elapsed', quote)),
  };
}

/** 구간마다 보낸 상세 조회, 못 보낸 조회, 200이 아닌 응답, 구간이 끝나기 전에 답한 수, 응답 시간 요약, 견적은 보낸 구간에만 있음 */
export function summarizeDetailSegments(metrics, segments, quotesPerSecond) {
  return segments.map((segment) => {
    const detail = `detail-${segment.name}`;
    const sent = values(metrics, 'http_reqs', detail).count || 0;
    return {
      name: segment.name,
      startedAtEpochMs: values(metrics, 'scenario_started_at', detail).min ?? null,
      planned: segment.planned,
      sent,
      unsent: segment.planned - sent,
      failed: values(metrics, 'promotion_detail_failed', detail).count || 0,
      answeredInTime: values(metrics, 'promotion_detail_in_time', detail).count || 0,
      durationMs: percentiles(values(metrics, 'promotion_detail_elapsed', detail)),
      ...(quotesPerSecond > 0 ? { quotes: summarizeQuotes(metrics, segment, quotesPerSecond) } : {}),
    };
  });
}

/** 구간마다 보낸 요청, 못 보낸 요청, 결과별 건수, 응답 시간 요약, 견적과 확인 요청은 보낸 구간에만 있음 */
export function summarizeSegments(metrics, segments, quotesPerSecond) {
  return segments.map((segment) => {
    const issue = `issue-${segment.name}`;
    const sent = values(metrics, 'http_reqs', issue).count || 0;
    const result = {
      name: segment.name,
      startedAtEpochMs: values(metrics, 'scenario_started_at', issue).min ?? null,
      planned: segment.planned,
      sent,
      unsent: segment.planned - sent,
      outcomes: Object.fromEntries(OUTCOMES.map((outcome) => (
        [outcome, values(metrics, `coupon_issue_${outcome}`, issue).count || 0]))),
      durationMs: percentiles(values(metrics, 'coupon_issue_elapsed', issue)),
    };
    if (quotesPerSecond > 0) result.quotes = summarizeQuotes(metrics, segment, quotesPerSecond);
    if (segment.checkVus) {
      const check = `check-${segment.name}`;
      const sentChecks = values(metrics, 'http_reqs', check).count || 0;
      result.checks = {
        planned: segment.planned,
        sent: sentChecks,
        unsent: segment.planned - sentChecks,
        statuses: Object.fromEntries(CHECK_STATUSES.map((status) => (
          [status, values(metrics, `coupon_check_${status}`, check).count || 0]))),
        durationMs: percentiles(values(metrics, 'coupon_check_elapsed', check)),
      };
    }
    return result;
  });
}
