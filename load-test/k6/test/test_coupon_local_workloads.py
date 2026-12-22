"""부하 계획의 검사와 회차 판정"""
import json
from pathlib import Path
import sys
import unittest

COUPON = Path(__file__).resolve().parents[1] / 'coupon'
sys.path.insert(0, str(COUPON))
from local_workloads import evaluate, load_plan, prepare_plan, shown


def spike(**overrides):
    case = {'stock': 40, 'steps': [{'name': 'spike', 'expect': ['success'], 'quotes': True, 'segments': [
        {'name': 'before', 'rate': 2, 'seconds': 5, 'vus': 10},
        {'name': 'peak', 'rate': 4, 'seconds': 5, 'vus': 10},
        {'name': 'after', 'rate': 2, 'seconds': 5, 'vus': 10}]}]}
    case.update(overrides)
    return {'quotesPerSecond': 2, 'warmup': spike_warmup(), 'cases': {'spike': case}}


def spike_warmup():
    return {'stock': 5, 'steps': [{'name': 'warmup', 'expect': ['success'], 'segments': [
        {'name': 'low', 'rate': 1, 'seconds': 5, 'vus': 5}]}]}


def segment(name, p95=20, unsent=0, quote_p95=10, **outcomes):
    counts = {'success': 0, 'sold_out': 0, 'duplicate': 0, 'not_issuable': 0, 'contended': 0, 'authentication': 0,
              'no_response': 0, 'unexpected': 0} | outcomes
    sent = sum(counts.values())
    return {'name': name, 'planned': sent + unsent, 'sent': sent, 'unsent': unsent, 'outcomes': counts,
            'durationMs': {'p50': 5, 'p95': p95, 'p99': p95 + 10, 'max': p95 + 20},
            'quotes': {'planned': 10, 'sent': 10, 'unsent': 0, 'failed': 0, 'durationMs': {'p95': quote_p95}},
            'database': {'couponConnectionsMax': 3, 'samples': 20}}


def observed(segments, **overrides):
    row = {
        'client': {'segments': segments, 'generator': {'pulses': 300, 'plannedPulses': 300, 'droppedPulses': 0, 'latenessP99Ms': 2}},
        'server': {'requests': sum(s['sent'] for s in segments), 'sqlStatements': 0, 'transactions': 0},
        'inventory': {'stock': 20, 'issued': sum(s['outcomes']['success'] for s in segments), 'overIssued': 0,
                      'duplicated': 0, 'issuedBeforeStep': 0},
        'host': {'minMemoryFreePercent': 40}, 'diagnosticErrors': []}
    row.update(overrides)
    return row


