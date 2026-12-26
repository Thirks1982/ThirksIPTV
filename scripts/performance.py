import argparse
import json
import math
import re
import statistics
import subprocess
import time
import sys
import fire_tv
from pathlib import Path

PKG = 'com.thirks.iptv'
TAG = 'ThirksPerf'
MARKERS = set('frame_ms resume_ms catalogue_ms home_ms request art_hit art_miss art_eviction '
              'play_frame_ms rebuffer trim refresh_ms search_filter_ms input_frame_ms image_hit '
              'image_load image_kb'.split())


ADB = ['adb']


def adb(*args, required=True):
    try:
        result = subprocess.run(ADB + list(args), stdout=subprocess.PIPE,
                                stderr=subprocess.DEVNULL, timeout=45, encoding='utf8', errors='replace')
    except (OSError, subprocess.TimeoutExpired):
        raise SystemExit('ADB unavailable or timed out. Check the selected device.') from None
    if result.returncode:
        if required:
            raise SystemExit('ADB command failed. Check the device and stop testing.')
        return ''
    return result.stdout.strip()


def shell(*args, required=False):
    return adb('shell', *args, required=required)


def confirm(message):
    print(message, 'Type yes to continue or press Enter to stop.', file=sys.stderr)
    if sys.stdin.readline().strip().lower() != 'yes':
        raise SystemExit('Capture stopped. Previously saved samples are retained.')


def process():
    # A failed pidof can mean a lost ADB connection. Require a complete process listing.
    lines = shell('ps', '-A', '-o', 'PID,NAME', required=True).splitlines()
    if not lines or lines[0].split() != ['PID', 'NAME']:
        raise SystemExit('Cannot verify process state on this device.')
    entries = [line.split(None, 1) for line in lines[1:]]
    if not all(len(row) == 2 and row[0].isdigit() for row in entries) or not any(
            name == 'system_server' for _, name in entries):
        raise SystemExit('Incomplete process list. No launch attempted.')
    pids = [int(pid) for pid, name in entries if name == PKG or name.startswith(PKG + ':')]
    if len(pids) > 1:
        raise SystemExit('Multiple app processes. Stop testing until they have exited.')
    return pids[0] if pids else None


def focused():
    window = shell('dumpsys', 'window', 'windows', required=True)
    match = re.search(r'mCurrentFocus=Window\{([^}]+)\}', window)
    if not match:
        raise SystemExit('Cannot verify window focus.')
    return PKG + '/' in match[1]


def check_focus():
    if not focused():
        raise SystemExit('App focus unavailable. Stop testing.')


def prepare_cold(timeout, previous):
    pid = process()
    if previous is not None and pid != previous:
        raise SystemExit('Unexpected process exit or restart. Check recovery before testing.')
    if pid is not None:
        confirm('Wait for settled Home. Hold Back, select Close app normally, then confirm. '
                'Stop if recovery appears or the app closes unexpectedly.')
    deadline = time.monotonic() + timeout
    while True:
        current = process()
        if current is not None and current != pid:
            raise SystemExit('Process restarted during exit. Stop testing.')
        if current is None:
            time.sleep(1)
            if process() is None:
                return
            raise SystemExit('Process restarted before cold launch. Stop testing.')
        if time.monotonic() >= deadline:
            raise SystemExit('App process still present. Cold run stopped. Use --warm-only on settled Home.')
        time.sleep(1)


def launch(mode, args, previous):
    if mode == 'cold':
        prepare_cold(args.exit_timeout, previous)
    else:
        check_focus()
        if previous is None or process() != previous:
            raise SystemExit('Process changed before warm resume.')
        shell('input', 'keyevent', '3', required=True)
        time.sleep(2)
        if focused():
            raise SystemExit('App did not background. Warm run stopped.')
    since = int(shell('date', '+%s', required=True))
    if process() != (None if mode == 'cold' else previous):
        raise SystemExit('Unexpected process change. Launch cancelled.')
    result = shell('am', 'start', '-W', '--activity-single-top', '-n', PKG + '/.MainActivity', required=True)
    pid = process()
    total = number(r'^\s*TotalTime:\s+(\d+)', result)
    if 'Status: ok' not in result or total is None or not pid or (mode == 'warm' and pid != previous):
        raise SystemExit('Invalid launch timing or process changed. Run stopped.')
    time.sleep(args.settle)
    marks = events(since)
    if mode == 'cold':
        confirm('Confirm Home is usable and startup settled. Stop if recovery is visible.')
    check_focus()
    if process() != pid or 'os_crash' in marks or 'os_anr' in marks:
        raise SystemExit('Process changed or failure recorded. Check device diagnostics.')
    return dict(mode=mode, pid=pid, verified=True, os_start_ms=total,
                **{k: v[0] for k, v in marks.items() if k.endswith('_ms')})


