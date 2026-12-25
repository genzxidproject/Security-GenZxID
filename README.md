<p align="center"><img src="docs/images/security-genzxid-logo.webp" width="320" alt="Security GenZxID"></p>

# Security GenZxID

[Bahasa Indonesia](README.id.md)

An Android app for looking after your own Linux servers: SSH terminal, SFTP, Docker, monitoring and AI chat. It talks only to the servers and services you configure.

**[Download the signed APK](https://github.com/genzxidproject/Security-GenZxID/releases)** · Android 7.0+ · currently in beta

Already installed? Open **Settings → App updates → Check for updates**. Updates keep your profiles and settings.

## What it does

- **Dashboard.** CPU, RAM and disk over SSH with up to 7 days of local history for every connected server, a summary of active problems, Docker containers, and a server switcher with favorites and Production/Staging groups.
- **Terminal.** Up to five SSH or on-device sessions, tmux, saved commands and search.
- **Files.** Browse, upload and download over SFTP, edit small text files and change permissions.
- **Hermes.** Chat with the AI provider you choose, or an agent on your own server. Commands need your confirmation.
- **Security audit and services.** A read-only check of SSH, firewall, ports and updates, and the status and logs of [systemd services](docs/server-inspection.md).
- **Security Guard.** Repeated failed SSH logins, login history, Fail2Ban and firewall state, with alerts on the phone. An optional [VPS service](docs/security-guard.md) sends them to Telegram while the app is closed.
- **Nginx and Docker monitoring.** Service state, server errors and stopped or unhealthy containers, read over SSH, with alerts.
- **Alerts and monitoring.** Lost connections, CPU/RAM/disk limits, stopped services, URLs, certificates and backup status. An optional [server agent](docs/server-agent.md) covers the time the app is closed.

## Security

- Passwords, SSH keys and API keys are encrypted with an Android Keystore key; the app opens with your biometrics or device PIN.
- Sign in with a password or an SSH key. Host keys are pinned, and a changed key is refused.
- Every release is signed with the same key. Certificate SHA-256: `36858fde64db97416e6c4f73cc9d88ed36f82b0aafa70fd2efb0b6bf945f8475`

Found a vulnerability? See [SECURITY.md](SECURITY.md). Data handling: [PRIVACY.md](PRIVACY.md).

## Documentation

[User guide](docs/user-guide.md) · [Monitoring](docs/monitoring.md) · [Server agent](docs/server-agent.md) · [Building and releasing](docs/release-build.md) · [Report a bug](https://github.com/genzxidproject/Security-GenZxID/issues)

## Credits and license

Based on [Hermes Home](https://github.com/knxxy205/Hermes-Home) by knxxy205 and contributors ([original README](docs/hermes-home-readme.md)). Licensed under [GPL-3.0-only](LICENSE); see also the [third-party notices](THIRD_PARTY_NOTICES.md).
