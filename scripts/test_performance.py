"""Run with python3 -B scripts/test_performance.py. No device or real timings."""
import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import fire_tv
import performance as perf


class LaunchTests(unittest.TestCase):
    def setUp(self):
        self.pid = 101
        self.generation = 101
        self.foreground = True
        self.commands = []
        self.closes = True
        self.serial = 'test-device'
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.output = Path(directory.name) / 'test.json'
        self.args = SimpleNamespace(mode='optimised', count=10, settle=12, exit_timeout=1,
                                    output=self.output, warm_only=False, serial=self.serial)
        self.addCleanup(perf.ADB.__setitem__, slice(None), ['adb'])
        for mock in (patch.object(perf.subprocess, 'run', side_effect=self.run_adb),
                     patch.object(perf.time, 'sleep'), patch.object(perf, 'confirm', self.confirm),
                     patch('sys.stdout', new=io.StringIO())):
            mock.start()
            self.addCleanup(mock.stop)

    def confirm(self, message):
        if 'Close app' in message and self.closes:
            self.pid = None
            self.foreground = False

    def run_adb(self, cmd, **kwargs):
        self.assertEqual(cmd[:3], ['adb', '-s', self.serial])
        command = ' '.join(cmd[3:])
        self.commands.append(command)
        self.assertNotRegex(command, r'force-stop|\bkill\b|pm clear|run-as|start -S')
        result = ''
        if command == 'get-state':
            result = 'device'
        elif command.startswith('shell dumpsys package'):
            result = 'versionName=0.24.0 versionCode=543001'
        elif command.startswith('shell ps '):
            result = 'PID NAME\n1 init\n44 system_server\n'
            if self.pid:
                result += '%d %s' % (self.pid, perf.PKG)
        elif command.startswith('shell input keyevent 3'):
            self.foreground = False
        elif command.startswith('shell dumpsys window'):
            result = 'mCurrentFocus=Window{abc u0 %s/.Activity}' % (perf.PKG if self.foreground else 'launcher')
        elif command.startswith('shell date'):
            result = '100'
        elif command.startswith('shell am start'):
            if not self.pid:
                self.generation += 1
                self.pid = self.generation
            self.foreground = True
            result = 'Status: ok\nTotalTime: 231'
        elif command.startswith('shell pidof'):
            result = str(self.pid)
        return SimpleNamespace(returncode=0, stdout=result)

    def test_ten_pairs_only_after_exit(self):
        perf.capture(self.args)
        self.assertNotIn(self.serial, self.output.read_text())
        runs = json.loads(self.output.read_text())['runs']
        self.assertEqual(20, len(runs))
        self.assertEqual(10, len({r['pid'] for r in runs}))
        for cold, warm in zip(runs[::2], runs[1::2]):
            self.assertEqual((cold['mode'], warm['mode']), ('cold', 'warm'))
            self.assertEqual(cold['pid'], warm['pid'])
            self.assertTrue(cold['verified'] and warm['verified'])

    def test_cached_process_stops_without_launch_and_restores_property(self):
        self.closes = False
        with patch.object(perf.time, 'monotonic', side_effect=[0, 2]), self.assertRaisesRegex(SystemExit, 'still present'):
            perf.capture(self.args)
        self.assertFalse(any('am start' in cmd for cmd in self.commands))
        self.assertEqual(self.commands[-1], "shell setprop log.tag.ThirksPerf ''")

    def test_unknown_process_state_is_not_cold(self):
        for output in ('', 'PID NAME\n', 'PID NAME\n1 init', 'permission denied'):
            with patch.object(perf, 'shell', return_value=output), self.assertRaises(SystemExit):
                perf.prepare_cold(1, None)

    def test_lost_adb_is_not_cold(self):
        with patch.object(perf.subprocess, 'run', return_value=SimpleNamespace(returncode=1)), self.assertRaises(SystemExit):
            perf.prepare_cold(1, None)

    def test_unexpected_restart_aborts(self):
        with patch.object(perf, 'process', side_effect=[101, None, 120]), self.assertRaises(SystemExit):
            perf.prepare_cold(1, 101)

    def test_recreated_warm_process_is_rejected(self):
        self.args.warm_only = True
        with patch.object(perf, 'process', side_effect=[101, 101, 101, 102]), self.assertRaises(SystemExit):
            perf.capture(self.args)
        self.assertFalse(self.output.exists())

    def test_recovery_or_no_confirmation_cancels(self):
        with patch.object(perf, 'confirm', side_effect=SystemExit):
            self.pid = None
            with self.assertRaises(SystemExit):
                perf.capture(self.args)
        self.assertEqual(1, sum('am start' in c for c in self.commands))
        self.assertFalse(self.output.exists())


class ComparisonTests(unittest.TestCase):
    def test_record(self):
        cold, first, warm, screens, phases = fire_tv.reference()
        self.assertEqual((3318, 354, [342, 264, 268, 254, 264]), (cold, first, warm))
        self.assertEqual(97, screens['sports']['p95_ms'])
        self.assertEqual(75.57, screens['home']['jank_pct'])
        self.assertEqual(64244, phases['browsed']['swap_pss_kb'])
        self.assertIsNone(phases['settled']['code_kb'])

    def test_only_verified_warm_samples_after_first(self):
        runs = [dict(mode='warm', verified=True, os_start_ms=x) for x in (900, 220, 240, 250, 270, 290)]
        runs += [dict(mode='warm', os_start_ms=1), dict(mode='cold', verified=True, os_start_ms=2210)]
        with redirect_stdout(io.StringIO()) as report:
            fire_tv.compare([dict(mode='optimised', model='test', version='test', runs=runs)])
        self.assertIn('n=5) | 264 | 250 | -14.00', report.getvalue())
        self.assertIn('3318 | 2210 | —', report.getvalue())

    def test_memory_categories(self):
        for total in ['TOTAL:', 'TOTAL PSS:']:
            values = perf.memory('TOTAL 5\nApp Summary\nJava Heap: 77\n' + total +
                                 ' 359512 TOTAL SWAP PSS: 64244\nMEMORY_USED: 6864')
            self.assertEqual((359512, 64244, 6864, 77),
                             tuple(values[k] for k in ('pss_kb', 'swap_pss_kb', 'sqlite_kb', 'java_kb')))

    @patch('fire_tv.time.sleep')
    def test_loaded_navigation(self, sleep):
        commands = []
        def shell(*args, **kwargs):
            commands.append(args)
            return ('Total frames rendered: 119\nJanky frames: 47 (39.50%)\n95th percentile: 97ms\n'
                    'Number High input latency: 59\nHWC\n99th percentile: 999ms')
        for screen in fire_tv.SCREENS:
            commands.clear()
            sleep.reset_mock()
            result = fire_tv.navigation(screen, perf.PKG, shell, lambda: None, lambda _: None)
            self.assertEqual('reset', commands[0][-1])
            self.assertEqual(('dumpsys', 'gfxinfo', perf.PKG), commands[-1])
            pair = ['20', '19'] if screen in ('sports', 'guide') else ['22', '21']
            self.assertEqual(pair * 10, [c[-1] for c in commands[1:-1]])
            self.assertEqual(20, sleep.call_count)
            self.assertTrue(all(c[0] == (1,) for c in sleep.call_args_list))
            self.assertEqual(39.5, result['jank_pct'])
            self.assertEqual(59, result['high_input_count'])
            self.assertIsNone(result['p99_ms'])


if __name__ == '__main__':
    unittest.main()
