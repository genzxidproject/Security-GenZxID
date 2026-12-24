# Security audit and systemd services

Both pages are in Settings, need a server that is connected in Terminal, use your existing SSH
account without `sudo`, and change nothing on the server.

## Security audit

Runs only when you tap **Check now**. It is a basic check, not a vulnerability scan: a clean result
does not prove a server is secure.

| Check | Read from | Limits |
|---|---|---|
| Root and password login | `sshd -T` | Usually needs root. `Match` blocks are not evaluated |
| Firewall | ufw, firewalld; nftables or iptables as root | A provider firewall is not visible. IPv4 only for legacy iptables |
| Open ports | `ss -tln` | TCP only. A listening port may still be blocked by a firewall |
| Package updates | `apt-get -s dist-upgrade` | apt only. Lists are never refreshed; older than 7 days counts as unknown |
| Restart, automatic updates | `/run/reboot-required`, `apt-config` | Debian and Ubuntu |
| Password-guessing protection | fail2ban, crowdsec, sshguard | Only whether the service is active |
| Accounts with root rights | `/etc/passwd`, UID 0 | Accounts with `sudo` are not listed |

What cannot be read is shown as **unknown**, never as good. Before turning off password login, sign
in once with an SSH key and keep a second session open.

## Systemd services

Lists services with their state; open one for its details and last 100 log lines (reading logs may
need the `systemd-journal` or `adm` group). The app cannot start, stop or restart services here.

Star up to 10 services per server to watch them. With Server alerts on, they are checked about every
30 seconds while the server is connected and the app is running. Two readings in a row as stopped,
failed or restarting raise one alert, and two as running end it. If the state cannot be read,
nothing is reported. A one-shot service that ends normally counts as stopped, so do not star those.
