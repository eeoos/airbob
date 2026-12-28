"""부하 계획의 검사와 회차 판정"""
import json
from pathlib import Path
import sys
import unittest

COUPON = Path(__file__).resolve().parents[1] / 'coupon'
sys.path.insert(0, str(COUPON))
from local_workloads import evaluate, load_plan, prepare_plan, shown, summarize_delays
from run_local_e2e import Measurement, answers, epoch_ms, summarize_fault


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


def segment(name, p95=20, unsent=0, quote_p95=10, save_p95=50, save_max=80, **outcomes):
    counts = {'success': 0, 'sold_out': 0, 'duplicate': 0, 'not_issuable': 0, 'unavailable': 0, 'unknown': 0,
              'authentication': 0, 'no_response': 0, 'unexpected': 0} | outcomes
    sent = sum(counts.values())
    return {'name': name, 'planned': sent + unsent, 'sent': sent, 'unsent': unsent, 'outcomes': counts,
            'durationMs': {'p50': 5, 'p95': p95, 'p99': p95 + 10, 'max': p95 + 20},
            'quotes': {'planned': 10, 'sent': 10, 'unsent': 0, 'failed': 0, 'durationMs': {'p95': quote_p95}},
            'saveDelayMs': {'count': counts['success'], 'p95': save_p95, 'max': save_max},
            'database': {'couponConnectionsMax': 3, 'samples': 20}}


