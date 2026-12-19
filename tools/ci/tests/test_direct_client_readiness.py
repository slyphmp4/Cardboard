"""Regression tests for the direct-client server-thread readiness barrier."""
from pathlib import Path
import asyncio
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import direct_client as client


class DirectClientReadinessTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = Path(directory.name)
        (self.directory / 'server.properties').write_text(
            '# test properties\nrcon.port=25590\nrcon.password=fixture=secret\n')
        self.rcon = self.enterContext(patch.object(client.harness, 'Rcon'))

    def test_waits_for_main_thread_command_reply(self):
        self.rcon.return_value.command.return_value = 'There are 0 players online'
        client.wait_for_server_command_loop(self.directory)
        self.rcon.assert_called_once_with(25590, 'fixture=secret')
        self.rcon.return_value.command.assert_called_once_with('minecraft:list')

    def test_empty_reply_fails_readiness(self):
        self.rcon.return_value.command.return_value = ''
        with self.assertRaisesRegex(AssertionError, 'Empty server command-loop'):
            client.wait_for_server_command_loop(self.directory)

    def test_transport_failure_is_not_swallowed(self):
        self.rcon.return_value.command.side_effect = ConnectionError('closed')
        with self.assertRaisesRegex(ConnectionError, 'closed'):
            client.wait_for_server_command_loop(self.directory)

    def test_direct_profile_keeps_strict_status_check_after_barrier(self):
        with patch.object(client, 'ROOT', self.directory), \
                patch.object(client, 'provision', return_value='server.jar'), \
                patch.object(client.harness, 'start', return_value=(object(), object())), \
                patch.object(client.harness, 'stop') as stop, \
                patch.object(client, 'wait_for_server_command_loop') as ready, \
                patch.object(client, 'ping') as ping, \
                patch.object(client, 'connect') as connect:
            order = []
            ready.side_effect = lambda _: order.append('ready')
            async def fail_ping():
                order.append('ping')
                raise AssertionError('bad pong')
            ping.side_effect = fail_ping
            with self.assertRaisesRegex(AssertionError, 'bad pong'):
                client.run('vanilla')
            self.assertEqual(order, ['ready', 'ping'])
            connect.assert_not_called()
            stop.assert_called_once()

    def test_empty_status_after_readiness_is_not_retried_for_any_profile(self):
        for profile in client.PROFILES:
            with self.subTest(profile=profile), \
                    patch.object(client, 'ROOT', self.directory), \
                    patch.object(client, 'provision', return_value='server.jar'), \
                    patch.object(client.harness, 'start', return_value=(object(), object())), \
                    patch.object(client.harness, 'stop') as stop, \
                    patch.object(client, 'wait_for_server_command_loop') as ready, \
                    patch.object(client, 'ping', side_effect=asyncio.IncompleteReadError(b'', 1)) as ping, \
                    patch.object(client, 'connect') as connect:
                with self.assertRaises(asyncio.IncompleteReadError):
                    client.run(profile)
                ready.assert_called_once_with(self.directory / 'build/direct-client' / profile)
                ping.assert_awaited_once_with()
                connect.assert_not_called()
                stop.assert_called_once()


if __name__ == '__main__':
    unittest.main()
