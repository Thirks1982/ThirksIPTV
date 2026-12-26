import argparse
import json
import math
import re
import statistics
import subprocess
import time
from pathlib import Path

PKG = 'com.thirks.iptv'
TAG = 'ThirksPerf'
MARKERS = set('frame_ms resume_ms catalogue_ms home_ms request art_hit art_miss art_eviction '
              'play_frame_ms rebuffer trim refresh_ms search_filter_ms input_frame_ms image_hit '
              'image_load image_kb'.split())


def shell(*args):
    return subprocess.run(['adb', 'shell', *args], stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, timeout=45, encoding='utf8',
                          errors='replace').stdout.strip()


def number(pattern, data):
    match = re.search(pattern, data, re.M)
    return float(match.group(1)) if match else None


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
                pss_kb=number(r'^\s*TOTAL(?: PSS:)?\s+(\d+)', mem),
                frames_ms=frames or None, janky=number(r'Janky frames:\s+(\d+)', gfx),
                total=number(r'Total frames rendered:\s+(\d+)', gfx),
                **{k: number(label + r':\s+(\d+)', mem) for k, label in
                   [('java_kb', 'Java Heap'), ('native_kb', 'Native Heap'), ('graphics_kb', 'Graphics')]})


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
    if subprocess.run(['adb', 'get-state'], capture_output=True).stdout.strip() != b'device':
        raise SystemExit('Select one authorised device using ANDROID_SERIAL')
    package = shell('dumpsys', 'package', PKG)
    version = re.search(r'versionName=([\w.-]+)', package)
    if not version:
        raise SystemExit('Package unavailable')
    prop = 'log.tag.' + TAG
    old = shell('getprop', prop)
    if not re.fullmatch('[a-zA-Z0-9]*', old):
        raise SystemExit('Unexpected log setting')
    data = dict(mode=args.mode, version=version[1], code=number(r'versionCode=(\d+)', package),
                api=shell('getprop', 'ro.build.version.sdk'), model=shell('getprop', 'ro.product.model'),
                display=shell('wm', 'size'), density=shell('wm', 'density'), runs=[], samples=[], events={})
    target = Path(args.output or args.mode + '.json')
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
            for _ in range(args.count):
                for mode in ('cold', 'warm'):
                    if mode == 'cold':
                        shell('am', 'force-stop', PKG)
                    else:
                        shell('input', 'keyevent', '3')
                        time.sleep(2)
                    since = int(shell('date', '+%s'))
                    result = shell('am', 'start', '-W', '--activity-single-top', '-n', PKG + '/.MainActivity')
                    if 'Status: ok' not in result:
                        raise SystemExit('Activity launch failed')
                    time.sleep(args.settle)
                    marks = events(since)
                    data['runs'].append(dict(mode=mode, os_start_ms=number(r'TotalTime:\s+(\d+)', result),
                        **{k: v[0] for k, v in marks.items() if k.endswith('_ms')}))
                    save()
        else:
            end = time.monotonic() + args.seconds
            save()
            for code in [22] * args.sweep + [21] * args.sweep:
                if PKG not in shell('dumpsys', 'window', 'windows').partition('mCurrentFocus=')[2].split('\n')[0]:
                    raise SystemExit('App focus unavailable')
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
    parser.add_argument('mode', choices=['baseline', 'optimised', 'compare', 'smoke', 'endurance'])
    parser.add_argument('files', nargs='*')
    parser.add_argument('--output')
    parser.add_argument('--count', type=int, default=10)
    parser.add_argument('--settle', type=int, default=12)
    parser.add_argument('--seconds', type=int, default=60)
    parser.add_argument('--sweep', type=int, default=0)
    args = parser.parse_args()
    if args.mode == 'compare':
        for path in args.files or ['baseline.json', 'optimised.json']:
            report(json.loads(Path(path).read_text()))
    else:
        capture(args)
