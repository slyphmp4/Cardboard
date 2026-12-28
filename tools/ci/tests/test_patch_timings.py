"""Verify the paired timing reports without starting a server."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import compare_patch as comparison


def measurements():
    values = {'warm_generation_16_ms': [70, 50, 40, 60, 35, 38], 'generation_16_ms': 290}
    for prefix, warmup, n, scale in (('', 300, 600, 1), ('late_', 2100, 1200, 2), ('loaded_', 300, 600, 3)):
        values[prefix + 'native_ns'] = [i * scale * 1000 for i in range(n, 0, -1)]
        values[prefix + 'warmup_ticks'] = warmup
        values[prefix + 'tps'] = 20
        values[prefix + 'cpu_cores'] = 0.01
        values[prefix + 'server_cpu_us_per_tick'] = 45
        values[prefix + 'allocated_bytes_per_tick'] = 1200
    return values


class PatchTimingTest(unittest.TestCase):
    def test_idle_late_and_loaded_stay_separate(self):
        values = measurements()
        comparison.summarize(values)
        self.assertEqual(values['generation_16_ms'], 290)
        self.assertEqual(values['median_warm_generation_16_ms'], 45)
        for prefix, expected in (('', 0.3), ('late_', 1.2), ('loaded_', 0.9)):
            self.assertEqual(values[prefix + 'mspt_p50'], expected)
            self.assertAlmostEqual(values[prefix + 'mspt_p95'], expected * 1.9)
            self.assertAlmostEqual(values[prefix + 'mspt_p99'], expected * 1.98)
            self.assertNotIn(prefix + 'native_ns', values)

    def test_missing_tick_bad_counter_or_partial_batch_fails(self):
        for prefix in ('', 'late_', 'loaded_'):
            for key, value in (('native_ns', [10] * 599), ('warmup_ticks', 0), ('allocated_bytes_per_tick', -1),
                               ('server_cpu_us_per_tick', 0), ('tps', float('nan'))):
                with self.subTest(prefix=prefix, key=key), self.assertRaises(AssertionError):
                    comparison.summarize({**measurements(), prefix + key: value})
        for batches in ([1] * 5, [1] * 5 + [0], [1] * 5 + [float('inf')]):
            with self.subTest(batches=batches), self.assertRaises(AssertionError):
                comparison.summarize({**measurements(), 'warm_generation_16_ms': batches})
