#!/usr/bin/env python3
"""Security GenZxID server agent: CPU/RAM limits and TCP reachability, reported to Telegram.

Run once per minute by a systemd timer under an unprivileged account. Standard library only.
It reads /proc, opens TCP connections to the listed targets and calls the Telegram Bot API.
It never changes the system, and it never prints the bot token.
"""
import json
import os
import socket
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

REPEATS = 2  # readings in a row before a change is reported
MARGIN = 5   # percentage points below the limit before it counts as recovered


def cpu_ticks(text):
    values = [int(part) for part in text.splitlines()[0].split()[1:9]]
    return sum(values), values[3] + values[4]


def cpu_percent(first, second):
    elapsed = second[0] - first[0]
    return None if elapsed <= 0 else 100 * (1 - (second[1] - first[1]) / elapsed)


def memory_percent(text):
    values = {line.split(':')[0]: int(line.split()[1]) for line in text.splitlines() if ':' in line}
    total = values.get('MemTotal', 0)
    return 100 * (1 - values['MemAvailable'] / total) if total and 'MemAvailable' in values else None


def read(path):
    with open(path) as handle:
        return handle.read()


def parse_targets(text):
    """"web=192.0.2.10:22,db=db.example:5432" -> [(name, host, port)]."""
    targets = []
    for item in filter(None, (part.strip() for part in text.split(','))):
        name, address = item.split('=', 1)
        host, port = address.rsplit(':', 1)
        targets.append((name.strip(), host.strip('[] '), int(port)))
    return targets


def reachable(host, port, timeout=5):
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False


def observe(entry, bad):
    """Advance one check. Returns (new entry, changed state or None). bad None means "unclear"."""
    active = entry.get('active', False)
    if bad is None or bad == active:
        return {'active': active, 'count': 0}, None
    count = entry.get('count', 0) + 1
    if count < REPEATS:
        return {'active': active, 'count': count}, None
    return {'active': bad, 'count': 0}, bad


def beyond(value, limit):
    if value is None or limit <= 0:
        return None
    if value >= limit:
        return True
    return False if value < limit - MARGIN else None


def evaluate(state, host, cpu, memory, limits, targets, send):
    """Report changes. A state is only saved as reported once [send] succeeded, so it is retried."""
    checks = []
    for key, label, value in (('cpu', 'CPU', cpu), ('memory', 'RAM', memory)):
        if limits[key] > 0 and value is not None:
            checks.append((key, beyond(value, limits[key]),
                           f'{host}: {label} tinggi {value:.0f}%', f'{host}: {label} normal kembali {value:.0f}%'))
    for name, up in targets:
        checks.append((f'target:{name}', not up,
                       f'{name}: tidak bisa dihubungi dari {host}', f'{name}: bisa dihubungi lagi dari {host}'))
    for key, bad, raised, recovered in checks:
        entry, change = observe(state.get(key, {}), bad)
        if change is not None and not send(raised if change else recovered):
            entry = {'active': not change, 'count': REPEATS - 1}
        state[key] = entry
    return state


def telegram(token, chat):
    def send(message):
        data = urllib.parse.urlencode({'chat_id': chat, 'text': message}).encode()
        try:
            with urllib.request.urlopen(f'https://api.telegram.org/bot{token}/sendMessage', data, timeout=15):
                return True
        except urllib.error.HTTPError as error:
            print(f'Telegram refused the message: HTTP {error.code}', file=sys.stderr)
        except Exception as error:  # the message could carry the URL, so print only the type
            print(f'Telegram not reachable: {type(error).__name__}', file=sys.stderr)
        return False
    return send


def main():
    token, chat = os.environ.get('TELEGRAM_BOT_TOKEN', ''), os.environ.get('TELEGRAM_CHAT_ID', '')
    dry_run = '--dry-run' in sys.argv
    if not dry_run and not (token and chat):
        sys.exit('Set TELEGRAM_BOT_TOKEN and TELEGRAM_CHAT_ID in the environment file.')

    path = os.path.join(os.environ.get('STATE_DIRECTORY', '.'), 'state.json')
    try:
        state = json.loads(read(path))
    except (OSError, ValueError):
        state = {}
    first = cpu_ticks(read('/proc/stat'))
    time.sleep(1)
    cpu = cpu_percent(first, cpu_ticks(read('/proc/stat')))
    limits = {'cpu': int(os.environ.get('CPU_LIMIT', '90')), 'memory': int(os.environ.get('RAM_LIMIT', '90'))}
    targets = [(name, reachable(host, port)) for name, host, port in parse_targets(os.environ.get('TARGETS', ''))]
    memory = memory_percent(read('/proc/meminfo'))
    if dry_run:
        print(f'DRY RUN: CPU {cpu}, RAM {memory}, limits {limits}, targets {targets}')
        return
    state = evaluate(state, os.environ.get('SERVER_NAME') or socket.gethostname(), cpu, memory, limits, targets,
                     telegram(token, chat))
    with open(path + '.tmp', 'w') as handle:
        json.dump(state, handle)
    os.replace(path + '.tmp', path)


if __name__ == '__main__':
    main()
