"""Upgrade a signed APK on a disposable emulator and prove that saved data survives.

The old version gets an SSH profile and the dark theme through its own UI. The new
APK is installed over it, without uninstalling or clearing anything.
"""
import argparse
from pathlib import Path
import re
import subprocess
import time

import smoke_android_startup as smoke

APP = smoke.APP_ID
HOST, USER, PASSWORD = '192.0.2.10', 'upgradetest', 'Pw13upgrade'
SAVED_FILES = ('homeserver_encrypted_vault.xml', 'hermes_app_preferences.xml')
SETTINGS = smoke.TAB_LABELS['Settings']


class Screen:
    def __init__(self, output):
        self.output, self.count = output, 0

    def nodes(self):
        self.count += 1
        tree = smoke.hierarchy(self.output, f'step-{self.count:03d}')
        return [] if tree is None else list(tree.iter('node'))

    def unlocked(self):
        """Return the current nodes once the app shows its tabs, authenticating if asked."""
        entered = False
        for _ in range(20):
            nodes = self.nodes()
            smoke.assert_running()
            field = next((n for n in nodes if n.get('resource-id', '').endswith('/pinEntry')
                          or (n.get('package') != APP and n.get('class') == 'android.widget.EditText')), None)
            if field is not None:
                if not entered:
                    smoke.tap(field)
                    smoke.adb('shell', 'input', 'text', smoke.EMULATOR_PIN)
                    smoke.adb('shell', 'input', 'keyevent', '66')
                    entered = True
            else:
                entered = False
                button = smoke.find_unlock_button(nodes)
                if button is not None:
                    smoke.tap(button)
                elif any(n.get('package') == APP for n in nodes):
                    return nodes
            time.sleep(2)
        raise RuntimeError('The app did not unlock')

    def find(self, what, match):
        """Scroll down, then back up, until a node matches."""
        for attempt in range(12):
            found = [n for n in self.unlocked() if match(n)]
            if found:
                return found
            size = re.findall(r'(\d+)x(\d+)', smoke.adb('shell', 'wm', 'size').stdout)[-1]
            width, height = map(int, size)
            start, end = (.7, .4) if attempt < 6 else (.4, .7)
            x = str(width // 2)
            smoke.adb('shell', 'input', 'swipe', x, str(int(height * start)), x, str(int(height * end)), '400')
            time.sleep(1)
        shown = [n.get('text') or n.get('content-desc') for n in self.nodes()]
        print('Visible on screen:', [text for text in shown if text])
        raise RuntimeError('Not found on screen: ' + what)

    def tap_text(self, *labels, lowest=False):
        found = self.find(labels[0], lambda n: n.get('text', '').strip() in labels)
        if lowest:  # the bottom bar repeats a heading's label
            found.sort(key=lambda n: -int(re.findall(r'\d+', n.get('bounds'))[1]))
        smoke.tap(found[0])
        time.sleep(2)

    def field(self, *labels):
        def labelled(node):
            return node.get('class') == 'android.widget.EditText' and any(
                child.get('text', '').strip() in labels for child in node.iter('node'))
        return self.find(labels[0], labelled)[0]

    def fill(self, value, *labels):
        smoke.tap(self.field(*labels))
        time.sleep(1)
        # Fields start with example values: go to the end and delete them first.
        smoke.adb('shell', 'input', 'keyevent', '123', *['67'] * 64)
        smoke.adb('shell', 'input', 'text', value)
        time.sleep(1)
        if 'mInputShown=true' in smoke.adb('shell', 'dumpsys', 'input_method').stdout:
            smoke.adb('shell', 'input', 'keyevent', '4')
            time.sleep(1)


def start():
    smoke.adb('shell', 'am', 'start', '-W', '-n', smoke.ACTIVITY)
    time.sleep(5)
    smoke.assert_running()


def stop():
    # Leaving first lets Android flush pending preference writes.
    smoke.adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
    time.sleep(3)
    smoke.adb('shell', 'am', 'force-stop', APP)


def open_ssh_form(screen):
    screen.tap_text(*SETTINGS, lowest=True)
    screen.tap_text('Profil server', 'Server profiles')
    screen.tap_text('Koneksi SSH', 'SSH connection')


def saved_hashes():
    paths = [f'/data/data/{APP}/shared_prefs/{name}' for name in SAVED_FILES]
    return smoke.adb('shell', 'sha256sum', *paths).stdout


def version_code():
    return int(re.search(r'versionCode=(\d+)', smoke.adb('shell', 'dumpsys', 'package', APP).stdout).group(1))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('old', type=Path)
    parser.add_argument('new', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    if smoke.adb('shell', 'getprop', 'ro.kernel.qemu').stdout.strip() != '1':
        raise RuntimeError('This test only runs on a disposable emulator')
    smoke.adb('shell', 'settings', 'put', 'system', 'screen_off_timeout', '1800000')
    smoke.adb('shell', 'locksettings', 'set-pin', smoke.EMULATOR_PIN, check=False)
    smoke.adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    smoke.adb('shell', 'wm', 'dismiss-keyguard', check=False)
    smoke.adb('root')  # only to hash the app's own files
    smoke.adb('wait-for-device')
    screen = Screen(args.output)
    try:
        smoke.adb('install', str(args.old))
        old_code = version_code()
        start()
        open_ssh_form(screen)
        screen.fill(HOST, 'Host atau alamat IP', 'Host or IP address')
        screen.fill(USER, 'Username SSH', 'SSH username')
        screen.fill(PASSWORD, 'Password SSH', 'SSH password')
        screen.tap_text('Simpan', 'Save')
        stop()
        start()
        screen.tap_text(*SETTINGS, lowest=True)
        screen.tap_text('Tema', 'Theme')
        screen.tap_text('Gelap', 'Dark')
        screen.unlocked()
        stop()

        before = saved_hashes()
        smoke.adb('install', '-r', str(args.new))  # fails on a different signing key or a downgrade
        new_code = version_code()
        if new_code <= old_code:
            raise RuntimeError(f'versionCode did not rise: {old_code} -> {new_code}')
        after = saved_hashes()
        if before != after:
            raise RuntimeError(f'Installing changed saved data:\n{before}\n{after}')

        start()
        screen.tap_text('Dasbor', 'Dashboard', lowest=True)  # the app reopens the last tab
        screen.find('saved host on the Dashboard', lambda n: n.get('text') == f'{USER}@{HOST}:22')
        open_ssh_form(screen)
        for value, labels in ((HOST, ('Host atau alamat IP', 'Host or IP address')),
                              (USER, ('Username SSH', 'SSH username'))):
            if screen.field(*labels).get('text') != value:
                raise RuntimeError('Saved SSH field changed: ' + labels[0])
        if len(screen.field('Password SSH', 'SSH password').get('text', '')) != len(PASSWORD):
            raise RuntimeError('Saved SSH password is missing')
        preferences = smoke.adb('shell', 'cat', f'/data/data/{APP}/shared_prefs/hermes_app_preferences.xml').stdout
        if '<string name="theme_mode">dark</string>' not in preferences:
            raise RuntimeError('Saved theme was lost')
        smoke.assert_running()
        summary = (f'PASS: upgraded versionCode {old_code} -> {new_code} in place; '
                   'SSH profile, password and dark theme preserved')
        (args.output / 'result.txt').write_text(summary + '\n')
        print(summary)
    finally:
        (args.output / 'logcat.txt').write_text(smoke.adb('logcat', '-d', '-t', '2000', check=False).stdout)
        image = subprocess.run(['adb', '-e', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=30)
        if image.returncode == 0:
            (args.output / 'screen.png').write_bytes(image.stdout)
        smoke.adb('shell', 'am', 'force-stop', APP, check=False)


if __name__ == '__main__':
    main()
