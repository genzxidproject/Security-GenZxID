#!/usr/bin/env python3
"""Security GenZxID guard: SSH login failures, Fail2Ban, firewall, Nginx and Docker, sent to Telegram.

Two runs, started by one timer. "--probe" runs as root without network access and only asks
Fail2Ban, the firewall and, when asked for, Nginx and Docker for their state. The normal run is
unprivileged: it reads the sshd journal and that small file, and calls the Telegram Bot API.
It blocks no address, changes no firewall rule, starts or stops nothing, and never prints the token.
"""
import datetime
import ipaddress
import json
import os
import re
import socket
import subprocess
import sys
import time

import genzxid_agent as agent

PROBE_FILE = '/run/genzxid-guard/probe.json'
PROBE_MAX_AGE = 300
NGINX_WINDOW = 600
DOCKER = ['docker', 'ps', '--all', '--no-trunc', '--format', '{{.Names}}|{{.State}}|{{.Status}}']
CONTAINER_NAME = re.compile(r'^[A-Za-z0-9][A-Za-z0-9_.-]{0,127}$')
HIT = re.compile(r'^[^"]*\[(\d{2}/[A-Za-z]{3}/\d{4}:[\d:]{8} [+-]\d{4})\] "[^"]*" (\d{3}) ')
LINE = re.compile(r'^(\d+)(?:\.\d+)? \S+ sshd(?:-session)?\[\d+\]: (.*)$')
# The user name is chosen by whoever is trying to sign in. It is matched greedily, so the
# address is always the one sshd appended at the end.
PATTERNS = (
    ('accepted', re.compile(r'^Accepted \S+ for (.*) from (\S+) port \d+ ssh2(?:: .*)?$')),
    ('failed', re.compile(r'^Failed \S+ for (?:invalid user )?(.*) from (\S+) port \d+(?: ssh2)?(?:: .*)?$')),
    ('invalid', re.compile(r'^Invalid user (.*) from (\S+)(?: port \d+)?$')),
)
JOURNAL = ['journalctl', '-q', '--no-pager', '-o', 'short-unix', '_COMM=sshd', '_COMM=sshd-session']


def parse_log(text):
    """[(time, kind, user, address)] from short-unix journal lines."""
    events = []
    for line in text.splitlines():
        match = LINE.match(line)
        if not match:
            continue
        for kind, pattern in PATTERNS:
            found = pattern.match(match.group(2))
            if found:
                user = ''.join(c if c.isprintable() else '?' for c in found.group(1))[:40]
                events.append((int(match.group(1)), kind, user, found.group(2)[:45]))
                break
    return events


def parse_admins(text):
    """Comma separated addresses or networks. A typo stops the run instead of exempting nothing silently."""
    return [ipaddress.ip_network(item.strip(), strict=False) for item in text.split(',') if item.strip()]


def is_admin(address, admins):
    try:
        ip = ipaddress.ip_address(address)
    except ValueError:
        return False
    return any(ip in network for network in admins)


def attackers(events, since, limit, admins):
    """[(address, attempts, signed in afterwards)] for addresses at or over the limit."""
    rows = {}
    for when, kind, _, address in events:
        if kind != 'accepted' and when >= since and not is_admin(address, admins):
            rows.setdefault(address, []).append((when, kind))
    found = []
    for address, tries in rows.items():
        # sshd logs "Invalid user" and then "Failed" for one try; key-only servers log just the first.
        attempts = max(sum(kind == name for _, kind in tries) for name in ('failed', 'invalid'))
        if attempts >= limit:
            first = min(when for when, _ in tries)
            signed_in = any(k == 'accepted' and a == address and w >= first for w, k, _, a in events)
            found.append((address, attempts, signed_in))
    return sorted(found, key=lambda item: -item[1])


def run(command):
    """Output of a fixed command, or None when it is missing or fails."""
    try:
        result = subprocess.run(command, capture_output=True, text=True, errors='replace', timeout=30,
                                env={'PATH': '/usr/sbin:/usr/bin:/sbin:/bin', 'LC_ALL': 'C'})
    except (OSError, subprocess.TimeoutExpired):
        return None
    return result.stdout if result.returncode == 0 else None


def read_log(limit_lines=5000):
    """The last 24 hours of sshd entries, or None when the journal shows none at all."""
    if not run(JOURNAL + ['-n', '1']):
        return None
    text = run(JOURNAL + ['--since', '24 hours ago', '-n', str(limit_lines)])
    return text


