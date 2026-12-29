"""Both sides of the travel workload must complete every visit."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import release_stack as stack


class TravelTest(unittest.TestCase):
    def simulate(self, phase='initial', *, missing=0, client_passes=2, restored=2):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            console = root / 'console.log'
            visit = 0

            def connect(*args, **kwargs):
                nonlocal visit
                with console.open('a') as log:
                    for _ in range(2):
                        visit += 1
                        if phase == 'restart' and visit <= restored:
                            print('TRAVEL_RESTORED markers=6 z=16128', file=log)
                        elif phase == 'initial' and visit != missing:
                            print(f'TRAVEL_PASS visit={visit} seconds=600', file=log)
                        print('DirectGuest lost connection: disconnected', file=log)
                return 'TRAVEL_CLIENT_PASS seconds=600\n' * client_passes

            with patch.object(stack.client, 'wait_for_server_command_loop'), patch.object(stack.client, 'ping'), \
                    patch.object(stack.client, 'connect', connect), redirect_stdout(StringIO()):
                stack.walk_sessions(root, phase, console)
            return visit

    def test_requires_six_walks_and_two_reads_after_restart(self):
        self.assertEqual(self.simulate(), 6)
        self.assertEqual(self.simulate('restart', client_passes=0), 2)

    def test_fails_on_either_missing_observer_or_lost_state(self):
        with self.assertRaisesRegex(AssertionError, 'both ten-minute'):
            self.simulate(client_passes=1)
        with self.assertRaisesRegex(AssertionError, 'visit 5'):
            self.simulate(missing=5)
        with self.assertRaisesRegex(AssertionError, 'saved blocks'):
            self.simulate('restart', restored=1)
