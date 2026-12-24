#!/usr/bin/env python3
"""Security GenZxID server agent: CPU/RAM, TCP, URL, certificate and backup checks, reported to Telegram.

Run once per minute by a systemd timer under an unprivileged account. Standard library only.
It reads /proc and one backup status file, connects to the listed targets and URLs, and calls
the Telegram Bot API.
It never changes the system, and it never prints the bot token.
"""
import json
import os
import socket
import ssl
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


def parse_urls(text):
    """Comma separated http(s) addresses. Credentials and query strings are refused."""
    urls = []
    for url in filter(None, (part.strip() for part in text.split(','))):
        parts = urllib.parse.urlsplit(url)
        if parts.scheme not in ('http', 'https') or not parts.hostname or '@' in parts.netloc or parts.query:
            raise ValueError('URLS must be http(s) addresses without credentials or query strings')
        urls.append(url)
    return urls


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def http_status(url, timeout=8):
    """The status code, or None when no HTTP answer arrived (including a bad certificate)."""
    request = urllib.request.Request(url, headers={'User-Agent': 'SecurityGenZxID-monitor'})
    try:
        with urllib.request.build_opener(NoRedirect).open(request, timeout=timeout) as response:
            return response.status
    except urllib.error.HTTPError as error:
        return error.code
    except (OSError, ValueError):
        return None


def cert_days(url, timeout=8):
    parts = urllib.parse.urlsplit(url)
    if parts.scheme != 'https':
        return None
    try:
        with socket.create_connection((parts.hostname, parts.port or 443), timeout=timeout) as raw:
            with ssl.create_default_context().wrap_socket(raw, server_hostname=parts.hostname) as secure:
                expires = ssl.cert_time_to_seconds(secure.getpeercert()['notAfter'])
        return int((expires - time.time()) // 86400)
    except (OSError, ValueError, KeyError):
        return None


def backup_state(text, max_age_hours, now):
    """'ok', 'running', 'failed', 'stale' or 'unreadable' from the status file's text."""
    try:
        data = json.loads(text)
        finished, status = int(data['finished_at']), data['status']
    except (ValueError, KeyError, TypeError):
        return 'unreadable'
    if not 0 < finished <= now + 3600 or status not in ('success', 'failed', 'running'):
        return 'unreadable'
    if status == 'failed':
        return 'failed'
    if now - finished > max_age_hours * 3600:
        return 'stale'
    return 'ok' if status == 'success' else 'running'


def url_checks(host, results, warn_days):
    """results: [(url, status code or None, certificate days or None)]."""
    checks = []
    for url, code, days in results:
        answer = f'HTTP {code}' if code else 'tidak ada jawaban'
        checks.append((f'url:{url}', code is None or code >= 400,
                       f'{host}: {url} gagal ({answer})', f'{host}: {url} normal lagi ({answer})', REPEATS))
        if days is not None:
            checks.append((f'ssl:{url}', days <= warn_days,
                           f'{host}: sertifikat {url} tersisa {days} hari', f'{host}: sertifikat {url} sudah diperbarui', 1))
    return checks


def backup_checks(host, state):
    if state is None or state == 'running':
        return []
    return [('backup', state != 'ok', f'{host}: backup bermasalah ({state})', f'{host}: backup berhasil lagi',
             REPEATS if state == 'unreadable' else 1)]


def observe(entry, bad, repeats=REPEATS):
    """Advance one check. Returns (new entry, changed state or None). bad None means "unclear"."""
    active = entry.get('active', False)
    if bad is None or bad == active:
        return {'active': active, 'count': 0}, None
    count = entry.get('count', 0) + 1
    if count < repeats:
        return {'active': active, 'count': count}, None
    return {'active': bad, 'count': 0}, bad


def beyond(value, limit):
    if value is None or limit <= 0:
        return None
    if value >= limit:
        return True
    return False if value < limit - MARGIN else None


def evaluate(state, host, cpu, memory, limits, targets, send, extra=()):
    """Report changes. A state is only saved as reported once [send] succeeded, so it is retried."""
    checks = []
    for key, label, value in (('cpu', 'CPU', cpu), ('memory', 'RAM', memory)):
        if limits[key] > 0 and value is not None:
            checks.append((key, beyond(value, limits[key]),
                           f'{host}: {label} tinggi {value:.0f}%', f'{host}: {label} normal kembali {value:.0f}%', REPEATS))
    for name, up in targets:
        checks.append((f'target:{name}', not up,
                       f'{name}: tidak bisa dihubungi dari {host}', f'{name}: bisa dihubungi lagi dari {host}', REPEATS))
    for key, bad, raised, recovered, repeats in checks + list(extra):
        entry, change = observe(state.get(key, {}), bad, repeats)
        if change is not None and not send(raised if change else recovered):
            entry = {'active': not change, 'count': repeats - 1}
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
    urls = [(url, http_status(url), cert_days(url)) for url in parse_urls(os.environ.get('URLS', ''))]
    backup = None
    backup_file = os.environ.get('BACKUP_STATUS_FILE', '')
    if backup_file:
        try:
            with open(backup_file) as handle:
                text = handle.read(4096)
        except (OSError, ValueError):
            text = ''
        backup = backup_state(text, int(os.environ.get('BACKUP_MAX_AGE_HOURS', '26')), time.time())
    if dry_run:
        print(f'DRY RUN: CPU {cpu}, RAM {memory}, limits {limits}, targets {targets}, urls {urls}, '
              f'backup {backup or "not configured"}')
        return
    host = os.environ.get('SERVER_NAME') or socket.gethostname()
    extra = url_checks(host, urls, int(os.environ.get('SSL_WARN_DAYS', '14'))) + backup_checks(host, backup)
    state = evaluate(state, host, cpu, memory, limits, targets, telegram(token, chat), extra)
    with open(path + '.tmp', 'w') as handle:
        json.dump(state, handle)
    os.replace(path + '.tmp', path)


if __name__ == '__main__':
    main()