def firewall_state(ufw_conf, firewalld, nft_rules, iptables_rules):
    """True when incoming traffic is filtered, False when it is not, None when that cannot be told."""
    if re.search(r'(?mi)^ENABLED=yes', ufw_conf or '') or (firewalld or '').strip() == 'active':
        return True
    if nft_rules is not None:
        if re.search(r'hook input[^\n]*policy drop', nft_rules):
            return True
        return None if re.search(r'(?<![\w-])(drop|reject)(?![\w-])', nft_rules) else False
    if iptables_rules is not None:
        if re.search(r'(?m)^-P INPUT DROP', iptables_rules):
            return True
        return None if re.search(r'-j (DROP|REJECT)', iptables_rules) else False
    return None


def server_errors(text, now):
    """5xx answers in the last ten minutes of an access log, or None when its format is not understood."""
    errors, understood = 0, False
    for line in text.splitlines():
        match = HIT.match(line)
        if not match:
            continue
        try:
            when = datetime.datetime.strptime(match.group(1), '%d/%b/%Y:%H:%M:%S %z').timestamp()
        except ValueError:
            continue
        understood = True
        errors += when >= now - NGINX_WINDOW and match.group(2)[0] == '5'
    return errors if understood or not text.strip() else None


def read_tail(path, size=1 << 20):
    try:
        with open(path, 'rb') as handle:
            handle.seek(max(0, os.fstat(handle.fileno()).st_size - size))
            return handle.read(size).decode('utf-8', 'replace')
    except OSError:
        return None


def container_states(listing, names):
    """{name: stopped or unhealthy}. A named container that is not listed is down too."""
    if listing is None:
        return None
    found = {}
    for line in listing.splitlines():
        fields = line.split('|', 2)
        if len(fields) == 3:
            found[fields[0]] = fields[1] != 'running' or '(unhealthy)' in fields[2]
    return {name: found.get(name, True) for name in names}


def parse_containers(text):
    names = [item.strip() for item in text.split(',') if item.strip()]
    if len(names) > 20 or not all(CONTAINER_NAME.match(name) for name in names):
        raise ValueError('DOCKER_CONTAINERS must be at most 20 container names separated by commas')
    return names


def web_facts(environ, now):
    """Only what probe.env asks for; without it neither Nginx nor Docker is touched."""
    facts = {}
    if environ.get('NGINX_WATCH', '').lower() == 'yes':
        state = subprocess.run(['systemctl', 'is-active', 'nginx'], capture_output=True, text=True).stdout.strip()
        facts['nginx'] = {'active': True, 'reloading': True, 'inactive': False, 'failed': False}.get(state)
        log = read_tail(environ.get('NGINX_ACCESS_LOG') or '/var/log/nginx/access.log')
        facts['nginx_errors'] = None if log is None else server_errors(log, now)
    names = parse_containers(environ.get('DOCKER_CONTAINERS', ''))
    if names:
        facts['containers'] = container_states(run(DOCKER), names)
    return facts


def probe():
    try:
        with open('/etc/ufw/ufw.conf') as handle:
            ufw = handle.read(4096)
    except OSError:
        ufw = ''
    nft = run(['nft', 'list', 'ruleset']) if os.path.isdir('/sys/module/nf_tables') else None
    iptables = run(['iptables', '-S']) if nft is None else None
    status = run(['fail2ban-client', 'status', 'sshd'])
    banned = re.search(r'Currently banned:\s*(\d+)', status or '')
    installed = any(os.path.exists(path) for path in ('/usr/bin/fail2ban-client', '/usr/local/bin/fail2ban-client'))
    state = subprocess.run(['systemctl', 'is-active', 'fail2ban'], capture_output=True, text=True).stdout.strip() if installed else ''
    firewalld = subprocess.run(['systemctl', 'is-active', 'firewalld'], capture_output=True, text=True).stdout.strip()
    now = int(time.time())
    return {**web_facts(os.environ, now), 'time': now, 'fail2ban': None if not state else state == 'active',
            'banned': int(banned.group(1)) if banned else None,
            'firewall': firewall_state(ufw, firewalld, nft, iptables)}


def load_probe(path, now):
    """The root probe's answer, or nothing known when it is missing, broken or old."""
    try:
        with open(path) as handle:
            data = json.loads(handle.read(65536))
        return data if 0 <= now - int(data['time']) <= PROBE_MAX_AGE else {}
    except (OSError, ValueError, KeyError, TypeError):
        return {}


