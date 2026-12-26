"""Matched Fire TV runs against the owner's 26 December v0.23.73 observations."""
import re
import statistics
import time
from pathlib import Path

# Keep the full manual record, limitations and units alongside the comparison data.
BASELINE = Path(__file__).resolve().parents[1] / 'docs' / 'ThirksIPTV_v0.23.73_FireTV_Baseline.md'
SCREENS = {'home': 'Home', 'movies': 'Movies', 'tv': 'TV shows',
           'guide': 'Guide', 'sports': 'Sports Centre'}
PHASES = ('initial', 'settled', 'browsed')
GFX = ('frames', 'janky', 'jank_pct', 'median_ms', 'p90_ms', 'p95_ms', 'p99_ms',
       'missed_vsync', 'high_input_count', 'slow_ui_count', 'gpu_cache_mb')
MEM = ('pss_kb', 'java_kb', 'native_kb', 'code_kb', 'graphics_kb', 'swap_pss_kb', 'sqlite_kb')


def reference():
    # Read the labelled tables directly so the published record remains authoritative.
    text = BASELINE.read_text(encoding='utf8')
    rows = {}
    for line in text.splitlines():
        if line.startswith('| '):
            label, *cells = (s.strip() for s in line.strip('|').split('|'))
            rows[label] = cells
    screens = {}
    for key, label in SCREENS.items():
        values = [float(x) for cell in rows[label] for x in re.findall(r'[\d.]+', cell)]
        if len(values) != len(GFX):
            raise ValueError('Unexpected navigation baseline')
        screens[key] = dict(zip(GFX, values))
    labels = ('Total PSS', 'Java heap', 'Native heap', 'Code', 'Graphics', 'Swap PSS', 'SQLite memory')
    phases = {phase: {k: int(rows[label][i]) if rows[label][i] != '—' else None
                      for k, label in zip(MEM, labels)} for i, phase in enumerate(PHASES)}
    first, series = re.search(r'first (\d+) ms; subsequent five TotalTime samples ([\d, ]+) ms', text).groups()
    cold = int(re.search(r'Cold launch: TotalTime (\d+)', text)[1])
    return cold, int(first), [int(x) for x in series.split(',')], screens, phases


def graphics(text):
    # Only the isolated Android renderer summary. Never combine vendor HWC counters.
    text = re.split(r'(?im)^\s*(?:HWC\b|Hardware Composer\b)', text)[0]

    def value(label):
        match = re.search(r'^\s*' + label + r':\s*([\d.]+)', text, re.M | re.I)
        return float(match[1]) if match else None

    labels = ('Total frames rendered', 'Janky frames', '50th percentile', '90th percentile',
              '95th percentile', '99th percentile', 'Number Missed Vsync',
              'Number High input latency', 'Number Slow UI thread')
    result = {k: value(label) for k, label in zip(GFX[:2] + GFX[3:-1], labels)}
    if not result['frames'] or result['janky'] is None:
        raise SystemExit('Missing renderer summary. Discard this loop.')
    result['jank_pct'] = round(100 * result['janky'] / result['frames'], 2)
    gpu = re.search(r'(?im)^\s*Total GPU memory usage.*?([\d.]+)\s*MB\b', text)
    result['gpu_cache_mb'] = float(gpu[1]) if gpu else None
    return result


def navigation(screen, package, shell, check_focus, confirm):
    confirm('Load ' + SCREENS[screen] + ', focus a movable row and confirm it is ready.')
    check_focus()
    shell('dumpsys', 'gfxinfo', package, 'reset', required=True)
    keys = (20, 19) if screen in ('guide', 'sports') else (22, 21)
    for code in keys * 10:
        check_focus()
        shell('input', 'keyevent', str(code), required=True)
        time.sleep(1)
    result = graphics(shell('dumpsys', 'gfxinfo', package, required=True))
    check_focus()
    confirm('Confirm visible movement in both directions for all ten cycles.')
    return result


def compare(captures):
    cold, first, warm, screens, phases = reference()
    print('## Fire TV Cube Gen 3 — manual v0.23.73 (541001) versus retest')
    print('Match device, resolution, source, catalogue, VPN, focus and EPG/sports state.')
    print('OS TotalTime measures activity startup. Confirm usable Home separately. Cold n=1 is provisional.')
    print('Idle Home 0.0% CPU over ten short top samples, RSS 286M. Repeat top separately.')
    print('Warm first %d ms separately. Subsequent n=5, median %g ms, mean %g ms, range %d–%d ms.'
          % (first, statistics.median(warm), statistics.mean(warm), min(warm), max(warm)))
    print('No comparable playback (HTTP 403), endurance, direct input latency or initial load baseline.')
    print('Navigation used loaded screens and separate capture windows. Retest capture is immediate.')
    print('Input counts are events. GPU cache is separate from PSS. Memory crossed a PID change.')
    print('Differences are descriptive only. No leak or causal inference.\n')
    for data in captures:
        title = [data['version'], data['model'], data['mode'], data.get('screen', data.get('phase', ''))]
        if data.get('code'):
            title.append('build %d' % data['code'])
        if data.get('pid'):
            title.append('PID %d' % data['pid'])
        print('###', ' · '.join(filter(None, title)))
        print('\nMetric | Manual | Retest | Change (after − before)\n---|---:|---:|---:')

        def row(key, old, new, delta=False):
            def fmt(x):
                return '—' if x is None else '%g' % x
            change = '%+.2f' % (new - old) if delta and old is not None and new is not None else '—'
            print(key, '|', fmt(old), '|', fmt(new), '|', change)

        if data['mode'] == 'navigation':
            old = screens[data['screen']]
            for key in GFX:
                row('jank % (change in pp)' if key == 'jank_pct' else key, old[key],
                    data['gfx'].get(key), key.endswith('_ms') or key == 'jank_pct')
        elif data['mode'] == 'memory':
            for key, value in phases[data['phase']].items():
                row(key.replace('_kb', ' (KiB)'), value, data['samples'][0].get(key))
        elif data['mode'] in ('baseline', 'optimised'):
            runs = data['runs']
            cold_runs = [r['os_start_ms'] for r in runs if r.get('verified') and r['mode'] == 'cold']
            warm_runs = [r['os_start_ms'] for r in runs if r.get('verified') and r['mode'] == 'warm']
            row('Cold ms (retest median, n=%d)' % len(cold_runs), cold,
                statistics.median(cold_runs) if cold_runs else None)
            row('First warm ms', first, warm_runs[0] if warm_runs else None)
            rest = warm_runs[1:]
            row('Later warm median ms (retest n=%d)' % len(rest), statistics.median(warm),
                statistics.median(rest) if rest else None, len(rest) >= len(warm))
        else:
            raise SystemExit('Use a launch, navigation or phase-specific memory capture for --fire-tv.')
        print()
