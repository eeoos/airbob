"""이벤트 상세 부하의 단계, 회차 순서, SELECT 집계, 무효 판정"""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'coupon'))
from local_workloads import MAX_CONNECTIONS, quote_vus
from run_promotion_detail import (QUOTES_PER_SECOND, SMOKE, STEPS, WARMUP, count_selects, detail_step, invalid_reasons,
                                  parse_selects, run_order)


def observed(**overrides):
    return {'client': {'segments': [{'name': 'steady', 'database': {'samples': 40}}],
                       'generator': {'pulses': 200, 'plannedPulses': 200, 'droppedPulses': 0, 'latenessP99Ms': 2, 'clockStepBacks': 0}},
            'host': {'minMemoryFreePercent': 40}, 'diagnosticErrors': []} | overrides


class StepTest(unittest.TestCase):
    def test_step_describes_one_segment_from_the_start(self):
        step = detail_step('load-2000', 2000, 20)
        self.assertEqual((step['durationSeconds'], step['quotes']), (20, True))
        self.assertEqual(step['segments'], [{'name': 'steady', 'rate': 2000, 'seconds': 20, 'vus': 1500,
                                             'startSeconds': 0, 'offset': 0, 'planned': 40000}])

    def test_waiting_requests_are_bounded_between_a_hundred_and_fifteen_hundred(self):
        self.assertEqual([detail_step('x', rate, 1)['segments'][0]['vus'] for rate in (10, 1000, 6000)], [100, 1000, 1500])

    def test_connections_of_every_step_fit_the_server_limit(self):
        for step in [*SMOKE, *WARMUP, *STEPS]:
            self.assertLessEqual(step['segments'][0]['vus'] + quote_vus(QUOTES_PER_SECOND), MAX_CONNECTIONS)

    def test_statement_counting_steps_differ_only_in_rate_and_send_no_quotes(self):
        counting = [step for step in STEPS if not step['quotes']]
        self.assertEqual([step['segments'][0]['rate'] for step in counting], [300, 600])
        self.assertEqual(len({step['durationSeconds'] for step in counting}), 1)


    def test_every_jar_warms_up_with_the_same_requests_it_can_keep_up_with(self):
        # 캐시 없는 jar가 밀리지 않고 답한 가장 큰 부하
        self.assertLessEqual(max(step['segments'][0]['rate'] for step in WARMUP), 1000)


class OrderTest(unittest.TestCase):
    def test_jars_alternate_and_swap_places_every_round(self):
        self.assertEqual(run_order(['a', 'b'], 3), [(1, 'a'), (1, 'b'), (2, 'b'), (2, 'a'), (3, 'a'), (3, 'b')])


class SelectTest(unittest.TestCase):
    def test_only_statements_run_during_the_step_are_counted(self):
        before = parse_selects('10\tSELECT `a`\n5\tSELECT `b`')
        after = parse_selects('50\tSELECT `a`\n5\tSELECT `b`\n2\tSELECT `c`')
        self.assertEqual(count_selects(before, after, 10), {
            'total': 42, 'perSecond': 4.2, 'byStatement': {'SELECT `a`': 40, 'SELECT `c`': 2}})

    def test_no_statement_before_the_step(self):
        self.assertEqual(parse_selects(''), {})


class ValidityTest(unittest.TestCase):
    def test_observed_step_is_valid(self):
        self.assertEqual(invalid_reasons(observed()), [])

    def test_late_generator_low_memory_or_lost_observation_invalidates_the_step(self):
        late = observed()['client']['generator'] | {'latenessP99Ms': 101}
        for change in ({'client': observed()['client'] | {'generator': late}}, {'host': {'minMemoryFreePercent': 5}},
                       {'diagnosticErrors': ['OSError']}):
            self.assertEqual(len(invalid_reasons(observed(**change))), 1, change)

    def test_step_without_connection_samples_is_invalid(self):
        row = observed()
        row['client']['segments'][0]['database']['samples'] = 0
        self.assertEqual(invalid_reasons(row), ['커넥션 표본 없음'])


if __name__ == '__main__':
    unittest.main()