def evaluate(state, host, events, now, limit, window, admins, facts, send, error_limit=10):
    """Each check: (key, bad or None, message when raised, message when recovered, readings needed)."""
    stamp = time.strftime('%Y-%m-%d %H:%M %Z', time.localtime(now))
    footer = f'\nDiperiksa {stamp}'
    checks = []
    if events is not None:
        recent = attackers(events, now - window * 60, limit, admins)
        listed = ', '.join(f'{address} ({attempts}x)' for address, attempts, _ in recent[:5])
        checks.append(('login_failures', bool(recent),
                       f'{host}: login SSH gagal berulang dalam {window} menit: {listed}\nSumber: journald sshd{footer}',
                       f'{host}: login SSH gagal sudah mereda{footer}', 1))
        breached = [item for item in attackers(events, now - 86400, limit, admins) if item[2]]
        checks.append(('login_breach', bool(breached),
                       f'{host}: PERINGATAN, login BERHASIL dari alamat yang berulang gagal: '
                       f'{", ".join(item[0] for item in breached[:5])}\nSumber: journald sshd{footer}',
                       f'{host}: tidak ada lagi login seperti itu dalam 24 jam{footer}', 1))
    if facts.get('fail2ban') is not None:
        checks.append(('fail2ban', not facts['fail2ban'], f'{host}: Fail2Ban tidak aktif\nSumber: systemctl{footer}',
                       f'{host}: Fail2Ban aktif lagi{footer}', agent.REPEATS))
    if facts.get('firewall') is not None:
        checks.append(('firewall', not facts['firewall'], f'{host}: firewall tidak aktif\nSumber: ufw, firewalld, nftables{footer}',
                       f'{host}: firewall aktif lagi{footer}', agent.REPEATS))
    if facts.get('nginx') is not None:
        checks.append(('nginx', not facts['nginx'], f'{host}: Nginx tidak berjalan\nSumber: systemctl{footer}',
                       f'{host}: Nginx berjalan lagi{footer}', agent.REPEATS))
    errors = facts.get('nginx_errors')
    if errors is not None:
        checks.append(('nginx_5xx', errors >= error_limit,
                       f'{host}: {errors} galat server Nginx (5xx) dalam 10 menit\nSumber: access log Nginx{footer}',
                       f'{host}: galat server Nginx sudah mereda{footer}', 1))
    for name, down in (facts.get('containers') or {}).items():
        checks.append((f'container:{name}', down, f'{host}: container {name} berhenti atau tidak sehat\nSumber: docker ps{footer}',
                       f'{host}: container {name} normal lagi{footer}', agent.REPEATS))
    for key, bad, raised, recovered, repeats in checks:
        entry, change = agent.observe(state.get(key, {}), bad, repeats)
        # A message Telegram did not accept is tried again on the next run.
        if change is not None and not send(raised if change else recovered):
            entry = {'active': not change, 'count': repeats - 1}
        state[key] = entry
    return state


def main():
    if '--probe' in sys.argv:
        facts = probe()
        if '--dry-run' in sys.argv:
            print(json.dumps(facts))
            return
        with open(PROBE_FILE + '.tmp', 'w') as handle:
            json.dump(facts, handle)
        os.chmod(PROBE_FILE + '.tmp', 0o644)
        os.replace(PROBE_FILE + '.tmp', PROBE_FILE)
        return
    token, chat = os.environ.get('TELEGRAM_BOT_TOKEN', ''), os.environ.get('TELEGRAM_CHAT_ID', '')
    dry_run = '--dry-run' in sys.argv
    if not dry_run and not (token and chat):
        sys.exit('Set TELEGRAM_BOT_TOKEN and TELEGRAM_CHAT_ID in the environment file.')
    limit = max(3, int(os.environ.get('FAIL_LIMIT') or 5))
    window = max(1, int(os.environ.get('FAIL_WINDOW_MINUTES') or 10))
    admins = parse_admins(os.environ.get('ADMIN_IPS', ''))
    error_limit = max(1, int(os.environ.get('NGINX_5XX_LIMIT') or 10))
    log = read_log()
    events = None if log is None else parse_log(log)
    now = int(time.time())
    facts = load_probe(PROBE_FILE, now)
    if dry_run:
        found = None if events is None else attackers(events, now - window * 60, limit, admins)
        print(f'DRY RUN: log {"unreadable" if events is None else f"{len(events)} login entries in 24 h"}, '
              f'over the limit {found}, probe {facts or "missing"}')
        return
    path = os.path.join(os.environ.get('STATE_DIRECTORY', '.'), 'state.json')
    try:
        state = json.loads(agent.read(path))
    except (OSError, ValueError):
        state = {}
    host = os.environ.get('SERVER_NAME') or socket.gethostname()
    state = evaluate(state, host, events, now, limit, window, admins, facts, agent.telegram(token, chat), error_limit)
    with open(path + '.tmp', 'w') as handle:
        json.dump(state, handle)
    os.replace(path + '.tmp', path)


if __name__ == '__main__':
    main()
