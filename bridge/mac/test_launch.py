"""No live system calls. Simulate USB, subprocesses, signals, HTTP and TCP."""
import json
import sys
import unittest
from contextlib import ExitStack
from types import SimpleNamespace
from unittest.mock import MagicMock, call, patch

import launch

host = launch.aoa_host
CFG = dict(usb_python='mock-python', serial='test-phone', location='0x12340000')
TARGET = host.Identity(0x12340000, 0x18d1, 0x2d01, 8)

class LaunchTest(unittest.TestCase):
    def setUp(self):
        mocks = ExitStack()
        self.addCleanup(mocks.close)
        def mock(obj, name, **kw):
            return mocks.enter_context(patch.object(obj, name, **kw))
        self.process = mock(launch.subprocess, 'Popen')
        self.browser = mock(launch, 'open_preview')
        self.sleep = mock(launch.time, 'sleep')
        self.ready = mock(launch, 'ready', side_effect=[False, True])
        self.socket = mock(launch.socket, 'socket')
        self.registry = mock(host, 'registry')
        mock(launch.signal, 'signal')
        mock(host, 'log')
        mock(sys.modules['builtins'], 'print')
        self.args = SimpleNamespace(config=MagicMock(), no_open=True)
        self.args.config.read_text.return_value = json.dumps(CFG)

    def test_repeated_unplug_preserves_viewer_and_pinned_config(self):
        one, viewer, two, three = [MagicMock() for _ in range(4)]
        one.poll.side_effect = [None, None, 75]
        viewer.poll.return_value = three.poll.return_value = None
        two.poll.return_value = 75
        self.process.side_effect = [one, viewer, two, three]
        self.registry.side_effect = [None, None, TARGET, None, TARGET]
        def sleep(delay):
            if delay == .5:
                raise KeyboardInterrupt
        self.sleep.side_effect = sleep
        launch.start(self.args)
        self.args.config.read_text.assert_called_once()
        self.assertEqual(self.registry.call_args_list, [call('test-phone', 0x12340000)]*5)
        calls = self.process.call_args_list
        self.assertEqual(len(calls), 4)
        self.assertEqual(calls[0], calls[2])
        self.assertEqual(calls[0], calls[3])
        self.assertEqual(calls[0].args[0][-4:], ['--serial','test-phone','--location','0x12340000'])
        self.browser.assert_called_once_with(self.args)
        viewer.send_signal.assert_called_once_with(launch.signal.SIGINT)
        three.send_signal.assert_called_once_with(launch.signal.SIGINT)

    def test_wrong_serial_aborts(self):
        first, viewer = MagicMock(), MagicMock()
        first.poll.return_value, viewer.poll.return_value = 75, None
        self.process.side_effect = [first,viewer]
        self.registry.side_effect = host.Stop('serial mismatch')
        with self.assertRaisesRegex(SystemExit, '身份核对失败'):
            launch.start(self.args)
        self.assertEqual(self.process.call_count,2)
        viewer.send_signal.assert_called_once()

    def test_fatal_exit_not_restarted(self):
        first, viewer = MagicMock(), MagicMock()
        first.poll.side_effect, viewer.poll.return_value = [None,None,1,1], None
        self.process.side_effect = [first,viewer]
        with self.assertRaisesRegex(SystemExit,'USB 接收已停止'):
            launch.start(self.args)
        self.registry.assert_not_called()
        self.assertEqual(self.process.call_count,2)

    def test_viewer_exits_during_wait(self):
        first, viewer = MagicMock(), MagicMock()
        first.poll.return_value, viewer.poll.side_effect = 75, [None,None,1,1,1]
        self.registry.return_value = TARGET
        with self.assertRaisesRegex(SystemExit,'预览进程已退出'):
            launch.supervise([first, viewer], CFG)
        self.process.assert_not_called()

    def test_existing_preview_does_not_start_host(self):
        self.ready.side_effect = [True]
        launch.start(self.args)
        self.socket.assert_not_called()
        self.process.assert_not_called()
        self.registry.assert_not_called()

    def test_host_exit_codes(self):
        with patch.object(host, 'run') as run, patch.object(sys, 'argv',
                ['aoa_host','--serial','test-phone','--location','0x12340000']):
            for error, expected in ((host.Detached('gone'),75),(host.Stop('mismatch'),1),
                                    (OSError('port busy'),1)):
                run.side_effect = error
                self.assertEqual(host.main(),expected)
            for code, current, expected in [(-4,None,75),(-1,None,75),(-9,None,75),
                                           (-1,TARGET,1),(-9,TARGET,1),(-6,None,1)]:
                error = OSError()
                error.backend_error_code = code
                run.side_effect = error
                self.registry.return_value = current
                self.assertEqual(host.main(),expected)
            error.backend_error_code = -4
            self.registry.side_effect = host.Stop('serial mismatch')
            self.assertEqual(host.main(),1)

    def test_wait_timeout_retries_only_if_absent(self):
        args = SimpleNamespace(serial='test-phone', location=0x12340000, wait=0)
        self.registry.return_value = None
        with self.assertRaises(host.Detached):
            host.open_target(args,None,None,None)
        self.registry.return_value = TARGET
        with self.assertRaises(host.Stop) as result:
            host.open_target(args,None,None,None)
        self.assertNotIsInstance(result.exception,host.Detached)

if __name__ == '__main__':
    unittest.main(verbosity=2)
