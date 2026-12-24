import unittest
from pathlib import Path

from release_metadata import plan

ROOT = Path(__file__).resolve().parent.parent
GRADLE = 'versionCode = 12\nversionName = "1.6.0"\n'
NOTES = '<!-- hermes-version-code: 12 -->\n' + ''.join(
    f'### {name}\n- item\n' for name in
    ('Fitur baru', 'Perbaikan', 'Perubahan UI', 'New features', 'Fixes', 'UI changes'))


def released(code, tag, draft=False):
    return {'tag_name': tag, 'draft': draft, 'body': f'<!-- hermes-version-code: {code} -->'}


class ReleaseMetadataTest(unittest.TestCase):
    def test_first_beta_is_published(self):
        result = plan(GRADLE, NOTES, 'beta', [])
        self.assertEqual(('true', 'v1.6.0-beta.12', '', 'true'),
                         (result['publish'], result['tag'], result['previous_tag'], result['prerelease']))

    def test_same_version_code_is_not_republished(self):
        self.assertEqual('false', plan(GRADLE, NOTES, 'beta', [released(12, 'v1.6.0-beta.12')])['publish'])

    def test_previous_release_is_the_highest_published_code(self):
        releases = [released(10, 'v1.5.0-beta.10'), released(11, 'v1.5.0-beta.11'), released(30, 'x', draft=True)]
        self.assertEqual('v1.5.0-beta.11', plan(GRADLE, NOTES, 'beta', releases)['previous_tag'])

    def test_older_branch_publishes_nothing(self):
        self.assertEqual('false', plan(GRADLE, NOTES, 'beta', [released(13, 'v1.7.0-beta.13')])['publish'])

    def test_stable_has_its_own_tag(self):
        result = plan(GRADLE, NOTES, 'stable', [])
        self.assertEqual(('v1.6.0', 'false'), (result['tag'], result['prerelease']))

    def test_bad_metadata_is_rejected(self):
        for gradle, notes, channel, releases in (
                (GRADLE, NOTES.replace(': 12', ': 11'), 'beta', []),
                (GRADLE, NOTES.replace('### Fixes\n- item\n', ''), 'beta', []),
                (GRADLE, NOTES, 'nightly', [])):
            with self.assertRaises(ValueError):
                plan(gradle, notes, channel, releases)

    def test_repository_notes_are_releasable(self):
        plan((ROOT / 'app/build.gradle.kts').read_text(),
             (ROOT / 'app/src/main/assets/whats-new.md').read_text(),
             (ROOT / 'release/channel').read_text().strip(), [])


if __name__ == '__main__':
    unittest.main()
