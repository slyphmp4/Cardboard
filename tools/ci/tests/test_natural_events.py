"""Verify the comparison accepts historical gaps only for the previous release."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from observe_patch import check_events


class NaturalEventsTest(unittest.TestCase):
    rows = [
        'NATURAL_BUKKIT id=a', 'NATURAL_CANCELLED id=a', 'NATURAL_ABSENT id=a',
        'NATURAL_BUKKIT id=b', 'SPAWN_ENTITY_LOAD id=b', 'SPAWN_OBSERVED round=1 old=true id=b',
        'NATURAL_BUKKIT id=c', 'NATURAL_CANCELLED id=c', 'NATURAL_ABSENT id=c',
        'NATURAL_BUKKIT id=d', 'SPAWN_ENTITY_LOAD id=d', 'SPAWN_OBSERVED round=2 old=false id=d',
    ]

    def check(self, lines, profile='cardboard'):
        with redirect_stdout(StringIO()):
            return check_events(lines, profile)

    def test_control_and_target(self):
        baseline = [s for s in self.rows if not s.startswith('NATURAL_')]
        self.assertEqual(self.check(baseline, 'previous'), 0)
        self.assertEqual(self.check(self.rows), 2)
        with self.assertRaises(AssertionError):
            self.check(baseline)

    def test_missing_duplicate_or_late_event(self):
        for rows in (self.rows[:3] + self.rows[4:], self.rows + [self.rows[3]],
                     self.rows[:3] + [self.rows[4], self.rows[3]] + self.rows[5:]):
            with self.assertRaises(AssertionError):
                self.check(rows)

    def test_cancelled_mob_never_loaded_even_outside_sample(self):
        with self.assertRaises(AssertionError):
            self.check(self.rows + ['SPAWN_ENTITY_LOAD id=a'], 'limited-c2me')
        with self.assertRaises(AssertionError):
            self.check(self.rows[:6] + self.rows[9:])
        with self.assertRaises(AssertionError):
            self.check(self.rows[:2] + self.rows[3:])
