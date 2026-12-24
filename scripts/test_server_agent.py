import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / 'agent'))
import genzxid_agent as agent  # noqa: E402

LIMITS = {'cpu': 90, 'memory': 90}


class ServerAgentTest(unittest.TestCase):
    def run_checks(self, state, sent, cpu=10, memory=10, targets=(), delivered=True):
        def send(message):
            sent.append(message)
            return delivered
        return agent.evaluate(state, 'vps', cpu, memory, LIMITS, targets, send)

    def test_a_problem_is_reported_once_and_recovery_once(self):
        state, sent = {}, []
        for cpu in (95, 95, 96, 97, 87, 88, 50, 50, 50):
            self.run_checks(state, sent, cpu=cpu)
        self.assertEqual(['vps: CPU tinggi 95%', 'vps: CPU normal kembali 50%'], sent)

    def test_single_spikes_are_ignored(self):
        state, sent = {}, []
        for memory in (95, 10, 95, 10):
            self.run_checks(state, sent, memory=memory)
        self.assertEqual([], sent)

    def test_unreachable_target_and_its_return(self):
        state, sent = {}, []
        for up in (False, False, False, True, True):
            self.run_checks(state, sent, targets=[('web', up)])
        self.assertEqual(['web: tidak bisa dihubungi dari vps', 'web: bisa dihubungi lagi dari vps'], sent)

    def test_an_undelivered_message_is_retried(self):
        state, sent = {}, []
        self.run_checks(state, sent, cpu=95, delivered=False)
        self.run_checks(state, sent, cpu=95, delivered=False)
        self.run_checks(state, sent, cpu=95)
        self.run_checks(state, sent, cpu=95)
        self.assertEqual(2, len(sent))

    def test_readers_and_targets(self):
        self.assertEqual(75, round(agent.memory_percent('MemTotal: 400 kB\nMemAvailable: 100 kB\n')))
        first, second = agent.cpu_ticks('cpu 10 0 10 80 0 0 0 0\n'), agent.cpu_ticks('cpu 60 0 10 130 0 0 0 0\n')
        self.assertEqual(50, round(agent.cpu_percent(first, second)))
        self.assertEqual([('a', '192.0.2.1', 22), ('b', '::1', 80)], agent.parse_targets('a=192.0.2.1:22, b=[::1]:80'))

    def test_the_app_never_talks_to_telegram_or_holds_its_token(self):
        for path in (ROOT / 'app/src/main').rglob('*'):
            if path.suffix in ('.kt', '.java', '.xml', '.md', '.json'):
                text = path.read_text(errors='ignore')
                self.assertNotIn('api.telegram.org', text, path)
                self.assertNotIn('TELEGRAM_BOT_TOKEN', text, path)


if __name__ == '__main__':
    unittest.main()