def number(pattern, data):
    match = re.search(pattern, data, re.M)
    return float(match.group(1)) if match else None


def memory(mem):
    # Prefer the app summary over the earlier per-heap PSS table.
    summary = mem.split('App Summary')[-1]
    return dict(pss_kb=number(r'^\s*TOTAL(?: PSS)?:?\s+(\d+)', summary),
                swap_pss_kb=number(r'TOTAL SWAP PSS:\s+(\d+)', summary),
                sqlite_kb=number(r'MEMORY_USED:\s+(\d+)', mem),
                **{k: number(r'^\s*' + label + r':\s+(\d+)', summary) for k, label in
                   [('java_kb', 'Java Heap'), ('native_kb', 'Native Heap'),
                    ('graphics_kb', 'Graphics'), ('code_kb', 'Code')]})


def sample():
    mem = shell('dumpsys', 'meminfo', PKG)
    gfx = shell('dumpsys', 'gfxinfo', PKG, 'framestats')
    frames = []
    for block in gfx.split('---PROFILEDATA---')[1::2]:
        rows = block.strip().splitlines()
        if not rows:
            continue
        headers = rows[0].split(',')
        for row in rows[1:]:
            fields = dict(zip(headers, row.split(',')))
            try:
                ms = (int(fields['FrameCompleted']) - int(fields['IntendedVsync'])) / 1e6
                if fields['Flags'] == '0' and 0 < ms < 60000:
                    frames.append(round(ms, 2))
            except (KeyError, ValueError):
                pass
    return dict(time=int(time.time()), pid=number(r'^(\d+)', shell('pidof', PKG)),
                cpu_pct=number(r'^\s*([\d.]+)% \d+/com\.thirks\.iptv:', shell('dumpsys', 'cpuinfo')),
                available_kb=number(r'MemAvailable:\s+(\d+)', shell('cat', '/proc/meminfo')),
                **memory(mem),
                frames_ms=frames or None, janky=number(r'Janky frames:\s+(\d+)', gfx),
                total=number(r'Total frames rendered:\s+(\d+)', gfx))


def events(since, until=math.inf):
    data = shell('logcat', '-d', '-v', 'epoch', '-b', 'main', '-b', 'events',
                 TAG + ':D', 'am_anr:I', 'am_crash:I', 'am_proc_died:I', "'*:S'")
    result = {}
    for line in data.splitlines():
        if not since <= (number(r'^\s*([\d.]+)', line) or 0) < until:
            continue
        marker = re.search(r'ThirksPerf\s*:\s*([a-z_]+)=(\d+)$', line)
        event = re.search(r'am_(crash|anr|proc_died)\s*:', line)
        if marker and marker[1] in MARKERS:
            result.setdefault(marker[1], []).append(int(marker[2]))
        elif event and PKG in line:
            result.setdefault('os_' + event[1], []).append(1)
    return result


def summary(rows):
    if not rows:
        return 'unavailable'
    data = sorted(rows)
    return ' / '.join('%g' % v for v in (min(data), statistics.median(data),
                                       data[math.ceil(.9 * len(data)) - 1], max(data)))


def report(data):
    print('###', data['mode'], data['version'], data['model'])
    print('Metric | n | min / median / p90 / max\n---|---:|---')
    for mode in ('cold', 'warm'):
        runs = [r for r in data['runs'] if r['mode'] == mode]
        for key in ('os_start_ms', 'frame_ms', 'home_ms', 'catalogue_ms', 'resume_ms'):
            values = [r[key] for r in runs if r.get(key) is not None]
            print(mode, key, '|', len(values), '|', summary(values))
    for key in ('cpu_pct', 'pss_kb', 'java_kb', 'native_kb', 'graphics_kb', 'available_kb'):
        values = [r[key] for r in data['samples'] if r.get(key) is not None]
        print(key, '|', len(values), '|', summary(values))
    for key, values in data['events'].items():
        print(key, '|', len(values), '|', summary(values))
    frames = data['events'].get('input_frame_ms', [])
    if frames:
        print('\nEstimated key to frame callback p95 (ms)', sorted(frames)[math.ceil(.95*len(frames))-1])
    print()


