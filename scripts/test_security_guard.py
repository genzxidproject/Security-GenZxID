import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'agent'))
import genzxid_guard as guard  # noqa: E402

NOW = 1735000000
LOG = (ROOT / 'scripts/testdata/sshd-journal.txt').read_text()


class SecurityGuardTest(unittest.TestCase):
    def test_log_lines_cannot_forge_an_address(self):
        events = guard.parse_log(LOG)
        self.assertEqual(9, len(events))
        self.assertEqual(['203.0.113.7'], [a for _, kind, _, a in events if kind == 'accepted' and a != '198.51.100.9'])
        self.assertEqual([('198.51.100.9', 5, True)], guard.attackers(events, NOW - 600, 5, []))
        self.assertEqual([], guard.attackers(events, NOW - 600, 5, guard.parse_admins('198.51.100.0/24')))
        self.assertEqual([], guard.attackers(events, NOW - 10, 5, []))

    def test_admin_typo_is_an_error(self):
        with self.assertRaises(ValueError):
            guard.parse_admins('203.0.113.7, oops')

    def test_alerts_once_and_retries_a_refused_message(self):
        sent, accept = [], [False]

        def send(message):
            sent.append(message)
            return accept[0]

        def run(state, events, facts):
            return guard.evaluate(state, 'vps', events, NOW, 5, 10, [], facts, send)

        events = guard.parse_log(LOG)
        state = run({}, events, {})
        self.assertEqual(2, len(sent))
        accept[0] = True
        state = run(state, events, {})
        state = run(state, events, {})
        self.assertEqual(4, len(sent))
        self.assertIn('198.51.100.9 (5x)', sent[2])
        self.assertIn('Sumber: journald sshd', sent[2])
        self.assertIn('Diperiksa', sent[2])
        # An unreadable log neither ends an attack nor repeats it.
        run(state, None, {})
        self.assertEqual(4, len(sent))
        run(state, [], {})
        self.assertEqual(6, len(sent))

    def test_fail2ban_and_firewall_need_two_readings_and_unknown_is_silent(self):
        sent = []
        state = {}
        for facts in ({'fail2ban': False, 'firewall': None}, {'fail2ban': False, 'firewall': None}, {}, {'fail2ban': False}):
            state = guard.evaluate(state, 'vps', None, NOW, 5, 10, [], facts, lambda m: sent.append(m) or True)
        self.assertEqual(1, len(sent))
        self.assertIn('Fail2Ban tidak aktif', sent[0])

    def test_firewall_state(self):
        drop = 'chain input {\n type filter hook input priority 0; policy drop;\n }'
        self.assertIs(True, guard.firewall_state('ENABLED=yes\n', '', None, None))
        self.assertIs(True, guard.firewall_state('', 'active\n', None, None))
        self.assertIs(True, guard.firewall_state('', '', drop, None))
        self.assertIs(False, guard.firewall_state('ENABLED=no', 'inactive', '', None))
        self.assertIsNone(guard.firewall_state('', '', 'tcp dport 1 drop', None))
        self.assertIsNone(guard.firewall_state('', '', None, None))
        self.assertIs(True, guard.firewall_state('', '', None, '-P INPUT DROP\n'))

    def test_old_or_broken_probe_is_unknown(self):
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, 'probe.json')
            self.assertEqual({}, guard.load_probe(path, NOW))
            for text, expected in (('{', {}), (json.dumps({'time': NOW - 900, 'fail2ban': False}), {})):
                Path(path).write_text(text)
                self.assertEqual(expected, guard.load_probe(path, NOW))
            Path(path).write_text(json.dumps({'time': NOW - 30, 'fail2ban': True}))
            self.assertTrue(guard.load_probe(path, NOW)['fail2ban'])

    def test_services_hold_no_more_privilege_than_stated(self):
        main = (ROOT / 'agent/genzxid-guard.service').read_text()
        probe = (ROOT / 'agent/genzxid-guard-probe.service').read_text()
        for line in ('DynamicUser=yes', 'CapabilityBoundingSet=\n', 'NoNewPrivileges=yes', 'ProtectSystem=strict'):
            self.assertIn(line, main)
        self.assertIn('CapabilityBoundingSet=CAP_NET_ADMIN\n', probe)
        self.assertIn('IPAddressDeny=any', probe)
        self.assertNotIn('guard.env', probe)

    def test_access_log_counts_only_recent_server_errors(self):
        def line(at, status, path='/', user='-'):
            return f'192.0.2.1 - {user} [{at}] "GET {path} HTTP/1.1" {status} 10 "-" "x"\n'
        recent, old = '24/Dec/2024:00:26:00 +0000', '23/Dec/2024:00:00:00 +0000'
        text = (line(recent, 502) + line(recent, 500, user='a [b] c') + line(recent, 200, path='/?q=502') + line(recent, 404)
                + line(old, 503))
        self.assertEqual(2, guard.server_errors(text, NOW))
        self.assertEqual(0, guard.server_errors('', NOW))
        self.assertIsNone(guard.server_errors('custom format 500\n', NOW))
        self.assertIsNone(guard.read_tail('/nonexistent/access.log'))

    def test_containers_and_unwatched_web(self):
        listing = 'web|running|Up 2 hours (healthy)\ndb|running|Up 1 minute (unhealthy)\nold|exited|Exited (0) 1 day ago\n'
        self.assertEqual({'web': False, 'db': True, 'old': True, 'gone': True},
                         guard.container_states(listing, ['web', 'db', 'old', 'gone']))
        self.assertIsNone(guard.container_states(None, ['web']))
        self.assertEqual({}, guard.web_facts({}, NOW))
        with self.assertRaises(ValueError):
            guard.parse_containers('web, --all')

    def test_web_alerts_once_and_recovers(self):
        sent, state = [], {}
        bad = {'nginx': False, 'nginx_errors': 12, 'containers': {'db': True}}
        good = {'nginx': True, 'nginx_errors': 0, 'containers': {'db': False}}
        for facts in (bad, bad, bad, {'containers': None, 'nginx': None}, good, good):
            state = guard.evaluate(state, 'vps', None, NOW, 5, 10, [], facts, lambda m: sent.append(m) or True)
        self.assertEqual(6, len(sent))
        self.assertIn('12 galat server Nginx', sent[0])
        self.assertIn('container db berhenti', sent[2])


if __name__ == '__main__':
    unittest.main()
