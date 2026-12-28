// 실행: k6 run load-test/k6/test/coupon-benchmark-fixture-test.js
import { check } from 'k6';
import {
  classifyCouponIssueResponse, classifyIssueCheck, clockSteppedBack, summarizeDetailSegments, summarizeSegments, waitedMs,
} from '../coupon/coupon-benchmark-fixture.js';

export const options = { vus: 1, iterations: 1, thresholds: { checks: ['rate==1'] } };

const error = (code) => JSON.stringify({ result: 'ERROR', data: null, error: { code } });

export default function () {
  check(classifyCouponIssueResponse, {
    '성공은 201과 result SUCCESS를 함께 확인': (classify) => (
      classify(201, '{"result":"SUCCESS","data":null,"error":null}') === 'success'
      && classify(201, '{"success":true}') === 'unexpected'
      && classify(200, '{"result":"SUCCESS"}') === 'unexpected'),
    '거절은 상태와 코드를 함께 확인': (classify) => (
      classify(409, error('CP002')) === 'sold_out'
      && classify(409, error('CP003')) === 'duplicate'
      && classify(409, error('CP005')) === 'not_issuable'
      && classify(503, error('CP012')) === 'unavailable'
      && classify(503, error('CP015')) === 'unknown'
      && classify(500, error('CP002')) === 'unexpected'),
    '응답 없음, 인증 실패, 읽을 수 없는 본문을 구분': (classify) => (
      classify(0, null) === 'no_response'
      && classify(401, error('M004')) === 'authentication'
      && classify(502, '<html>') === 'unexpected'),
    '표에 없는 4xx는 부하가 아니라 시험 조건의 오류': (classify) => (
      classify(404, error('CP001')) === 'not_issuable'
      && classify(400, '<html>') === 'not_issuable'
      && classify(503, error('CP014')) === 'unexpected'),
  });
  check(classifyIssueCheck, {
    '확인은 200의 상태만 답으로 인정': (classify) => (
      classify(200, '{"result":"SUCCESS","data":{"status":"SAVED"}}') === 'SAVED'
      && classify(200, '{"result":"SUCCESS","data":{"status":"SAVING"}}') === 'SAVING'
      && classify(200, '{"result":"SUCCESS","data":{"status":"NOT_ISSUED"}}') === 'NOT_ISSUED'
      && classify(200, '{"result":"SUCCESS","data":null}') === 'failed'
      && classify(200, '<html>') === 'failed'
      && classify(503, error('CP015')) === 'failed'
      && classify(0, null) === 'failed'),
  });

  const metrics = {
    'http_reqs{scenario:issue-peak}': { values: { count: 90 } },
    'scenario_started_at{scenario:issue-peak}': { values: { min: 1000 } },
    'coupon_issue_success{scenario:issue-peak}': { values: { count: 88 } },
    'coupon_issue_no_response{scenario:issue-peak}': { values: { count: 2 } },
    'coupon_issue_elapsed{scenario:issue-peak}': { values: { 'p(50)': 1, 'p(95)': 2, 'p(99)': 3, max: 4 } },
    'http_reqs{scenario:quote-peak}': { values: { count: 9 } },
    'reservation_quote_failed{scenario:quote-peak}': { values: { count: 1 } },
    'reservation_quote_elapsed{scenario:quote-peak}': { values: { 'p(95)': 10.05 } },
    'http_reqs{scenario:check-peak}': { values: { count: 97 } },
    'coupon_check_SAVED{scenario:check-peak}': { values: { count: 90 } },
    'coupon_check_SAVING{scenario:check-peak}': { values: { count: 7 } },
    'coupon_check_elapsed{scenario:check-peak}': { values: { 'p(95)': 6 } },
    'http_reqs{scenario:detail-peak}': { values: { count: 80 } },
    'scenario_started_at{scenario:detail-peak}': { values: { min: 2000 } },
    'promotion_detail_failed{scenario:detail-peak}': { values: { count: 3 } },
    'promotion_detail_in_time{scenario:detail-peak}': { values: { count: 60 } },
    'promotion_detail_elapsed{scenario:detail-peak}': { values: { 'p(50)': 0.4 } },
  };
  const segments = [{ name: 'peak', seconds: 5, planned: 100 }];
  const [withQuotes] = summarizeSegments(metrics, segments, 2);
  const [withChecks] = summarizeSegments(metrics, [{ ...segments[0], checkVus: 10 }], 0);
  const [withoutQuotes] = summarizeSegments(metrics, segments, 0);
  check(withQuotes, {
    '못 보낸 요청은 예정에서 보낸 수를 뺀 값': (s) => s.sent === 90 && s.unsent === 10,
    '구간 시작 시각과 결과별 건수': (s) => (
      s.startedAtEpochMs === 1000 && s.outcomes.success === 88 && s.outcomes.no_response === 2
      && s.outcomes.sold_out === 0),
    '발급 응답 시간': (s) => s.durationMs.p95 === 2 && s.durationMs.max === 4,
    '견적의 못 보낸 수, 실패, 반올림하지 않은 응답 시간': (s) => (
      s.quotes.planned === 10 && s.quotes.unsent === 1 && s.quotes.failed === 1 && s.quotes.durationMs.p95 === 10.05),
    '견적과 확인을 보내지 않으면 그 결과 없음': () => (
      withoutQuotes.quotes === undefined && withoutQuotes.checks === undefined),
    '확인의 못 보낸 수, 상태별 건수, 응답 시간': () => (
      withChecks.checks.unsent === 3 && withChecks.checks.statuses.SAVED === 90
      && withChecks.checks.statuses.SAVING === 7 && withChecks.checks.statuses.failed === 0
      && withChecks.checks.durationMs.p95 === 6),
  });
  check(waitedMs, {
    '연결을 맺은 시간은 blocked에 들어 있어 한 번만 셈': (waited) => (
      waited({ blocked: 5, connecting: 4, duration: 3 }) === 8 && waited({ blocked: 0, connecting: 0, duration: 3 }) === 3),
  });
  check(clockSteppedBack, {
    '벽시계나 기록한 시간 중 하나라도 음수면 시각이 뒤로 물린 요청': (steppedBack) => (
      steppedBack(-3, 0.2) && steppedBack(0, -0.2) && steppedBack(-3, -2.6) && !steppedBack(0, 0.2) && !steppedBack(0, 0)),
  });
  const [detail] = summarizeDetailSegments(metrics, segments, 2);
  const [detailOnly] = summarizeDetailSegments(metrics, segments, 0);
  check(detail, {
    '상세 조회의 못 보낸 수, 실패, 구간 안에 답한 수, 응답 시간': (s) => (
      s.startedAtEpochMs === 2000 && s.sent === 80 && s.unsent === 20 && s.failed === 3 && s.answeredInTime === 60
      && s.durationMs.p50 === 0.4),
    '견적은 함께 보낸 때만 있음': (s) => s.quotes.unsent === 1 && detailOnly.quotes === undefined,
  });
}
