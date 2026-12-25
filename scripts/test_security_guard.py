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
        self.assertNotIn('EnvironmentFile', probe)


if __name__ == '__main__':
    unittest.main()
