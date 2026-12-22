// 쿠폰 발급 부하의 응답 분류와 결과 요약(k6와 테스트가 함께 쓰는 순수 함수)

export const OUTCOMES = ['success', 'sold_out', 'duplicate', 'not_issuable', 'contended', 'authentication',
  'no_response', 'unexpected'];

const ERROR_OUTCOMES = {
  '409:CP002': 'sold_out',
  '409:CP003': 'duplicate',
  '409:CP005': 'not_issuable',
  '503:CP012': 'contended',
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

// 실행기가 못 보낸 요청은 VU에 닿기 전에 버려져 사용자 태그가 없고 k6의 scenario 태그만 있음
export function scenarioMetric(name, scenario) {
  return `${name}{scenario:${scenario}}`;
}

function values(metrics, name, scenario) {
  return metrics[scenarioMetric(name, scenario)]?.values || {};
}

function percentiles(found) {
  const rounded = (name) => (found[name] === undefined ? null : Math.round(found[name]));
  return { p50: rounded('p(50)'), p95: rounded('p(95)'), p99: rounded('p(99)'), max: rounded('max') };
}

/** 구간마다 보낸 요청, 못 보낸 요청, 결과별 건수, 응답 시간 요약 */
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
    if (quotesPerSecond > 0) {
      const quote = `quote-${segment.name}`;
      const planned = quotesPerSecond * segment.seconds;
      const sentQuotes = values(metrics, 'http_reqs', quote).count || 0;
      result.quotes = {
        planned,
        sent: sentQuotes,
        unsent: planned - sentQuotes,
        failed: values(metrics, 'reservation_quote_failed', quote).count || 0,
        durationMs: percentiles(values(metrics, 'reservation_quote_elapsed', quote)),
      };
    }
    return result;
  });
}
