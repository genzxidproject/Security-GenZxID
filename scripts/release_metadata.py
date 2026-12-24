#!/usr/bin/env python3
"""Decide whether this commit is a new release, and check its changelog.

Prints GitHub Actions outputs. A release happens only when versionCode is higher
than every published release, so ordinary pushes never republish anything.
"""
import json
import re
import sys
from pathlib import Path

MARKER = re.compile(r'<!-- hermes-version-code: ([1-9][0-9]{0,9}) -->')
HEADINGS = ('Fitur baru', 'Perbaikan', 'Perubahan UI', 'New features', 'Fixes', 'UI changes')


def missing_sections(notes):
    found, current = set(), None
    for line in map(str.strip, notes.splitlines()):
        if line.startswith('### '):
            current = line[4:]
        elif line.startswith('- ') and current:
            found.add(current)
        elif line:
            current = None
    return [heading for heading in HEADINGS if heading not in found]


def plan(gradle, notes, channel, releases):
    code = int(re.search(r'versionCode = (\d+)', gradle).group(1))
    version = re.search(r'versionName = "(\d+\.\d+\.\d+)"', gradle).group(1)
    if channel not in ('beta', 'stable'):
        raise ValueError('release/channel must be "beta" or "stable"')
    marker = MARKER.search(notes)
    if not marker or int(marker.group(1)) != code:
        raise ValueError(f'whats-new.md must carry the version-code marker {code}')
    missing = missing_sections(notes)
    if missing:
        raise ValueError('whats-new.md needs at least one item under: ' + ', '.join(missing))
    published = []
    for release in releases:
        found = MARKER.search(release.get('body') or '')
        if found and not release.get('draft'):
            published.append((int(found.group(1)), release['tag_name']))
    previous = max(published, default=(0, ''))
    if code < previous[0]:
        print(f'::warning::versionCode {code} is behind published {previous[0]}; nothing to publish.', file=sys.stderr)
    tag = f'v{version}' if channel == 'stable' else f'v{version}-beta.{code}'
    return {
        'publish': 'true' if code > previous[0] else 'false',
        'tag': tag,
        'previous_tag': previous[1],
        'version': version,
        'code': str(code),
        'filename': f'Security-GenZxID-{tag}.apk',
        'prerelease': 'false' if channel == 'stable' else 'true',
    }


def main():
    releases = json.loads(Path(sys.argv[1]).read_text())
    result = plan(Path('app/build.gradle.kts').read_text(),
                  Path('app/src/main/assets/whats-new.md').read_text(),
                  Path('release/channel').read_text().strip(), releases)
    for key, value in result.items():
        print(f'{key}={value}')


if __name__ == '__main__':
    main()