class PlanTest(unittest.TestCase):
    def test_segments_get_disjoint_members_and_start_times(self):
        step = prepare_plan(spike())['cases']['spike']['steps'][0]
        self.assertEqual([s['offset'] for s in step['segments']], [0, 10, 30])
        self.assertEqual([s['startSeconds'] for s in step['segments']], [0, 5, 10])
        self.assertEqual([s['planned'] for s in step['segments']], [10, 20, 10])
        self.assertEqual((step['planned'], step['durationSeconds']), (40, 15))

    def test_new_members_never_repeat_across_steps_of_a_campaign(self):
        plan = spike()
        steps = plan['cases']['spike']['steps']
        steps.append({'name': 'again', 'expect': ['sold_out'], 'segments': [
            {'name': 'steady', 'rate': 3, 'seconds': 5, 'vus': 5}]})
        case = prepare_plan(plan)['cases']['spike']
        self.assertEqual([s['firstMember'] for s in case['steps']], [0, 40])
        self.assertEqual(case['members'], 55)

    def test_issued_and_anonymous_steps_reserve_no_new_members(self):
        plan = spike()
        for name, members in (('duplicate', 'issued'), ('anonymous', 'none')):
            plan['cases']['spike']['steps'].append({'name': name, 'members': members, 'expect': ['duplicate'],
                'segments': [{'name': 'steady', 'rate': 3, 'seconds': 5, 'vus': 5}]})
        self.assertEqual(prepare_plan(plan)['cases']['spike']['members'], 40)

    def test_success_only_step_needs_stock_for_every_request(self):
        with self.assertRaisesRegex(ValueError, '재고'):
            prepare_plan(spike(stock=39))

    def test_vus_over_the_server_connection_limit_are_rejected(self):
        plan = spike()
        plan['cases']['spike']['steps'][0]['segments'][1]['vus'] = 8200
        with self.assertRaisesRegex(ValueError, '연결 한도'):
            prepare_plan(plan)

    def test_quote_vus_count_toward_the_connection_limit(self):
        plan = spike()
        plan['cases']['spike']['steps'][0]['segments'][1]['vus'] = 8000
        plan['cases']['spike']['steps'][0]['quotes'] = False
        prepare_plan(plan)
        plan['cases']['spike']['steps'][0]['quotes'] = True
        plan['quotesPerSecond'] = 6
        with self.assertRaisesRegex(ValueError, '연결 한도'):
            prepare_plan(plan)

    def test_unknown_outcome_name_is_rejected(self):
        plan = spike()
        plan['cases']['spike']['steps'][0]['expect'] = ['soldOut']
        with self.assertRaisesRegex(ValueError, 'expect'):
            prepare_plan(plan)

    def test_repository_plan_matches_the_design_target_load(self):
        plan = load_plan(COUPON / 'local-workloads.json')
        target = plan['cases']['spike-2000']
        self.assertEqual([(s['rate'], s['seconds']) for s in target['steps'][0]['segments']],
                         [(100, 10), (2000, 5), (100, 25)])
        self.assertGreaterEqual(target['stock'], target['steps'][0]['planned'])
        for rate in (3000, 5000):
            peak = plan['cases'][f'spike-{rate}']['steps'][0]['segments'][1]
            self.assertEqual((peak['rate'], peak['seconds']), (rate, 5))
        rejections = plan['cases']['rejections']
        self.assertEqual((rejections['stock'], rejections['steps'][0]['planned']), (100, 200))
        json.dumps(plan)


