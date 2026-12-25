# Releases

`Verify Android app` runs unit tests, lint and a debug build on every push. On `main` and
`feature/obsidian-glass` and
`feature/metric-history`, `feature/server-fleet`, `feature/server-alerts`, `feature/service-monitoring`, `feature/ssh-keys-hardening`, `feature/metrics-overview`, `feature/brand-logo`, `feature/security-audit`, `feature/file-editor`, `feature/ui-fixes`, `feature/security-guard` and `feature/web-monitoring` it then calls `Publish signed release`, which publishes only when
`versionCode` is higher than every published release.

## One-time setup: the signing key

Create the key on your own computer (or Termux with `pkg install openjdk-17`). Never commit it.

```sh
keytool -genkeypair -keystore genzxid.jks -alias genzxid -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 genzxid.jks > genzxid.jks.base64
```

Add these under **Settings → Secrets and variables → Actions → New repository secret**:

| Secret | Value |
| --- | --- |
| `GENZXID_KEYSTORE_BASE64` | contents of `genzxid.jks.base64` |
| `GENZXID_KEYSTORE_PASSWORD` | keystore password |
| `GENZXID_KEY_ALIAS` | `genzxid` |
| `GENZXID_KEY_PASSWORD` | key password (same as the keystore password unless you chose another) |

Keep `genzxid.jks` and its password in two safe places. If they are lost, installed apps can
no longer be updated and users must uninstall.

## Publishing a version

1. Raise `versionCode` (and `versionName` when appropriate) in `app/build.gradle.kts`.
2. Rewrite `app/src/main/assets/whats-new.md` with the same code in its marker and at least one
   item under each of *Fitur baru, Perbaikan, Perubahan UI, New features, Fixes, UI changes*.
3. Keep `release/channel` at `beta` and push. The result is a pre-release `vX.Y.Z-beta.<code>`.

Stable: after all planned features and device testing are done, set `release/channel` to
`stable`, raise `versionCode`, and push to `main`. The result is release `vX.Y.Z`.

The application ID stays `com.aistudio.homeserver.thns`. Each release must carry the same
signing certificate as the previous one; the workflow checks this before publishing, and
upgrades the previous release on an emulator: it saves an SSH profile and the dark theme in the
old version, installs the new APK over it, and checks that both are still there. The expected
certificate is pinned in `release/signing-cert.sha256`.

Debug builds use the separate ID `…thns.preview` and install alongside the signed app. To move
data from a preview install, export a profile backup there and import it in the signed app.