def capture(args):
    ADB[:] = ['adb'] + (['-s', args.serial] if args.serial else [])
    if adb('get-state') != 'device':
        raise SystemExit('Select one authorised device using ANDROID_SERIAL')
    package = shell('dumpsys', 'package', PKG)
    version = re.search(r'versionName=([\w.-]+)', package)
    if not version:
        raise SystemExit('Package unavailable')
    prop = 'log.tag.' + TAG
    old = shell('getprop', prop, required=True)
    if not re.fullmatch('[a-zA-Z0-9]*', old):
        raise SystemExit('Unexpected log setting')
    data = dict(mode=args.mode, version=version[1], code=number(r'versionCode=(\d+)', package),
                api=shell('getprop', 'ro.build.version.sdk'), model=shell('getprop', 'ro.product.model'),
                display=shell('wm', 'size'), density=shell('wm', 'density'), runs=[], samples=[], events={})
    target = Path(args.output or args.mode + '.json')
    if args.mode in ('navigation', 'memory'):
        pid = process()
        if not pid:
            raise SystemExit('Open the app before measuring.')
        data['pid'] = pid
        if args.mode == 'navigation':
            data['screen'] = args.screen
            data['gfx'] = fire_tv.navigation(args.screen, PKG, shell, check_focus, confirm)
        else:
            data['phase'] = args.phase
            check_focus()
            data['samples'].append(dict(pid=pid, **memory(shell('dumpsys', 'meminfo', PKG, required=True))))
        if process() != pid:
            raise SystemExit('Process changed. Discarding capture.')
        target.write_text(json.dumps(data, indent=2))
        fire_tv.compare([data])
        return

    def save():
        data['samples'].append(sample())
        nonlocal cursor
        # Commit complete seconds only, so rolling buffers cannot erase earlier samples.
        until = int(shell('date', '+%s'))
        for name, values in events(cursor, until).items():
            data['events'].setdefault(name, []).extend(values)
        cursor = until
        target.write_text(json.dumps(data, indent=2))
    try:
        shell('setprop', prop, 'DEBUG')
        cursor = int(shell('date', '+%s')) + 1
        time.sleep(1)
        if args.mode in ('baseline', 'optimised'):
            previous = None
            if args.warm_only:
                confirm('Confirm settled Home in the foreground with no playback or recovery.')
                previous = process()
            for _ in range(args.count):
                for mode in (('warm',) if args.warm_only else ('cold', 'warm')):
                    run = launch(mode, args, previous)
                    previous = run['pid']
                    data['runs'].append(run)
                    save()
        else:
            end = time.monotonic() + args.seconds
            save()
            for code in [22] * args.sweep + [21] * args.sweep:
                check_focus()
                shell('input', 'keyevent', str(code))
                time.sleep(.25)
            while time.monotonic() < end:
                time.sleep(min(30, max(0, end - time.monotonic())))
                save()
        for name, values in events(cursor).items():
            data['events'].setdefault(name, []).extend(values)
        target.write_text(json.dumps(data, indent=2))
    finally:
        shell('setprop', prop, old or "''")
    report(data)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('mode', choices=['baseline', 'optimised', 'compare', 'smoke', 'endurance',
                                         'navigation', 'memory'])
    parser.add_argument('--serial', help='ADB device serial (defaults to ANDROID_SERIAL)')
    parser.add_argument('--exit-timeout', type=int, default=60)
    parser.add_argument('--warm-only', action='store_true')
    parser.add_argument('--screen', choices=fire_tv.SCREENS)
    parser.add_argument('--phase', choices=fire_tv.PHASES)
    parser.add_argument('--fire-tv', action='store_true', help='Compare with the manual v0.23.73 record')
    parser.add_argument('files', nargs='*')
    parser.add_argument('--output')
    parser.add_argument('--count', type=int, default=10)
    parser.add_argument('--settle', type=int, default=12)
    parser.add_argument('--seconds', type=int, default=60)
    parser.add_argument('--sweep', type=int, default=0)
    args = parser.parse_intermixed_args()
    if min(args.count, args.settle, args.exit_timeout) < 1:
        parser.error('count, settle and exit timeout must be positive')
    if args.warm_only and args.mode not in ('baseline', 'optimised'):
        parser.error('--warm-only requires baseline or optimised')
    if args.mode == 'navigation' and not args.screen:
        parser.error('navigation requires --screen')
    if args.mode == 'memory' and not args.phase:
        parser.error('memory requires --phase')
    if args.mode != 'compare' and (args.files or args.fire_tv):
        parser.error('input files and --fire-tv require compare')
    if not args.output:
        args.output = (args.screen or args.phase or args.mode) + '.json'
    if args.mode == 'compare' and args.fire_tv:
        fire_tv.compare([json.loads(Path(path).read_text()) for path in args.files or ['optimised.json']])
        sys.exit(0)
    if args.mode == 'compare':
        for path in args.files or ['baseline.json', 'optimised.json']:
            report(json.loads(Path(path).read_text()))
    else:
        capture(args)