class EvaluationTest(unittest.TestCase):
    def step(self, expect=('success',)):
        return {'name': 'spike', 'expect': list(expect)}

    def goals(self, result):
        return {goal['name']: goal['passed'] for goal in result['goals']}

    def test_spike_within_every_goal(self):
        segments = [segment('before', success=10), segment('peak', p95=150, success=20, quote_p95=14),
                    segment('after', success=10)]
        result = evaluate(self.step(), observed(segments))
        self.assertEqual(result['invalidReasons'], [])
        self.assertTrue(all(self.goals(result).values()), result['goals'])

    def test_slow_spike_misses_goals_but_stays_valid(self):
        segments = [segment('before', success=10), segment('peak', p95=9000, unsent=5, success=20, quote_p95=16),
                    segment('after', success=10)]
        segments[1]['database']['couponConnectionsMax'] = 10
        result = evaluate(self.step(), observed(segments))
        self.assertEqual(result['invalidReasons'], [])
        goals = self.goals(result)
        self.assertFalse(goals['보내지 못한 요청'])
        self.assertFalse(goals['급증 구간 p95'])
        self.assertFalse(goals['발급이 쓰는 DB 커넥션'])
        self.assertFalse(goals['급증 중 견적 p95 배율'])
        self.assertTrue(goals['초과·중복 발급'])

    def test_late_generator_or_low_memory_invalidates_the_run(self):
        segments = [segment('peak', success=20)]
        late = observed(segments)
        late['client']['generator']['latenessP99Ms'] = 400
        missing = observed(segments)
        # 실행기가 한 번 더 뛰면 하나가 빠져도 횟수는 예정과 같음
        missing['client']['generator']['droppedPulses'] = 1
        low = observed(segments, host={'minMemoryFreePercent': 5})
        unknown = observed(segments, host={'minMemoryFreePercent': None})
        for row in (late, missing, low, unknown):
            self.assertEqual(len(evaluate(self.step(), row)['invalidReasons']), 1)

    def test_lost_observation_or_unrelated_response_invalidates_the_run(self):
        broken = observed([segment('peak', success=20)], diagnosticErrors=['OSError'])
        self.assertEqual(evaluate(self.step(), broken)['invalidReasons'], ['관측 실패: OSError'])
        mixed = observed([segment('peak', success=19, authentication=1)])
        self.assertIn('authentication', evaluate(self.step(), mixed)['invalidReasons'][0])

    def test_segment_without_connection_samples_invalidates_the_run(self):
        segments = [segment('before', success=10), segment('peak', success=10)]
        segments[1]['database'].update(samples=0, couponConnectionsMax=None)
        self.assertEqual(evaluate(self.step(), observed(segments))['invalidReasons'], ['커넥션 표본 없음: peak'])

    def test_answers_missing_from_the_sql_metric_invalidate_the_run(self):
        row = observed([segment('steady', sold_out=20)], server={'requests': 0, 'sqlStatements': 0, 'transactions': 40})
        row['inventory']['issued'] = 20
        self.assertEqual(evaluate(self.step(['sold_out']), row)['invalidReasons'], ['SQL 지표 누락: 답한 요청 20, 지표 0'])
        # 인증에서 막힌 요청은 발급 경로에 닿지 않아 지표에 없음
        anonymous = observed([segment('steady', authentication=20)], server={'requests': 0, 'sqlStatements': 0,
                                                                            'transactions': 0})
        self.assertEqual(evaluate(self.step(['authentication']), anonymous)['invalidReasons'], [])

    def test_timeout_and_contention_count_as_failed_responses(self):
        row = observed([segment('peak', success=18, no_response=1, contended=1)])
        result = evaluate(self.step(), row)
        self.assertEqual(result['invalidReasons'], [])
        self.assertFalse(self.goals(result)['실패한 발급 응답'])

    def test_failed_quotes_miss_their_goal(self):
        row = observed([segment('peak', success=20)])
        row['client']['segments'][0]['quotes']['failed'] = 3
        self.assertFalse(self.goals(evaluate(self.step(), row))['실패한 견적 응답'])

    def test_unsent_quotes_miss_their_goal(self):
        row = observed([segment('peak', success=20)])
        row['client']['segments'][0]['quotes'].update(sent=9, unsent=1)
        self.assertFalse(self.goals(evaluate(self.step(), row))['보내지 못한 견적'])

    def test_quote_ratio_is_judged_before_rounding(self):
        segments = [segment('before', success=10, quote_p95=101), segment('peak', success=10, quote_p95=152)]
        self.assertFalse(self.goals(evaluate(self.step(), observed(segments)))['급증 중 견적 p95 배율'])

    def test_zero_transactions_are_shown_apart_from_unknown_ones(self):
        self.assertEqual([shown(value) for value in (None, 0.0, 1.5025, 3)], ['-', 0.0, 1.502, 3])

    def test_sold_out_answer_with_stock_left_misses_a_goal(self):
        row = observed([segment('steady', success=19, sold_out=21)])
        self.assertFalse(self.goals(evaluate(self.step(['success', 'sold_out']), row))['매진인데 남은 재고'])
        row = observed([segment('steady', success=20, sold_out=20)])
        self.assertTrue(self.goals(evaluate(self.step(['success', 'sold_out']), row))['매진인데 남은 재고'])

    def test_fewer_stored_rows_than_success_responses_is_a_loss(self):
        row = observed([segment('peak', success=20)])
        row['inventory']['issued'] = 19
        self.assertFalse(self.goals(evaluate(self.step(), row))['답한 발급의 유실'])

    def test_rejection_step_reports_sql_and_transactions_per_request(self):
        row = observed([segment('steady', sold_out=20)])
        del row['client']['segments'][0]['quotes']
        row['server'].update(sqlStatements=120, transactions=41)
        result = evaluate(self.step(['sold_out']), row)
        self.assertEqual(result['perRequest'], {'sqlStatements': 6.0, 'transactions': 2.05})
        self.assertFalse(self.goals(result)['거절의 DB 사용'])
        row['server'].update(sqlStatements=0, transactions=1)
        self.assertTrue(self.goals(evaluate(self.step(['sold_out']), row))['거절의 DB 사용'])

    def test_a_single_statement_among_many_rejections_misses_the_goal(self):
        row = observed([segment('steady', sold_out=1000)])
        row['server'].update(sqlStatements=1)
        self.assertFalse(self.goals(evaluate(self.step(['sold_out']), row))['거절의 DB 사용'])

    def test_transactions_per_request_are_not_reported_when_quotes_are_mixed_in(self):
        row = observed([segment('peak', success=20)])
        row['server'].update(sqlStatements=120, transactions=60)
        self.assertEqual(evaluate(self.step(), row)['perRequest'], {'sqlStatements': 6.0, 'transactions': None})


if __name__ == '__main__':
    unittest.main()
