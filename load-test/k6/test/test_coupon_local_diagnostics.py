"""관측 표본의 해석과 구간별 집계"""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'coupon'))
from local_diagnostics import parse_dropped_connections, parse_host, summarize_connections, summarize_host

TOP = """CPU usage: 50.0% user, 20.0% sys, 30.0% idle
CPU usage: 10.5% user, 9.5% sys, 80.0% idle
"""


class DiagnosticsTest(unittest.TestCase):
    def test_only_samples_inside_the_segment_count(self):
        samples = [{'atMs': at, 'openConnections': opened, 'couponConnections': coupon}
                   for at, opened, coupon in ((999, 9, 9), (1000, 3, 2), (5999, 4, 1), (6000, 9, 9))]
        self.assertEqual(summarize_connections(samples, 1000, 5), {
            'samples': 2, 'couponConnectionsMax': 2, 'couponConnectionsMean': 1.5, 'openConnectionsMax': 4})

    def test_segment_without_samples_has_no_value_instead_of_zero(self):
        self.assertIsNone(summarize_connections([], 1000, 5)['couponConnectionsMax'])

    def test_host_cpu_uses_the_second_top_sample(self):
        sample = parse_host(TOP, 'System-wide memory free percentage: 41%')
        self.assertEqual(sample, {'cpuPercent': 20.0, 'memoryFreePercent': 41})

    def test_unreadable_host_values_stay_empty_and_are_skipped(self):
        unreadable = parse_host('', '')
        self.assertEqual(set(unreadable.values()), {None})
        summary = summarize_host([unreadable, parse_host(TOP, 'System-wide memory free percentage: 41%')])
        self.assertEqual((summary['minMemoryFreePercent'], summary['maxCpuPercent']), (41, 20.0))

    def test_dropped_connections_are_read_by_column_name(self):
        netstat = 'TcpExt: SyncookiesSent ListenOverflows ListenDrops\nTcpExt: 0 151 160\nIpExt: InOctets\nIpExt: 7\n'
        self.assertEqual(parse_dropped_connections(netstat), 151)


if __name__ == '__main__':
    unittest.main()