def observed(segments, **overrides):
    issued = sum(s['outcomes']['success'] for s in segments)
    unavailable = sum(s['outcomes']['unavailable'] for s in segments)
    row = {
        'client': {'segments': segments, 'generator': {'pulses': 300, 'plannedPulses': 300, 'droppedPulses': 0, 'latenessP99Ms': 2,
                                                      'clockStepBacks': 0}},
        'server': {'couponStatements': 0, 'transactions': 0, 'couponConnectionsMax': 3}, 'acknowledged': issued,
        'wrongNotIssued': 0, 'unavailable': unavailable, 'savedAfterUnavailable': 0,
        'inventory': {'stock': 20, 'issued': issued, 'overIssued': 0, 'duplicated': 0, 'issuedBeforeStep': 0,
                      'lost': 0, 'pending': 0, 'quarantined': 0},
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

    def test_check_vus_count_toward_the_connection_limit(self):
        plan = spike()
        plan['cases']['spike']['steps'][0]['quotes'] = False
        plan['cases']['spike']['steps'][0]['segments'][1].update(vus=8000, checkVus=200)
        with self.assertRaisesRegex(ValueError, '연결 한도'):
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
        everysec = plan['cases']['spike-2000-everysec']
        self.assertEqual((everysec['appendfsync'], everysec['steps']), ('everysec', target['steps']))
        self.assertNotIn('appendfsync', target)
        # 기준선과 비교하는 부하에는 확인 요청이 없고, 확인을 함께 보내는 부하도 발급 요청의 수와 속도는 같음
        self.assertFalse(any('checkVus' in s for case in (target, plan['warmup']) for s in case['steps'][0]['segments']))
        checks = plan['cases']['spike-2000-checks']['steps'][0]['segments']
        self.assertEqual([(s['rate'], s['seconds']) for s in checks], [(100, 10), (2000, 5), (100, 25)])
        self.assertTrue(all(s['checkVus'] for s in checks))
        rejections = plan['cases']['rejections']
        self.assertEqual((rejections['stock'], rejections['steps'][0]['planned']), (100, 200))
        json.dumps(plan)

    def test_fault_cases_share_one_load_and_sell_out_after_recovery(self):
        cases = load_plan(COUPON / 'local-workloads.json')['cases']
        faults = {name: case for name, case in cases.items() if name.startswith('fault-')}
        self.assertEqual({name: case['steps'][0]['fault']['target'] for name, case in faults.items()}, {
            'fault-app': 'app', 'fault-redis': 'redis-coupon', 'fault-kafka': 'kafka', 'fault-mysql': 'mysql'})
        for case in faults.values():
            spike_step, sell_out, retry = case['steps']
            before, peak, _ = spike_step['segments']
            # 급증 도중에 장애가 나고, 그 뒤의 새 회원이 남은 재고를 모두 가져가며, 받은 회원은 모두 한 번씩 다시 요청
            self.assertTrue(before['planned'] < spike_step['fault']['afterIssued'] < before['planned'] + peak['planned'])
            self.assertGreaterEqual(spike_step['fault']['afterIssued'] + sell_out['planned'], case['stock'])
            self.assertGreater(spike_step['planned'] + sell_out['planned'], case['stock'])
            self.assertEqual((retry['members'], retry['planned']), ('issued', case['stock']))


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
        row = observed(segments)
        row['server']['couponConnectionsMax'] = 10
        result = evaluate(self.step(), row)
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
        stepped = observed(segments)
        stepped['client']['generator']['clockStepBacks'] = 1
        low = observed(segments, host={'minMemoryFreePercent': 5})
        unknown = observed(segments, host={'minMemoryFreePercent': None})
        for row in (late, missing, stepped, low, unknown):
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

    def test_success_without_a_member_record_invalidates_the_run(self):
        # 받은 회원을 모르면 유실을 셀 수 없음
        row = observed([segment('peak', success=20)], acknowledged=19)
        self.assertEqual(evaluate(self.step(), row)['invalidReasons'], ['받은 회원 기록 누락: 성공 응답 20, 기록 19'])

    def test_unavailable_without_a_member_record_invalidates_the_run(self):
        row = observed([segment('peak', success=18, unavailable=2)], unavailable=1)
        self.assertEqual(evaluate(self.step(), row)['invalidReasons'], ['CP012를 받은 회원 기록 누락: 응답 2, 기록 1'])
        # 이미 받은 회원은 CP012를 받아도 쿠폰이 있으므로 대조하지 않음
        row = observed([segment('steady', duplicate=18, unavailable=2)], unavailable=None, savedAfterUnavailable=None)
        result = evaluate(self.step(['duplicate']) | {'members': 'issued'}, row)
        self.assertEqual(result['invalidReasons'], [])
        self.assertNotIn('CP012를 받은 회원에게 저장', self.goals(result))

    def test_saving_for_a_member_told_unavailable_misses_a_goal(self):
        row = observed([segment('peak', success=19, unavailable=1)], savedAfterUnavailable=1)
        self.assertFalse(self.goals(evaluate(self.step(), row))['CP012를 받은 회원에게 저장'])

    def test_unavailable_unknown_and_timeout_count_as_failed_responses(self):
        for outcome in ('unavailable', 'unknown', 'no_response'):
            result = evaluate(self.step(), observed([segment('peak', success=19, **{outcome: 1})]))
            self.assertEqual(result['invalidReasons'], [])
            self.assertFalse(self.goals(result)['실패한 발급 응답'], outcome)

    def test_slow_saves_miss_their_goals(self):
        for name, delays, goal in (
                ('peak', {'save_p95': 3001, 'save_max': 9000}, '급증 저장 지연 p95'),
                ('peak', {'save_p95': 2000, 'save_max': 10001}, '급증 저장 지연 최대'),
                ('before', {'save_p95': 1001}, '평소 저장 지연 p95')):
            segments = [segment('before', success=10), segment('peak', success=10)]
            segments[name == 'peak'] = segment(name, success=10, **delays)
            missed = [g for g, passed in self.goals(evaluate(self.step(), observed(segments))).items() if not passed]
            self.assertEqual(missed, [goal])

    def test_failed_or_unsent_checks_miss_their_goals(self):
        for change, goal in (({'unsent': 1}, '보내지 못한 확인'), ({'statuses': {'failed': 1}}, '실패한 확인 응답')):
            row = observed([segment('peak', success=20)])
            row['client']['segments'][0]['checks'] = {'unsent': 0, 'statuses': {'failed': 0}} | change
            self.assertFalse(self.goals(evaluate(self.step(), row))[goal])

    def test_denying_a_member_who_already_got_success_misses_a_goal(self):
        row = observed([segment('peak', success=20)], wrongNotIssued=1)
        self.assertFalse(self.goals(evaluate(self.step(), row))['받은 회원에게 발급 안 됨으로 답함'])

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

    def test_lost_unsaved_or_quarantined_issues_miss_their_goals(self):
        for field, goal in (('lost', '답한 발급의 유실'), ('pending', '저장되지 않고 남은 발급'),
                            ('quarantined', '저장되지 않고 남은 발급'), ('overIssued', '초과·중복 발급'),
                            ('duplicated', '초과·중복 발급')):
            row = observed([segment('peak', success=20)])
            row['inventory'][field] = 1
            self.assertFalse(self.goals(evaluate(self.step(), row))[goal], field)

    def test_holder_asking_again_must_only_get_duplicate(self):
        step = self.step(['duplicate']) | {'members': 'issued'}
        for outcome in ('success', 'sold_out'):
            result = evaluate(step, observed([segment('steady', duplicate=19, **{outcome: 1})]))
            self.assertEqual(result['invalidReasons'], [])
            self.assertFalse(self.goals(result)['받은 회원이 받은 중복 아닌 판정'])
        self.assertTrue(self.goals(evaluate(step, observed([segment('steady', duplicate=20)])))['받은 회원이 받은 중복 아닌 판정'])

    def test_rejection_step_reports_statements_and_transactions_per_request(self):
        row = observed([segment('steady', sold_out=20)])
        del row['client']['segments'][0]['quotes']
        row['server'].update(couponStatements=120, transactions=41)
        result = evaluate(self.step(['sold_out']), row)
        self.assertEqual(result['perRequest'], {'couponStatements': 6.0, 'transactions': 2.05})
        self.assertFalse(self.goals(result)['거절의 DB 사용'])
        row['server'].update(couponStatements=0, transactions=1)
        self.assertTrue(self.goals(evaluate(self.step(['sold_out']), row))['거절의 DB 사용'])

    def test_a_single_statement_among_many_rejections_misses_the_goal(self):
        row = observed([segment('steady', sold_out=1000)])
        row['server'].update(couponStatements=1)
        self.assertFalse(self.goals(evaluate(self.step(['sold_out']), row))['거절의 DB 사용'])

    def test_transactions_per_request_are_not_reported_when_quotes_are_mixed_in(self):
        row = observed([segment('peak', success=20)])
        row['server'].update(couponStatements=120, transactions=60)
        self.assertEqual(evaluate(self.step(), row)['perRequest'], {'couponStatements': 6.0, 'transactions': None})


class FaultTest(unittest.TestCase):
    def evaluate(self, recovery_seconds=5, waiting=3, stop_requested=12_000, peak_started=10_000):
        segments = [segment('peak', p95=9000, unsent=50, success=10, unknown=5, no_response=5)]
        segments[0]['startedAtEpochMs'] = peak_started
        segments[0]['database'].update(samples=0, couponConnectionsMax=None)
        step = {'expect': ['success'], 'segments': [{'name': 'peak', 'seconds': 5}]}
        return evaluate(step, observed(segments, server={}, fault={
            'acknowledgedUnsaved': waiting, 'savedAfterRecoverySeconds': recovery_seconds,
            'stopRequestedAtEpochMs': stop_requested}))

    def test_slow_or_failed_responses_during_a_fault_are_not_judged(self):
        result = self.evaluate()
        self.assertEqual(result['invalidReasons'], [])
        self.assertEqual([goal['name'] for goal in result['goals'] if not goal['passed']], [])

    def test_saving_later_than_a_minute_after_recovery_misses_the_goal(self):
        for seconds in (60.049, None):
            missed = [goal['name'] for goal in self.evaluate(seconds)['goals'] if not goal['passed']]
            self.assertEqual(missed, ['복구 뒤 저장 완료(초)'])

    def test_fault_without_a_waiting_issue_proves_nothing(self):
        self.assertEqual(self.evaluate(waiting=0)['invalidReasons'], ['장애 순간에 저장을 기다리던 발급이 없음'])

    def test_fault_outside_the_spike_invalidates_the_run(self):
        for at in (10_000, 14_999):
            self.assertEqual(self.evaluate(stop_requested=at)['invalidReasons'], [])
        for at, started in ((9_999, 10_000), (15_000, 10_000), (12_000, None)):
            self.assertEqual(self.evaluate(stop_requested=at, peak_started=started)['invalidReasons'],
                             ['급증 구간 밖에서 낸 장애'])

    def test_fault_summary_counts_answered_but_unsaved_issues_and_the_last_overdue_save(self):
        fault = {'stoppedAtEpochMs': 1000, 'startedAtEpochMs': 2000, 'recoveredAtEpochMs': 5000}
        # 회원 → (확정, 저장), 4번은 답을 받았지만 저장되지 않음, 5번은 복구 뒤 확정
        saves = {1: (900, 950), 2: (980, 9000), 3: (4000, 12500), 5: (6000, 90000)}
        summary = summarize_fault(fault, saves, {1: 920, 2: 990, 4: 995, 5: 6100}, 7000)
        self.assertEqual(summary, {'acknowledgedUnsaved': 2, 'savedAfterRecoverySeconds': 7.5,
                                   'savedAfterStartSeconds': 10.5, 'longestSecondsWithoutSuccess': 5.105})

    def test_time_without_success_runs_to_the_end_when_it_never_resumes(self):
        fault = {'stoppedAtEpochMs': 1000, 'startedAtEpochMs': 2000, 'recoveredAtEpochMs': 5000}
        summary = summarize_fault(fault, {}, {1: 980, 2: 990}, 60_990)
        self.assertEqual(summary['longestSecondsWithoutSuccess'], 60)

    def test_recovery_time_keeps_its_exact_value(self):
        fault = {'stoppedAtEpochMs': 1000, 'startedAtEpochMs': 2000, 'recoveredAtEpochMs': 5000}
        summary = summarize_fault(fault, {1: (900, 65_049)}, {1: 920}, 70_000)
        self.assertEqual(summary['savedAfterRecoverySeconds'], 60.049)

    def test_member_answers_are_read_from_the_k6_log(self):
        log = ('time="2026-12-24T05:00:00Z" level=info msg="issued 0 1000" source=console\n'
               'time="2026-12-24T05:00:00Z" level=info msg="not-issued 1 2000" source=console\n'
               'time="2026-12-24T05:00:00Z" level=info msg="issued 2 3000" source=console\n')
        self.assertEqual(answers(log, 'issued', [70, 71, 72]), {70: 1000, 72: 3000})
        self.assertEqual(answers(log, 'not-issued', [70, 71, 72]), {71: 2000})

    def test_docker_time_and_delay_percentiles(self):
        self.assertEqual(epoch_ms('1970-01-01T00:00:01.234567891Z'), 1235)
        self.assertEqual(summarize_delays(list(range(1, 101))), {'count': 100, 'p50': 50, 'p95': 95, 'p99': 99, 'max': 100})
        self.assertEqual(summarize_delays([]), {'count': 0, 'p50': None, 'p95': None, 'p99': None, 'max': None})


class RejectingStack:
    """재고 준비를 그 오류 코드로 거절하는 앱"""

    def __init__(self, code):
        self.code = code

    def http(self, method, path, body=None, session=None):
        raise ValueError(f'{method} {path} → 409 {{"result":"ERROR","data":null,"error":{{"code":"{self.code}"}}}}')


class StockPreparationTest(unittest.TestCase):
    def prepare(self, code):
        measurement = Measurement(RejectingStack(code), None, None)
        measurement.sessions = {1: 'admin'}
        measurement.prepare_stock(7)

    def test_stock_prepared_first_by_the_app_is_accepted(self):
        self.prepare('CP009')

    def test_other_preparation_rejections_stop_the_run(self):
        with self.assertRaisesRegex(ValueError, 'CP010'):
            self.prepare('CP010')


if __name__ == '__main__':
    unittest.main()
