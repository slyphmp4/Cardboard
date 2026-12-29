"""Regression tests for client readiness and the login boundaries."""
import asyncio
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import AsyncMock, Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import direct_client as client


class LoginBoundaryTests(unittest.IsolatedAsyncioTestCase):
    async def exchange(self, probe, body):
        source = asyncio.StreamReader()
        source.feed_data(client.status.encode_varint(len(body)) + body)
        source.feed_eof()
        writer = Mock(drain=AsyncMock(), wait_closed=AsyncMock())
        with patch.object(asyncio, 'open_connection', return_value=(source, writer)):
            try:
                await probe()
            finally:
                writer.close.assert_called_once()
                writer.wait_closed.assert_awaited_once()

    async def test_forwarding_must_be_the_actual_rejection_reason(self):
        for reason in ['This server requires valid proxy forwarding.', {'text': 'This server requires valid proxy forwarding.'}]:
            data = json.dumps(reason).encode()
            await self.exchange(client.verify_proxy_required, b'\0' + client.status.encode_varint(len(data)) + data)
        with self.assertRaisesRegex(AssertionError, 'Unexpected direct backend response'):
            await self.exchange(client.verify_proxy_required, b'\0\x05"old"')

    async def test_login_disconnect_cannot_count_as_online_authentication(self):
        with self.assertRaisesRegex(AssertionError, 'Expected login packet 1'):
            await self.exchange(client.expect_authentication, b'\0')

    async def test_authentication_must_be_required(self):
        prefix = b'\x01' + bytes(8) + b'\x06server\x03key'
        await self.exchange(client.expect_authentication, prefix + b'\x01')
        for suffix in [b'\0', b'', b'\x01\0']:
            with self.assertRaisesRegex(AssertionError, 'did not request'):
                await self.exchange(client.expect_authentication, prefix + suffix)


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


if __name__ == '__main__':
    unittest.main()
